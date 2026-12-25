package com.birmessenger.protocol.sms

import com.birmessenger.core.model.SmsEncryptionFormat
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
    fun roundTripsDekuSmsBinaryDataFrame() {
        val alice = SmsE2eeCipher.generateKeyPair()
        val bob = SmsE2eeCipher.generateKeyPair()
        val frame = DekuSmsWire.encodeEncryptedMessage("DekuSMS secret!", alice, bob.publicKeyBytes)
        assertEquals(SmsEncryptionFormat.DEKUSMS, SmsFormatDetector.detectBinary(frame))
        val decoded = DekuSmsWire.decodeEncryptedMessage(frame, bob.privateKeyBytes)
        assertNotNull(decoded)
        assertEquals(DekuSmsPacketType.ENCRYPTED_MSG, decoded!!.first)
        assertEquals("DekuSMS secret!", decoded.second)
        assertEquals(
            SmsEncryptionFormat.PLAINTEXT_ONLY,
            SmsFormatDetector.detectBinary(Base64.getDecoder().decode("AAAA")),
        )
    }
}
