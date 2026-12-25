package com.birmessenger.protocol.mumble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.math.sin

class MumbleTests {
    @Test
    fun roundTripsControlFramingAndTextMessageProto() {
        val textPayload = MumbleWireCodec.encodeTextMessage(channelId = 3, message = "Hello Mumble!")
        assertEquals("Hello Mumble!", MumbleWireCodec.decodeStringField(textPayload, 5))

        val bos = ByteArrayOutputStream()
        MumbleWireCodec.writeControlFrame(DataOutputStream(bos), MumbleControlType.TEXT_MESSAGE, textPayload)
        val frame = MumbleWireCodec.readControlFrame(DataInputStream(ByteArrayInputStream(bos.toByteArray())))
        assertNotNull(frame)
        assertEquals(MumbleControlType.TEXT_MESSAGE, frame!!.type)
        assertArrayEquals(textPayload, frame.payload)
    }

    @Test
    fun roundTripsMumbleVarints() {
        for (value in listOf(0L, 42L, 127L, 128L, 16_383L, 200_000L, 10_000_000L)) {
            val encoded = MumbleWireCodec.encodeMumbleVarint(value)
            val (decoded, next) = MumbleWireCodec.decodeMumbleVarint(encoded)
            assertEquals(value, decoded)
            assertEquals(encoded.size, next)
        }
    }

    @Test
    fun roundTripsOcb2Aes128AndRejectsTampering() {
        val key = ByteArray(16) { it.toByte() }
        val nonce = ByteArray(16) { (it + 32).toByte() }
        val cipher = MumbleOcb2Aes128(key)
        val plain = "Voice packet Opus frame payload 1234567890!".toByteArray(Charsets.UTF_8)
        val sealed = cipher.encrypt(plain, nonce)
        val opened = cipher.decrypt(sealed, nonce)
        assertNotNull(opened)
        assertArrayEquals(plain, opened)

        val tampered = sealed.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        assertNull(cipher.decrypt(tampered, nonce))
    }

    @Test
    fun roundTripsConcentusOpusEncodeDecode() {
        val codec = ConcentusOpusCodec()
        val pcm =
            ShortArray(ConcentusOpusCodec.DEFAULT_FRAME_SIZE) { i ->
                (sin(i * 0.05) * 10_000).toInt().toShort()
            }
        val opus = codec.encode(pcm)
        assertTrue(opus.isNotEmpty())
        val decoded = codec.decode(opus)
        assertEquals(pcm.size, decoded.size)
    }
}
