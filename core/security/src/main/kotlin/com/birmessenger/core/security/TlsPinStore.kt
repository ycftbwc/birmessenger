package com.birmessenger.core.security

enum class PinVerificationResult {
    UNPINNED,
    MATCHED,
    MISMATCH,
}

/**
 * Explicit TOFU certificate pin tracker keyed by (host, port).
 * Pure logic backed by a pluggable map storage for deterministic JVM unit testing.
 */
class TlsPinStore(
    private val backing: MutableMap<String, String> = mutableMapOf(),
) {
    @Synchronized
    fun verify(
        host: String,
        port: Int,
        sha256Hex: String,
    ): PinVerificationResult {
        val normalizedHost = host.trim().lowercase()
        val normalizedPin = normalizeHex(sha256Hex)
        val existing = backing[key(normalizedHost, port)] ?: return PinVerificationResult.UNPINNED
        return if (constantTimeEquals(existing, normalizedPin)) {
            PinVerificationResult.MATCHED
        } else {
            PinVerificationResult.MISMATCH
        }
    }

    @Synchronized
    fun pin(
        host: String,
        port: Int,
        sha256Hex: String,
    ) {
        val normalizedHost = host.trim().lowercase()
        val normalizedPin = normalizeHex(sha256Hex)
        require(normalizedPin.length == SHA256_HEX_LENGTH) {
            "Expected SHA-256 hex fingerprint of length $SHA256_HEX_LENGTH"
        }
        backing[key(normalizedHost, port)] = normalizedPin
    }

    @Synchronized
    fun removePin(
        host: String,
        port: Int,
    ) {
        backing.remove(key(host.trim().lowercase(), port))
    }

    @Synchronized
    fun snapshot(): Map<String, String> = backing.toMap()

    private fun key(
        host: String,
        port: Int,
    ): String = "$host:$port"

    private fun normalizeHex(raw: String): String = raw.replace(":", "").trim().lowercase()

    private fun constantTimeEquals(
        a: String,
        b: String,
    ): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }

    companion object {
        private const val SHA256_HEX_LENGTH = 64
    }
}
