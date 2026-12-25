package com.birmessenger.core.service

import com.birmessenger.core.model.ProtocolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveKeepalivePolicyTest {
    @Test
    fun `keepalive stretches on screen off and Doze`() {
        val active =
            AdaptiveKeepalivePolicy.keepaliveIntervalMs(
                protocol = ProtocolType.XMPP,
                screenOn = true,
                dozeMode = false,
                isMetered = false,
            )
        val doze =
            AdaptiveKeepalivePolicy.keepaliveIntervalMs(
                protocol = ProtocolType.XMPP,
                screenOn = false,
                dozeMode = true,
                isMetered = true,
            )
        assertTrue(doze > active)
        assertEquals(0L, AdaptiveKeepalivePolicy.keepaliveIntervalMs(ProtocolType.SMS, true, false, false))
    }

    @Test
    fun `reconnect backoff caps at five minutes`() {
        val first = AdaptiveKeepalivePolicy.reconnectBackoffMs(attempt = 0)
        val tenth = AdaptiveKeepalivePolicy.reconnectBackoffMs(attempt = 10)
        assertEquals(2_000L, first)
        assertEquals(300_000L, tenth)
    }
}
