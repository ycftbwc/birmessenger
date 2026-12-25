package com.birmessenger.protocol.mumble

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer

enum class MumbleControlType(
    val id: Int,
) {
    VERSION(0),
    UDP_TUNNEL(1),
    AUTHENTICATE(2),
    PING(3),
    REJECT(4),
    SERVER_SYNC(5),
    CHANNEL_REMOVE(6),
    CHANNEL_STATE(7),
    USER_REMOVE(8),
    USER_STATE(9),
    TEXT_MESSAGE(11),
    CRYPT_SETUP(15),
    PERMISSION_QUERY(20),
    ;

    companion object {
        fun fromId(id: Int): MumbleControlType? = entries.firstOrNull { it.id == id }
    }
}

data class MumbleControlFrame(
    val type: MumbleControlType,
    val payload: ByteArray,
)

/**
 * Pure Kotlin Mumble 1.4/1.5 TCP 6-byte framing, minimal protobuf wire codec (zero protobuf-java dep),
 * and legacy Mumble varint voice packet codec.
 */
@Suppress("MagicNumber")
object MumbleWireCodec {
    private const val MAX_FRAME_BYTES = 8 * 1024 * 1024

    fun writeControlFrame(
        out: DataOutputStream,
        type: MumbleControlType,
        payload: ByteArray,
    ) {
        out.writeShort(type.id)
        out.writeInt(payload.size)
        out.write(payload)
        out.flush()
    }

    fun readControlFrame(input: DataInputStream): MumbleControlFrame? {
        val typeId = input.readUnsignedShort()
        val length = input.readInt()
        require(length in 0..MAX_FRAME_BYTES) { "Invalid Mumble frame length: $length" }
        val bytes = ByteArray(length)
        input.readFully(bytes)
        val type = MumbleControlType.fromId(typeId) ?: return null
        return MumbleControlFrame(type, bytes)
    }

    fun encodeVersionMessage(
        versionV1: Int,
        release: String,
        os: String = "Android",
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 1, versionV1.toLong() and UINT32_MASK)
        writeStringField(out, 2, release)
        writeStringField(out, 3, os)
        return out.toByteArray()
    }

    fun encodeAuthenticateMessage(
        username: String,
        password: String?,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeStringField(out, 1, username)
        if (!password.isNullOrEmpty()) writeStringField(out, 2, password)
        writeVarintField(out, 5, 1L) // opus = true
        return out.toByteArray()
    }

    fun encodeTextMessage(
        channelId: Int,
        message: String,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 3, channelId.toLong() and UINT32_MASK)
        writeStringField(out, 5, message)
        return out.toByteArray()
    }

    fun encodeDirectTextMessage(
        sessionId: Int,
        message: String,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 2, sessionId.toLong() and UINT32_MASK)
        writeStringField(out, 5, message)
        return out.toByteArray()
    }

    fun encodeJoinChannel(channelId: Int): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 5, channelId.toLong() and UINT32_MASK)
        return out.toByteArray()
    }

    fun encodeSelfMuteDeaf(
        selfMute: Boolean,
        selfDeaf: Boolean,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 6, if (selfMute) 1L else 0L)
        writeVarintField(out, 7, if (selfDeaf) 1L else 0L)
        return out.toByteArray()
    }

    fun decodeVarintField(
        bytes: ByteArray,
        targetFieldNumber: Int,
    ): Long? {
        var idx = 0
        while (idx < bytes.size) {
            val (tag, nextIdx) = readProtoVarint(bytes, idx)
            val fieldNo = (tag ushr 3).toInt()
            val wireType = (tag and 0x07).toInt()
            idx = nextIdx
            when (wireType) {
                0 -> {
                    val (v, after) = readProtoVarint(bytes, idx)
                    if (fieldNo == targetFieldNumber) return v
                    idx = after
                }
                2 -> {
                    val (len, bodyStart) = readProtoVarint(bytes, idx)
                    idx = bodyStart + len.toInt()
                }
                else -> return null
            }
        }
        return null
    }

    fun decodeBytesField(
        bytes: ByteArray,
        targetFieldNumber: Int,
    ): ByteArray? {
        var idx = 0
        while (idx < bytes.size) {
            val (tag, nextIdx) = readProtoVarint(bytes, idx)
            val fieldNo = (tag ushr 3).toInt()
            val wireType = (tag and 0x07).toInt()
            idx = nextIdx
            when (wireType) {
                0 -> idx = readProtoVarint(bytes, idx).second
                2 -> {
                    val (len, bodyStart) = readProtoVarint(bytes, idx)
                    val end = bodyStart + len.toInt()
                    if (fieldNo == targetFieldNumber && end <= bytes.size) {
                        return bytes.copyOfRange(bodyStart, end)
                    }
                    idx = end
                }
                else -> return null
            }
        }
        return null
    }

    fun encodeLegacyAudioPacket(
        sequence: Long,
        opusFrame: ByteArray,
        posX: Float? = null,
        posY: Float? = null,
        posZ: Float? = null,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x80) // type 4 (Opus) << 5 | target 0
        out.write(encodeMumbleVarint(sequence))
        out.write(encodeMumbleVarint(opusFrame.size.toLong()))
        out.write(opusFrame)
        if (posX != null && posY != null && posZ != null) {
            val buf =
                ByteBuffer
                    .allocate(12)
                    .putFloat(posX)
                    .putFloat(posY)
                    .putFloat(posZ)
            out.write(buf.array())
        }
        return out.toByteArray()
    }

    fun decodeLegacyAudioPacket(packet: ByteArray): Pair<Long, ByteArray>? {
        if (packet.size < 3) return null
        val (seq, afterSeq) = decodeMumbleVarint(packet, 1)
        val (lenRaw, bodyStart) = decodeMumbleVarint(packet, afterSeq)
        val opusLen = (lenRaw and 0x1FFF).toInt()
        if (bodyStart + opusLen > packet.size) return null
        return seq to packet.copyOfRange(bodyStart, bodyStart + opusLen)
    }

    fun decodeStringField(
        bytes: ByteArray,
        targetFieldNumber: Int,
    ): String? {
        var idx = 0
        while (idx < bytes.size) {
            val (tag, nextIdx) = readProtoVarint(bytes, idx)
            val fieldNo = (tag ushr 3).toInt()
            val wireType = (tag and 0x07).toInt()
            idx = nextIdx
            when (wireType) {
                0 -> idx = readProtoVarint(bytes, idx).second
                2 -> {
                    val (len, bodyStart) = readProtoVarint(bytes, idx)
                    val end = bodyStart + len.toInt()
                    if (fieldNo == targetFieldNumber && end <= bytes.size) {
                        return String(bytes, bodyStart, len.toInt(), Charsets.UTF_8)
                    }
                    idx = end
                }
                else -> return null
            }
        }
        return null
    }

    fun encodeMumbleVarint(value: Long): ByteArray =
        when {
            value in 0L..0x7FL -> byteArrayOf(value.toByte())
            value in 0L..0x3FFFL ->
                byteArrayOf(((value shr 8) or 0x80L).toByte(), (value and 0xFFL).toByte())
            value in 0L..0x1F_FFFFL ->
                byteArrayOf(
                    ((value shr 16) or 0xC0L).toByte(),
                    ((value shr 8) and 0xFFL).toByte(),
                    (value and 0xFFL).toByte(),
                )
            else ->
                ByteBuffer
                    .allocate(5)
                    .put(0xF0.toByte())
                    .putInt(value.toInt())
                    .array()
        }

    fun decodeMumbleVarint(
        data: ByteArray,
        offset: Int = 0,
    ): Pair<Long, Int> {
        val v = data[offset].toInt() and 0xFF
        return when {
            (v and 0x80) == 0 -> v.toLong() to (offset + 1)
            (v and 0xC0) == 0x80 ->
                (((v and 0x3F) shl 8) or (data[offset + 1].toInt() and 0xFF)).toLong() to (offset + 2)
            (v and 0xE0) == 0xC0 ->
                (
                    ((v and 0x1F) shl 16) or
                        ((data[offset + 1].toInt() and 0xFF) shl 8) or
                        (data[offset + 2].toInt() and 0xFF)
                ).toLong() to (offset + 3)
            else -> {
                val raw = ByteBuffer.wrap(data, offset + 1, 4).int
                (raw.toLong() and UINT32_MASK) to (offset + 5)
            }
        }
    }

    private fun writeVarintField(
        out: ByteArrayOutputStream,
        fieldNo: Int,
        value: Long,
    ) {
        writeProtoVarint(out, ((fieldNo shl 3) or 0).toLong())
        writeProtoVarint(out, value)
    }

    private fun writeStringField(
        out: ByteArrayOutputStream,
        fieldNo: Int,
        value: String,
    ) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeProtoVarint(out, ((fieldNo shl 3) or 2).toLong())
        writeProtoVarint(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeProtoVarint(
        out: ByteArrayOutputStream,
        value: Long,
    ) {
        var v = value
        while ((v and 0x7FL.inv()) != 0L) {
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    private fun readProtoVarint(
        bytes: ByteArray,
        start: Int,
    ): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var idx = start
        while (idx < bytes.size) {
            val b = bytes[idx].toInt() and 0xFF
            idx += 1
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result to idx
            shift += 7
        }
        return result to idx
    }

    private const val UINT32_MASK = 0xFFFF_FFFFL
}
