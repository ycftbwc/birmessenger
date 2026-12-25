package com.birmessenger.protocol.sms

import com.birmessenger.core.model.SmsEncryptionFormat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.generators.X25519KeyPairGenerator
import org.bouncycastle.crypto.params.X25519KeyGenerationParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class SmsX25519KeyPair(
    val publicKeyBytes: ByteArray,
    val privateKeyBytes: ByteArray,
)

/**
 * Shared X25519 + HKDF-SHA256 + AES-256-GCM crypto core built on BouncyCastle 1.87
 * (works identically on Android 8+ and JVM tests with zero extra transitive dependencies).
 */
object SmsE2eeCipher {
    private const val KEY_BYTES = 32
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val SAFETY_GROUPS = 12
    private const val SAFETY_GROUP_DIGITS = 5
    private const val SAFETY_MOD = 100_000
    private val random = SecureRandom()

    fun generateKeyPair(): SmsX25519KeyPair {
        val gen = X25519KeyPairGenerator()
        gen.init(X25519KeyGenerationParameters(random))
        val pair = gen.generateKeyPair()
        val priv = pair.private as X25519PrivateKeyParameters
        val pub = pair.public as X25519PublicKeyParameters
        return SmsX25519KeyPair(pub.encoded, priv.encoded)
    }

    fun deriveSharedSecret(
        privateKeyBytes: ByteArray,
        peerPublicKeyBytes: ByteArray,
    ): ByteArray {
        val agreement = X25519Agreement()
        agreement.init(X25519PrivateKeyParameters(privateKeyBytes, 0))
        val secret = ByteArray(agreement.agreementSize)
        agreement.calculateAgreement(X25519PublicKeyParameters(peerPublicKeyBytes, 0), secret, 0)
        return hkdfSha256(secret, "BirMessenger-SMS-E2EE-v1".toByteArray(Charsets.UTF_8))
    }

    fun encrypt(
        plaintext: ByteArray,
        key: ByteArray,
    ): ByteArray {
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(plaintext)
        return iv + ct
    }

    fun decrypt(
        ivAndCiphertext: ByteArray,
        key: ByteArray,
    ): ByteArray {
        require(ivAndCiphertext.size > IV_BYTES) { "Ciphertext too short" }
        val iv = ivAndCiphertext.copyOfRange(0, IV_BYTES)
        val ct = ivAndCiphertext.copyOfRange(IV_BYTES, ivAndCiphertext.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(ct)
    }

    fun safetyNumber(
        localPubKey: ByteArray,
        peerPubKey: ByteArray,
    ): String {
        val sorted = listOf(localPubKey, peerPubKey).sortedWith(::compareBytes)
        val digest =
            MessageDigest
                .getInstance("SHA-512")
                .digest(sorted[0] + sorted[1])
        val digits =
            (0 until SAFETY_GROUPS).joinToString(" ") { idx ->
                val off = (idx * 4) % (digest.size - 4)
                val v =
                    ((digest[off].toInt() and BYTE_MASK) shl 24) or
                        ((digest[off + 1].toInt() and BYTE_MASK) shl 16) or
                        ((digest[off + 2].toInt() and BYTE_MASK) shl 8) or
                        (digest[off + 3].toInt() and BYTE_MASK)
                val positive = v and INT_POS_MASK
                (positive % SAFETY_MOD).toString().padStart(SAFETY_GROUP_DIGITS, '0')
            }
        return digits
    }

    private fun hkdfSha256(
        ikm: ByteArray,
        info: ByteArray,
    ): ByteArray {
        val prk = hmacSha256(ByteArray(KEY_BYTES), ikm)
        val okm = hmacSha256(prk, info + byteArrayOf(1))
        return okm.copyOf(KEY_BYTES)
    }

    private fun hmacSha256(
        key: ByteArray,
        data: ByteArray,
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun compareBytes(
        a: ByteArray,
        b: ByteArray,
    ): Int {
        val n = minOf(a.size, b.size)
        for (i in 0 until n) {
            val d = (a[i].toInt() and BYTE_MASK) - (b[i].toInt() and BYTE_MASK)
            if (d != 0) return d
        }
        return a.size - b.size
    }

    private const val BYTE_MASK = 0xFF
    private const val INT_POS_MASK = 0x7FFF_FFFF
}

enum class SmsSecureMessageType(
    val prefixKey: String,
    val wireByte: Byte,
) {
    KEY_EXCHANGE("?TSK", 5),
    SECURE("?TSM", 1),
    PREKEY("?TSP", 2),
    END_SESSION("?TSE", 3),
    XMPP_EXCHANGE("?TSX", 4),
}

/**
 * SMSecure / Silence v3 compatible text-SMS framing:
 * - 4-char GSM-7 Base64 WirePrefix (1000x SHA-1 over message body, XORed with ?TS* marker)
 * - 153-char app-level multipart split & reassembly header ((total-1)<<4 | index, msgId)
 */
object SmsSecureV3Wire {
    const val PREFIX_SIZE = 4
    private const val PREFIX_BYTES = 3
    private const val HASH_ITERATIONS = 1000
    const val MAX_SMS_BODY_CHARS = 153
    private const val PART_HEADER_BYTES = 2
    private const val BYTE_MASK = 0xFF

    fun computeWirePrefix(
        type: SmsSecureMessageType,
        bodyWithoutPrefix: String,
    ): String {
        val md = MessageDigest.getInstance("SHA-1")
        var hash = (type.prefixKey + bodyWithoutPrefix).toByteArray(Charsets.UTF_8)
        repeat(HASH_ITERATIONS) {
            hash = md.digest(hash)
        }
        return Base64.getEncoder().encodeToString(hash.copyOfRange(0, PREFIX_BYTES))
    }

    fun wrapWithPrefix(
        type: SmsSecureMessageType,
        body: String,
    ): String = computeWirePrefix(type, body) + body

    fun detectType(rawSmsText: String): SmsSecureMessageType? {
        if (rawSmsText.length <= PREFIX_SIZE) return null
        val candidate = rawSmsText.substring(0, PREFIX_SIZE)
        val body = rawSmsText.substring(PREFIX_SIZE)
        return SmsSecureMessageType.entries.firstOrNull { type ->
            computeWirePrefix(type, body) == candidate
        }
    }

    fun stripPrefix(rawSmsText: String): Pair<SmsSecureMessageType, String>? {
        val type = detectType(rawSmsText) ?: return null
        return type to rawSmsText.substring(PREFIX_SIZE)
    }

    fun splitMultipart(
        type: SmsSecureMessageType,
        base64Payload: String,
        identifier: Byte,
    ): List<String> {
        val chunkBudget = MAX_SMS_BODY_CHARS - PREFIX_SIZE - PART_HEADER_BYTES * 2
        val rawChunks = base64Payload.chunked(chunkBudget)
        val total = rawChunks.size
        require(total in 1..MAX_PARTS) { "SMSecure multipart limit exceeded: $total" }
        return rawChunks.mapIndexed { idx, chunk ->
            val partByte = (((total - 1) shl 4) or idx).toByte()
            val headerBytes = byteArrayOf(partByte, identifier)
            val headerHex = headerBytes.joinToString("") { "%02X".format(it) }
            wrapWithPrefix(type, headerHex + chunk)
        }
    }

    fun encryptToSmsParts(
        plaintext: String,
        senderKeyPair: SmsX25519KeyPair,
        recipientPublicKey: ByteArray,
        identifier: Byte,
    ): List<String> {
        val key = SmsE2eeCipher.deriveSharedSecret(senderKeyPair.privateKeyBytes, recipientPublicKey)
        val cipher = SmsE2eeCipher.encrypt(plaintext.toByteArray(Charsets.UTF_8), key)
        val packet = senderKeyPair.publicKeyBytes + cipher
        val b64 = Base64.getEncoder().encodeToString(packet)
        return splitMultipart(SmsSecureMessageType.SECURE, b64, identifier)
    }

    fun decryptFromPayload(
        base64Payload: String,
        recipientPrivateKey: ByteArray,
    ): String {
        val packet = Base64.getDecoder().decode(base64Payload)
        require(packet.size > PUBKEY_LEN) { "SMSecure packet too short" }
        val senderPub = packet.copyOfRange(0, PUBKEY_LEN)
        val ivAndCt = packet.copyOfRange(PUBKEY_LEN, packet.size)
        val key = SmsE2eeCipher.deriveSharedSecret(recipientPrivateKey, senderPub)
        return String(SmsE2eeCipher.decrypt(ivAndCt, key), Charsets.UTF_8)
    }

    fun parsePartHeader(bodyWithoutPrefix: String): Pair<Int, Int>? {
        if (bodyWithoutPrefix.length < PART_HEADER_BYTES * 2) return null
        val partByte = bodyWithoutPrefix.substring(0, 2).toIntOrNull(HEX_RADIX) ?: return null
        val total = ((partByte and BYTE_MASK) ushr 4) + 1
        val index = partByte and LOW_NIBBLE
        return index to total
    }

    fun encryptSignalToParts(
        engine: SignalSmsRatchetEngine,
        peerAddress: String,
        plaintext: String,
        identifier: Byte,
    ): List<String> {
        val packet = engine.encrypt(peerAddress, plaintext.toByteArray(Charsets.UTF_8))
        val msgType = if (packet.isPreKeyMessage) SmsSecureMessageType.PREKEY else SmsSecureMessageType.SECURE
        val b64 = Base64.getEncoder().encodeToString(packet.ciphertext)
        return splitMultipart(msgType, b64, identifier)
    }

    fun decryptSignalPayload(
        engine: SignalSmsRatchetEngine,
        peerAddress: String,
        type: SmsSecureMessageType,
        base64Payload: String,
    ): String {
        val raw = Base64.getDecoder().decode(base64Payload)
        val packet =
            SignalEncryptedPacket(
                isPreKeyMessage = type == SmsSecureMessageType.PREKEY,
                ciphertext = raw,
            )
        return String(engine.decrypt(peerAddress, packet), Charsets.UTF_8)
    }

    fun encodeKeyExchangeParts(
        bundle: SmsKeyExchangeBundle,
        identifier: Byte,
    ): List<String> {
        val b64 = Base64.getEncoder().encodeToString(signalJson.encodeToString(bundle).toByteArray(Charsets.UTF_8))
        return splitMultipart(SmsSecureMessageType.KEY_EXCHANGE, b64, identifier)
    }

    fun decodeKeyExchangePayload(base64Payload: String): SmsKeyExchangeBundle {
        val raw = String(Base64.getDecoder().decode(base64Payload), Charsets.UTF_8)
        return signalJson.decodeFromString(raw)
    }

    fun encodeEndSessionPart(identifier: Byte): String =
        splitMultipart(SmsSecureMessageType.END_SESSION, "RU5E", identifier).first()

    private val signalJson = Json { ignoreUnknownKeys = true }
    private const val MAX_PARTS = 16
    private const val PUBKEY_LEN = 32
    private const val HEX_RADIX = 16
    private const val LOW_NIBBLE = 0x0F
}

/**
 * Reassembles multi-part SMSecure v3 text SMS messages keyed by (sender, messageIdentifier).
 */
class MultipartSmsBuffer {
    private val buffers = mutableMapOf<String, MutableMap<Int, String>>()

    @Synchronized
    fun addPart(
        sender: String,
        bodyWithoutPrefix: String,
    ): String? {
        if (bodyWithoutPrefix.length < HEADER_HEX_LEN) return null
        val (index, total) = SmsSecureV3Wire.parsePartHeader(bodyWithoutPrefix) ?: return null
        val idHex = bodyWithoutPrefix.substring(2, HEADER_HEX_LEN)
        val chunk = bodyWithoutPrefix.substring(HEADER_HEX_LEN)
        val key = "$sender:$idHex"
        val map = buffers.getOrPut(key) { mutableMapOf() }
        map[index] = chunk
        if (map.size < total) return null
        buffers.remove(key)
        return (0 until total).joinToString("") { map[it].orEmpty() }
    }

    companion object {
        private const val HEADER_HEX_LEN = 4
    }
}

enum class DekuSmsPacketType(
    val wireByte: Byte,
) {
    KEY_EXCHANGE(1),
    ENCRYPTED_MSG(2),
    END_SESSION(3),
    PREKEY_MSG(4),
}

/**
 * DekuSMS compatible binary data-SMS framing over DATA_SMS_RECEIVED / SmsManager.sendDataMessage,
 * including Signal Double Ratchet packets and multi-part binary chunking (<= 133 bytes per PDU).
 */
object DekuSmsWire {
    const val DATA_SMS_PORT: Short = 10900
    const val MAX_DATA_SMS_BYTES = 133
    private val MAGIC = byteArrayOf('D'.code.toByte(), 'K'.code.toByte(), 'v'.code.toByte(), '1'.code.toByte())
    private const val PUBKEY_LEN = 32
    private const val HEADER_LEN = 4 + 1 + PUBKEY_LEN
    private const val CHUNK_HEADER_LEN = 4 + 1 + 1 + 1 + 1
    private val SIGNAL_MAGIC =
        byteArrayOf('D'.code.toByte(), 'K'.code.toByte(), 'S'.code.toByte(), '2'.code.toByte())
    private val signalJson = Json { ignoreUnknownKeys = true }

    fun isDekuFrame(data: ByteArray): Boolean =
        (data.size >= HEADER_LEN && MAGIC.indices.all { data[it] == MAGIC[it] }) ||
            (data.size >= CHUNK_HEADER_LEN && SIGNAL_MAGIC.indices.all { data[it] == SIGNAL_MAGIC[it] })

    fun encodeSignalFrames(
        type: DekuSmsPacketType,
        payload: ByteArray,
        msgId: Byte,
    ): List<ByteArray> {
        val budget = MAX_DATA_SMS_BYTES - CHUNK_HEADER_LEN
        val total = maxOf(1, (payload.size + budget - 1) / budget)
        require(total <= MAX_BINARY_PARTS) { "DekuSMS binary frame exceeds $MAX_BINARY_PARTS parts" }
        return (0 until total).map { idx ->
            val start = idx * budget
            val end = minOf(payload.size, start + budget)
            val slice = payload.copyOfRange(start, end)
            ByteBuffer
                .allocate(CHUNK_HEADER_LEN + slice.size)
                .put(SIGNAL_MAGIC)
                .put(type.wireByte)
                .put(msgId)
                .put(idx.toByte())
                .put(total.toByte())
                .put(slice)
                .array()
        }
    }

    fun encodeSignalMessageFrames(
        engine: SignalSmsRatchetEngine,
        peerAddress: String,
        plaintext: String,
        msgId: Byte,
    ): List<ByteArray> {
        val pkt = engine.encrypt(peerAddress, plaintext.toByteArray(Charsets.UTF_8))
        val type = if (pkt.isPreKeyMessage) DekuSmsPacketType.PREKEY_MSG else DekuSmsPacketType.ENCRYPTED_MSG
        return encodeSignalFrames(type, pkt.ciphertext, msgId)
    }

    fun encodeKeyExchangeFrames(
        bundle: SmsKeyExchangeBundle,
        msgId: Byte,
    ): List<ByteArray> {
        val raw = signalJson.encodeToString(bundle).toByteArray(Charsets.UTF_8)
        return encodeSignalFrames(DekuSmsPacketType.KEY_EXCHANGE, raw, msgId)
    }

    fun isSignalFrame(data: ByteArray): Boolean =
        data.size >= CHUNK_HEADER_LEN && SIGNAL_MAGIC.indices.all { data[it] == SIGNAL_MAGIC[it] }

    private const val MAX_BINARY_PARTS = 16

    fun encodeEncryptedMessage(
        plaintext: String,
        senderKeyPair: SmsX25519KeyPair,
        recipientPublicKey: ByteArray,
    ): ByteArray {
        val key = SmsE2eeCipher.deriveSharedSecret(senderKeyPair.privateKeyBytes, recipientPublicKey)
        val ivAndCt = SmsE2eeCipher.encrypt(plaintext.toByteArray(Charsets.UTF_8), key)
        return ByteBuffer
            .allocate(HEADER_LEN + ivAndCt.size)
            .put(MAGIC)
            .put(DekuSmsPacketType.ENCRYPTED_MSG.wireByte)
            .put(senderKeyPair.publicKeyBytes)
            .put(ivAndCt)
            .array()
    }

    fun decodeEncryptedMessage(
        frame: ByteArray,
        recipientPrivateKey: ByteArray,
    ): Pair<DekuSmsPacketType, String>? {
        if (!isDekuFrame(frame)) return null
        val typeByte = frame[MAGIC.size]
        val type = DekuSmsPacketType.entries.firstOrNull { it.wireByte == typeByte } ?: return null
        val senderPub = frame.copyOfRange(MAGIC.size + 1, HEADER_LEN)
        val payload = frame.copyOfRange(HEADER_LEN, frame.size)
        val key = SmsE2eeCipher.deriveSharedSecret(recipientPrivateKey, senderPub)
        val plain = String(SmsE2eeCipher.decrypt(payload, key), Charsets.UTF_8)
        return type to plain
    }
}

data class AssembledBinaryFrame(
    val type: DekuSmsPacketType,
    val payload: ByteArray,
)

class BinarySmsChunkBuffer {
    private val parts = mutableMapOf<String, MutableMap<Int, ByteArray>>()

    @Synchronized
    fun addChunk(
        sender: String,
        frame: ByteArray,
    ): AssembledBinaryFrame? {
        if (!DekuSmsWire.isSignalFrame(frame)) return null
        val type = DekuSmsPacketType.entries.firstOrNull { it.wireByte == frame[IDX_TYPE] } ?: return null
        val msgId = frame[IDX_MSG_ID].toInt() and BYTE_MASK
        val idx = frame[IDX_PART].toInt() and BYTE_MASK
        val total = frame[IDX_TOTAL].toInt() and BYTE_MASK
        val chunk = frame.copyOfRange(HEADER_LEN, frame.size)
        val key = "$sender:$msgId"
        val map = parts.getOrPut(key) { mutableMapOf() }
        map[idx] = chunk
        if (map.size < total) return null
        parts.remove(key)
        val size = (0 until total).sumOf { map[it]?.size ?: 0 }
        val out = ByteBuffer.allocate(size)
        for (i in 0 until total) {
            map[i]?.let(out::put)
        }
        return AssembledBinaryFrame(type, out.array())
    }

    companion object {
        private const val IDX_TYPE = 4
        private const val IDX_MSG_ID = 5
        private const val IDX_PART = 6
        private const val IDX_TOTAL = 7
        private const val HEADER_LEN = 8
        private const val BYTE_MASK = 0xFF
    }
}

object SmsFormatDetector {
    fun detectText(body: String): SmsEncryptionFormat =
        if (SmsSecureV3Wire.detectType(body) != null) {
            SmsEncryptionFormat.SMSECURE_V3
        } else {
            SmsEncryptionFormat.PLAINTEXT_ONLY
        }

    fun detectBinary(data: ByteArray): SmsEncryptionFormat =
        if (DekuSmsWire.isDekuFrame(data)) {
            SmsEncryptionFormat.DEKUSMS
        } else {
            SmsEncryptionFormat.PLAINTEXT_ONLY
        }
}
