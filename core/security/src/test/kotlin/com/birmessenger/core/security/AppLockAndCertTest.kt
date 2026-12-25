package com.birmessenger.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockAndCertTest {
    @Test
    fun pinHashVerifiesCorrectly() {
        val hash = PinHashCodec.hashPin("4829")
        assertTrue(PinHashCodec.verifyPin("4829", hash))
        assertFalse(PinHashCodec.verifyPin("0000", hash))
        assertFalse(PinHashCodec.verifyPin("4829", null))
        assertFalse(PinHashCodec.verifyPin("4829", "invalid"))
    }

    @Test
    fun generatesSelfSignedPkcs12WithStableFingerprint() {
        val password = "test-cert-password".toCharArray()
        val p12 = X509ClientCertManager.generatePkcs12("alice@birmessenger", password)
        assertTrue(p12.isNotEmpty())
        val fpr1 = X509ClientCertManager.extractCertFingerprint(p12, password)
        val fpr2 = X509ClientCertManager.extractCertFingerprint(p12, password)
        assertEquals(fpr1, fpr2)
        // SHA-256 = 32 bytes = 64 hex chars + 31 colons = 95 chars
        assertEquals(95, fpr1.length)
    }
}
