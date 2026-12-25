package com.birmessenger.protocol.mumble

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

/**
 * Pure math helpers for Mumble Voice Activity Detection (VAD) and positional audio stereo panning.
 */
object MumbleAudioMath {
    private const val NORM_MAX = 32768.0

    fun computeRmsEnergy(pcm: ShortArray): Double {
        if (pcm.isEmpty()) return 0.0
        var sumSq = 0.0
        for (sample in pcm) {
            val n = sample / NORM_MAX
            sumSq += n * n
        }
        return sqrt(sumSq / pcm.size)
    }

    fun isVoiceActive(
        pcm: ShortArray,
        threshold: Double = DEFAULT_VAD_THRESHOLD,
    ): Boolean = computeRmsEnergy(pcm) >= threshold

    fun computeStereoGains(
        dx: Float,
        dy: Float,
        dz: Float,
    ): Pair<Float, Float> {
        val dist = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1f)
        val atten = (1f / dist).coerceIn(MIN_ATTENUATION, 1f)
        val pan = (dx / dist).coerceIn(-1f, 1f)
        val left = (atten * (1f - pan) * HALF).coerceIn(0f, 1f)
        val right = (atten * (1f + pan) * HALF).coerceIn(0f, 1f)
        return left to right
    }

    const val DEFAULT_VAD_THRESHOLD = 0.02
    private const val MIN_ATTENUATION = 0.15f
    private const val HALF = 0.5f
}

/**
 * Handles Mumble encrypted UDP voice (`OCB2-AES128`) with automatic TCP `UDPTunnel` fallback,
 * Concentus 48 kHz Opus encode/decode, hardware AEC/NS, PTT/VAD capture, and stereo AudioTrack output.
 */
class MumbleVoiceEngine(
    private val scope: CoroutineScope,
    private val onSendTcpTunnel: (ByteArray) -> Unit,
    private val onTalkingChanged: (Boolean) -> Unit,
) {
    private val codec = ConcentusOpusCodec()
    private val sequence = AtomicLong(0)
    private var udpSocket: DatagramSocket? = null
    private var serverAddress: InetAddress? = null
    private var serverPort: Int = 0
    private var crypto: MumbleOcb2Aes128? = null
    private var clientNonce: ByteArray = ByteArray(NONCE_SIZE)
    private var serverNonce: ByteArray = ByteArray(NONCE_SIZE)
    private var useTcpTunnel = false

    private var captureJob: Job? = null
    private var udpRxJob: Job? = null
    private var audioTrack: AudioTrack? = null

    @Volatile
    var mode: MumbleVoiceMode = MumbleVoiceMode.PTT

    @Volatile
    var pttPressed: Boolean = false

    @Volatile
    var muted: Boolean = false

    @Volatile
    var deafened: Boolean = false

    @Volatile
    var position: Triple<Float, Float, Float> = Triple(0f, 0f, 0f)

    fun configureCrypto(
        key: ByteArray,
        clientNonce: ByteArray,
        serverNonce: ByteArray,
        host: String,
        port: Int,
    ) {
        if (key.size != NONCE_SIZE) return
        crypto = MumbleOcb2Aes128(key)
        this.clientNonce = clientNonce.copyOf(NONCE_SIZE)
        this.serverNonce = serverNonce.copyOf(NONCE_SIZE)
        this.serverPort = port
        runCatching {
            serverAddress = InetAddress.getByName(host)
            udpSocket?.close()
            udpSocket = DatagramSocket().apply { soTimeout = UDP_TIMEOUT_MS }
            useTcpTunnel = false
            startUdpReceiver()
        }.onFailure {
            useTcpTunnel = true
        }
    }

    @SuppressLint("MissingPermission")
    fun startAudio() {
        startPlayback()
        if (captureJob?.isActive == true) return
        captureJob =
            scope.launch {
                val frameBytes = ConcentusOpusCodec.DEFAULT_FRAME_SIZE * 2
                val minBuf =
                    AudioRecord.getMinBufferSize(
                        ConcentusOpusCodec.DEFAULT_SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    )
                val recorder =
                    runCatching {
                        AudioRecord(
                            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                            ConcentusOpusCodec.DEFAULT_SAMPLE_RATE,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            maxOf(minBuf, frameBytes * 2),
                        )
                    }.getOrNull() ?: return@launch
                val aec =
                    if (AcousticEchoCanceler.isAvailable()) {
                        AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                    } else {
                        null
                    }
                val ns =
                    if (NoiseSuppressor.isAvailable()) {
                        NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                    } else {
                        null
                    }
                val pcm = ShortArray(ConcentusOpusCodec.DEFAULT_FRAME_SIZE)
                try {
                    recorder.startRecording()
                    while (isActive) {
                        val read = recorder.read(pcm, 0, pcm.size)
                        if (read == pcm.size) {
                            processCapturedFrame(pcm)
                        }
                    }
                } finally {
                    runCatching { recorder.stop() }
                    recorder.release()
                    aec?.release()
                    ns?.release()
                    onTalkingChanged(false)
                }
            }
    }

    fun handleIncomingTunnelPacket(packet: ByteArray) {
        if (deafened) return
        val decoded = MumbleWireCodec.decodeLegacyAudioPacket(packet) ?: return
        playOpusFrame(decoded.second)
    }

    fun stop() {
        captureJob?.cancel()
        captureJob = null
        udpRxJob?.cancel()
        udpRxJob = null
        runCatching { udpSocket?.close() }
        udpSocket = null
        runCatching { audioTrack?.stop() }
        audioTrack?.release()
        audioTrack = null
        onTalkingChanged(false)
    }

    private fun processCapturedFrame(pcm: ShortArray) {
        val active =
            when {
                muted || mode == MumbleVoiceMode.MUTED -> false
                mode == MumbleVoiceMode.PTT -> pttPressed
                else -> MumbleAudioMath.isVoiceActive(pcm)
            }
        onTalkingChanged(active)
        if (!active) return
        val opus = codec.encode(pcm)
        val (x, y, z) = position
        val includePos = x != 0f || y != 0f || z != 0f
        val rawPacket =
            MumbleWireCodec.encodeLegacyAudioPacket(
                sequence = sequence.getAndIncrement(),
                opusFrame = opus,
                posX = if (includePos) x else null,
                posY = if (includePos) y else null,
                posZ = if (includePos) z else null,
            )
        val activeCrypto = crypto
        if (!useTcpTunnel && activeCrypto != null) {
            if (!sendUdpPacket(activeCrypto, serverAddress, udpSocket, rawPacket)) {
                onSendTcpTunnel(rawPacket)
            }
        } else {
            onSendTcpTunnel(rawPacket)
        }
    }

    private fun sendUdpPacket(
        activeCrypto: MumbleOcb2Aes128,
        addr: InetAddress?,
        sock: DatagramSocket?,
        rawPacket: ByteArray,
    ): Boolean {
        if (addr == null || sock == null) return false
        incrementNonce(clientNonce)
        val sealed = activeCrypto.encrypt(rawPacket, clientNonce)
        val dp = DatagramPacket(sealed, sealed.size, addr, serverPort)
        val sent = runCatching { sock.send(dp) }.isSuccess
        if (!sent) useTcpTunnel = true
        return sent
    }

    private fun startUdpReceiver() {
        udpRxJob?.cancel()
        udpRxJob =
            scope.launch {
                val sock = udpSocket ?: return@launch
                val buf = ByteArray(UDP_BUF_SIZE)
                while (isActive) {
                    receiveOneUdpPacket(sock, buf)
                }
            }
    }

    private fun receiveOneUdpPacket(
        sock: DatagramSocket,
        buf: ByteArray,
    ) {
        val dp = DatagramPacket(buf, buf.size)
        if (runCatching { sock.receive(dp) }.isFailure) return
        val activeCrypto = crypto ?: return
        val opened = activeCrypto.decrypt(buf.copyOf(dp.length), serverNonce) ?: return
        incrementNonce(serverNonce)
        handleIncomingTunnelPacket(opened)
    }

    private fun startPlayback() {
        if (audioTrack != null) return
        val minOut =
            AudioTrack.getMinBufferSize(
                ConcentusOpusCodec.DEFAULT_SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        audioTrack =
            AudioTrack
                .Builder()
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                ).setAudioFormat(
                    AudioFormat
                        .Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(ConcentusOpusCodec.DEFAULT_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build(),
                ).setBufferSizeInBytes(maxOf(minOut, ConcentusOpusCodec.DEFAULT_FRAME_SIZE * 4))
                .build()
                .apply { play() }
    }

    private fun playOpusFrame(opus: ByteArray) {
        val track = audioTrack ?: return
        val mono = codec.decode(opus)
        val (lGain, rGain) = MumbleAudioMath.computeStereoGains(position.first, position.second, position.third)
        val stereo = ShortArray(mono.size * 2)
        for (i in mono.indices) {
            stereo[i * 2] = (mono[i] * lGain).toInt().toShort()
            stereo[i * 2 + 1] = (mono[i] * rGain).toInt().toShort()
        }
        track.write(stereo, 0, stereo.size)
    }

    private fun incrementNonce(nonce: ByteArray) {
        for (i in nonce.indices) {
            val next = (nonce[i].toInt() and BYTE_MASK) + 1
            nonce[i] = next.toByte()
            if (next <= BYTE_MASK) break
        }
    }

    companion object {
        private const val NONCE_SIZE = 16
        private const val UDP_BUF_SIZE = 1500
        private const val UDP_TIMEOUT_MS = 2_000
        private const val BYTE_MASK = 0xFF
    }
}
