package com.birmessenger.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityLevelTest {
    @Test
    fun `downgrade detection enforces strict ordering`() {
        assertTrue(SecurityLevel.E2EE_VERIFIED.isDowngradeTo(SecurityLevel.E2EE_UNVERIFIED))
        assertTrue(SecurityLevel.E2EE_UNVERIFIED.isDowngradeTo(SecurityLevel.TRANSPORT_TLS))
        assertTrue(SecurityLevel.TRANSPORT_TLS.isDowngradeTo(SecurityLevel.PLAINTEXT))
        assertFalse(SecurityLevel.TRANSPORT_TLS.isDowngradeTo(SecurityLevel.E2EE_UNVERIFIED))
        assertFalse(SecurityLevel.E2EE_VERIFIED.isDowngradeTo(SecurityLevel.E2EE_VERIFIED))
    }

    @Test
    fun `end to end encrypted flag only matches E2EE tiers`() {
        assertFalse(SecurityLevel.PLAINTEXT.isEndToEndEncrypted())
        assertFalse(SecurityLevel.TRANSPORT_TLS.isEndToEndEncrypted())
        assertTrue(SecurityLevel.E2EE_UNVERIFIED.isEndToEndEncrypted())
        assertTrue(SecurityLevel.E2EE_VERIFIED.isEndToEndEncrypted())
    }

    @Test
    fun `all eight supported protocols expose non-blank badges`() {
        assertEquals(8, ProtocolType.entries.size)
        ProtocolType.entries.forEach { protocol ->
            assertTrue(protocol.displayName.isNotBlank())
            assertTrue(protocol.badgeCode.isNotBlank())
        }
    }
}
