package com.birmessenger.protocol.sip

import com.birmessenger.core.model.SecurityLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SipTests {
    @Test
    fun validatesUrisAndMapsSecurityLevels() {
        assertTrue(SipUriValidator.isValidUri("sips:alice@sip.example.org:5061"))
        assertTrue(SipUriValidator.isValidUri("sip:bob@example.org"))
        assertFalse(SipUriValidator.isValidUri("not-a-sip-uri"))
        assertEquals("sips:alice@example.org", SipUriValidator.normalizeToSips("alice", "EXAMPLE.ORG"))
        assertEquals("example.org", SipUriValidator.extractDomain("sips:alice@EXAMPLE.ORG:5061"))
        assertEquals(SecurityLevel.E2EE_VERIFIED, SipUriValidator.securityLevelForMedia("ZRTP", sasVerified = true))
        assertEquals(SecurityLevel.E2EE_UNVERIFIED, SipUriValidator.securityLevelForMedia("ZRTP", sasVerified = false))
        assertEquals(SecurityLevel.TRANSPORT_TLS, SipUriValidator.securityLevelForMedia("SRTP", sasVerified = false))
        assertEquals(SecurityLevel.PLAINTEXT, SipUriValidator.securityLevelForMedia("None", sasVerified = false))
    }
}
