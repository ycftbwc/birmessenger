package com.birmessenger.core.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretRedactorTest {
    @Test
    fun `redacts bearer tokens and key value secrets`() {
        val raw = "Authorization: Bearer abc.def_123 password=hunter2 token:s3cr3t host=example.org"
        val sanitized = SecretRedactor.redact(raw)
        assertFalse(sanitized.contains("abc.def_123"))
        assertFalse(sanitized.contains("hunter2"))
        assertFalse(sanitized.contains("s3cr3t"))
        assertTrue(sanitized.contains("host=example.org"))
        assertTrue(sanitized.contains("[REDACTED]"))
    }

    @Test
    fun `redacts PEM private key blocks`() {
        val raw = "key=-----BEGIN PRIVATE KEY-----\nMIIEvAIBADAN\n-----END PRIVATE KEY----- ok"
        val sanitized = SecretRedactor.redact(raw)
        assertFalse(sanitized.contains("MIIEvAIBADAN"))
        assertTrue(sanitized.contains("[REDACTED"))
    }
}
