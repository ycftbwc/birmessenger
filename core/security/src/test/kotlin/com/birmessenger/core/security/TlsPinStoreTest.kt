package com.birmessenger.core.security

import org.junit.Assert.assertEquals
import org.junit.Test

class TlsPinStoreTest {
    private val pinA = "a".repeat(64)
    private val pinB = "b".repeat(64)

    @Test
    fun `detects unpinned, matched, and mismatched pins`() {
        val store = TlsPinStore()
        assertEquals(PinVerificationResult.UNPINNED, store.verify("irc.example.org", 6697, pinA))
        store.pin("IRC.EXAMPLE.ORG", 6697, pinA.chunked(2).joinToString(":"))
        assertEquals(PinVerificationResult.MATCHED, store.verify("irc.example.org", 6697, pinA))
        assertEquals(PinVerificationResult.MISMATCH, store.verify("irc.example.org", 6697, pinB))
        store.removePin("irc.example.org", 6697)
        assertEquals(PinVerificationResult.UNPINNED, store.verify("irc.example.org", 6697, pinA))
    }
}
