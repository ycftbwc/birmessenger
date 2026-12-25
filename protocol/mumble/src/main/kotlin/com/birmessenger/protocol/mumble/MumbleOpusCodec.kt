package com.birmessenger.protocol.mumble

import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusDecoder
import io.github.jaredmdobson.concentus.OpusEncoder

interface OpusCodec {
    fun encode(pcmSamples: ShortArray): ByteArray

    fun decode(encodedFrame: ByteArray): ShortArray
}

/**
 * Pure Java/Kotlin 48 kHz mono Opus codec powered by Concentus 1.0.2 (zero NDK required).
 */
class ConcentusOpusCodec(
    private val sampleRate: Int = DEFAULT_SAMPLE_RATE,
    private val channels: Int = 1,
    private val frameSize: Int = DEFAULT_FRAME_SIZE,
) : OpusCodec {
    private val encoder = OpusEncoder(sampleRate, channels, OpusApplication.OPUS_APPLICATION_VOIP)
    private val decoder = OpusDecoder(sampleRate, channels)

    override fun encode(pcmSamples: ShortArray): ByteArray {
        val out = ByteArray(MAX_PACKET_BYTES)
        val written = encoder.encode(pcmSamples, 0, frameSize, out, 0, out.size)
        return out.copyOf(written)
    }

    override fun decode(encodedFrame: ByteArray): ShortArray {
        val pcm = ShortArray(frameSize * channels)
        val decoded = decoder.decode(encodedFrame, 0, encodedFrame.size, pcm, 0, frameSize, false)
        return pcm.copyOf(decoded * channels)
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 48_000
        const val DEFAULT_FRAME_SIZE = 960
        private const val MAX_PACKET_BYTES = 1275
    }
}
