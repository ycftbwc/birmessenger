package com.birmessenger.core.service

import com.birmessenger.core.model.ProtocolType
import kotlin.math.min

/**
 * Pure battery/latency keepalive and exponential reconnect backoff policy.
 * Keeps persistent connections resilient under Doze without FCM or GMS.
 */
object AdaptiveKeepalivePolicy {
    private const val BASE_BACKOFF_MS = 2_000L
    private const val MAX_BACKOFF_MS = 5 * 60 * 1_000L
    private const val MAX_EXPONENT = 8

    fun keepaliveIntervalMs(
        protocol: ProtocolType,
        screenOn: Boolean,
        dozeMode: Boolean,
        isMetered: Boolean,
    ): Long {
        val baseSeconds =
            when (protocol) {
                ProtocolType.IRC -> if (screenOn) 60L else 180L
                ProtocolType.XMPP -> if (screenOn) 90L else 240L
                ProtocolType.MATRIX -> if (screenOn) 60L else 180L
                ProtocolType.SIP -> if (screenOn) 45L else 120L
                ProtocolType.DELTA_CHAT -> if (screenOn) 120L else 300L
                ProtocolType.EMAIL -> if (screenOn) 300L else 900L
                ProtocolType.MUMBLE -> 15L
                ProtocolType.SMS -> 0L // OS broadcast driven
            }
        if (baseSeconds == 0L) return 0L
        var multiplier = 1.0
        if (dozeMode) multiplier *= 2.0
        if (isMetered && !screenOn) multiplier *= 1.5
        return (baseSeconds * 1_000L * multiplier).toLong()
    }

    fun reconnectBackoffMs(
        attempt: Int,
        jitterRatio: Double = 0.0,
    ): Long {
        val safeAttempt = attempt.coerceIn(0, MAX_EXPONENT)
        val raw = BASE_BACKOFF_MS shl safeAttempt
        val capped = min(raw, MAX_BACKOFF_MS)
        val clampedJitter = jitterRatio.coerceIn(-0.25, 0.25)
        return (capped * (1.0 + clampedJitter)).toLong().coerceAtLeast(BASE_BACKOFF_MS)
    }
}
