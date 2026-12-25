package com.birmessenger.protocol.sms

import com.birmessenger.core.model.SmsEncryptionFormat
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class SmsTests {
    @Test
    fun countsGsm7AndUcs2Segments() {
        val singleGsm = SmsSegmentCounter.measure("Hello world")
        assertEquals(SmsEncoding.GSM_7, singleGsm.encoding)
        assertEquals(1, singleGsm.segmentCount)

        val multiGsm = SmsSegmentCounter.measure("A".repeat(161))
        assertEquals(2, multiGsm.segmentCount)

        val ucs2 = SmsSegmentCounter.measure("Merhaba 🔒".repeat(10))
        assertEquals(SmsEncoding.UCS_2, ucs2.encoding)
        assertEquals(2, ucs2.segmentCount)
    }

    @Test
    fun roundTripsSmsSecureV3WirePrefixMultipartAndCrypto() {
        val alice = SmsE2eeCipher.generateKeyPair()
        val bob = SmsE2eeCipher.generateKeyPair()

        val message = "Secret SMSecure v3 message! ".repeat(8)
        val parts = SmsSecureV3Wire.encryptToSmsParts(message, alice, bob.publicKeyBytes, identifier = 0x2A)
        assertTrue(parts.size >= 2)
        assertTrue(parts.all { it.length <= SmsSecureV3Wire.MAX_SMS_BODY_CHARS })

        val buffer = MultipartSmsBuffer()
        var assembled: String? = null
        parts.forEach { part ->
            assertEquals(SmsEncryptionFormat.SMSECURE_V3, SmsFormatDetector.detectText(part))
            val stripped = SmsSecureV3Wire.stripPrefix(part)
            assertNotNull(stripped)
            assertEquals(SmsSecureMessageType.SECURE, stripped!!.first)
            assembled = buffer.addPart("+15550001", stripped.second)
        }
        assertNotNull(assembled)
        assertEquals(message, SmsSecureV3Wire.decryptFromPayload(assembled!!, bob.privateKeyBytes))
        assertEquals(
            SmsE2eeCipher.safetyNumber(alice.publicKeyBytes, bob.publicKeyBytes),
            SmsE2eeCipher.safetyNumber(bob.publicKeyBytes, alice.publicKeyBytes),
        )
        assertNull(SmsSecureV3Wire.detectType("Plain unencrypted hello"))
    }

    @Test
    fun roundTripsSignalDoubleRatchetOverSmsSecureV3() {
        val alice = SignalSmsRatchetEngine("+15550001", FileSignalProtocolStore.loadOrCreate(null))
        val bob = SignalSmsRatchetEngine("+15550002", FileSignalProtocolStore.loadOrCreate(null))

        val bobBundle = bob.exportPreKeyBundle()
        alice.processRemotePreKeyBundle("+15550002", bobBundle)
        assertTrue(alice.hasSession("+15550002"))

        val parts1 = SmsSecureV3Wire.encryptSignalToParts(alice, "+15550002", "Hi Bob via Signal!", 1)
        val buf = MultipartSmsBuffer()
        var lastType: SmsSecureMessageType? = null
        var payload1: String? = null
        parts1.forEach { part ->
            val stripped = SmsSecureV3Wire.stripPrefix(part)!!
            lastType = stripped.first
            payload1 = buf.addPart("+15550001", stripped.second)
        }
        assertEquals(SmsSecureMessageType.PREKEY, lastType)
        assertEquals(
            "Hi Bob via Signal!",
            SmsSecureV3Wire.decryptSignalPayload(bob, "+15550001", lastType!!, payload1!!),
        )

        val parts2 = SmsSecureV3Wire.encryptSignalToParts(bob, "+15550001", "Reply ratchet step", 2)
        var type2: SmsSecureMessageType? = null
        var payload2: String? = null
        parts2.forEach { part ->
            val stripped = SmsSecureV3Wire.stripPrefix(part)!!
            type2 = stripped.first
            payload2 = buf.addPart("+15550002", stripped.second)
        }
        assertEquals(SmsSecureMessageType.SECURE, type2)
        assertEquals(
            "Reply ratchet step",
            SmsSecureV3Wire.decryptSignalPayload(alice, "+15550002", type2!!, payload2!!),
        )
        assertEquals(alice.safetyNumber("+15550002"), bob.safetyNumber("+15550001"))

        alice.endSession("+15550002")
        assertTrue(!alice.hasSession("+15550002"))
    }

    @Test
    fun roundTripsDekuSmsSignalChunkedBinaryFrames() {
        val alice = SignalSmsRatchetEngine("+15550001", FileSignalProtocolStore.loadOrCreate(null))
        val bob = SignalSmsRatchetEngine("+15550002", FileSignalProtocolStore.loadOrCreate(null))

        val kxFrames = DekuSmsWire.encodeKeyExchangeFrames(bob.exportPreKeyBundle(), msgId = 7)
        assertTrue(kxFrames.all { it.size <= DekuSmsWire.MAX_DATA_SMS_BYTES })
        val rxBuf = BinarySmsChunkBuffer()
        var kxAssembled: AssembledBinaryFrame? = null
        kxFrames.forEach { f ->
            assertEquals(SmsEncryptionFormat.DEKUSMS, SmsFormatDetector.detectBinary(f))
            kxAssembled = rxBuf.addChunk("+15550002", f)
        }
        assertNotNull(kxAssembled)
        assertEquals(DekuSmsPacketType.KEY_EXCHANGE, kxAssembled!!.type)
        val decodedBundle =
            Json.decodeFromString<SmsKeyExchangeBundle>(String(kxAssembled!!.payload, Charsets.UTF_8))
        alice.processRemotePreKeyBundle("+15550002", decodedBundle)

        val msgFrames = DekuSmsWire.encodeSignalMessageFrames(alice, "+15550002", "Deku Signal payload", msgId = 8)
        var msgAssembled: AssembledBinaryFrame? = null
        msgFrames.forEach { f -> msgAssembled = rxBuf.addChunk("+15550001", f) }
        assertNotNull(msgAssembled)
        val plain =
            bob.decrypt(
                "+15550001",
                SignalEncryptedPacket(
                    isPreKeyMessage = msgAssembled!!.type == DekuSmsPacketType.PREKEY_MSG,
                    ciphertext = msgAssembled!!.payload,
                ),
            )
        assertEquals("Deku Signal payload", String(plain, Charsets.UTF_8))
        assertEquals(
            SmsEncryptionFormat.PLAINTEXT_ONLY,
            SmsFormatDetector.detectBinary(Base64.getDecoder().decode("AAAA")),
        )
    }

    @Test
    fun roundTripsEncryptedMmsAttachmentBlob() {
        val raw = "Encrypted MMS binary attachment".toByteArray(Charsets.UTF_8)
        val blob = SmsEncryptedMmsCodec.encrypt(raw)
        val decrypted = SmsEncryptedMmsCodec.decrypt(blob.ciphertext, blob.keyB64, blob.ivB64, blob.sha256Hex)
        assertArrayEquals(raw, decrypted)
    }
}
