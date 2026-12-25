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
    private const val MILLIS_PER_SECOND = 1_000L
    private const val DOZE_MULTIPLIER = 2.0
    private const val METERED_IDLE_MULTIPLIER = 1.5
    private const val MAX_JITTER_RATIO = 0.25

    private val ACTIVE_SECONDS: Map<ProtocolType, Long> =
        mapOf(
            ProtocolType.IRC to 60L,
            ProtocolType.XMPP to 90L,
            ProtocolType.MATRIX to 60L,
            ProtocolType.SIP to 45L,
            ProtocolType.DELTA_CHAT to 120L,
            ProtocolType.EMAIL to 300L,
            ProtocolType.MUMBLE to 15L,
            ProtocolType.SMS to 0L,
        )

    private val IDLE_SECONDS: Map<ProtocolType, Long> =
        mapOf(
            ProtocolType.IRC to 180L,
            ProtocolType.XMPP to 240L,
            ProtocolType.MATRIX to 180L,
            ProtocolType.SIP to 120L,
            ProtocolType.DELTA_CHAT to 300L,
            ProtocolType.EMAIL to 900L,
            ProtocolType.MUMBLE to 15L,
            ProtocolType.SMS to 0L,
        )

    fun keepaliveIntervalMs(
        protocol: ProtocolType,
        screenOn: Boolean,
        dozeMode: Boolean,
        isMetered: Boolean,
    ): Long {
        val baseSeconds = (if (screenOn) ACTIVE_SECONDS[protocol] else IDLE_SECONDS[protocol]) ?: 0L
        if (baseSeconds == 0L) return 0L
        val dozeFactor = if (dozeMode) DOZE_MULTIPLIER else 1.0
        val meteredFactor = if (isMetered && !screenOn) METERED_IDLE_MULTIPLIER else 1.0
        return (baseSeconds * MILLIS_PER_SECOND * dozeFactor * meteredFactor).toLong()
    }

    fun reconnectBackoffMs(
        attempt: Int,
        jitterRatio: Double = 0.0,
    ): Long {
        val safeAttempt = attempt.coerceIn(0, MAX_EXPONENT)
        val raw = BASE_BACKOFF_MS shl safeAttempt
        val capped = min(raw, MAX_BACKOFF_MS)
        val clampedJitter = jitterRatio.coerceIn(-MAX_JITTER_RATIO, MAX_JITTER_RATIO)
        return (capped * (1.0 + clampedJitter)).toLong().coerceAtLeast(BASE_BACKOFF_MS)
    }
}
