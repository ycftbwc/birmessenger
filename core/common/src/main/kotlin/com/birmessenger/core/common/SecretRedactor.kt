package com.birmessenger.core.common

/**
 * Redacts credentials, bearer tokens, passwords, and private key blocks before logging.
 */
object SecretRedactor {
    private val BEARER_REGEX = Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]+")
    private val KEY_VALUE_REGEX =
        Regex("(?i)(password|passwd|secret|token|apikey|api_key|passphrase|authorization)(\\s*[:=]\\s*)([^\\s,;]+)")
    private val PRIVATE_KEY_BLOCK_REGEX =
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----")

    fun redact(input: String): String {
        var result = PRIVATE_KEY_BLOCK_REGEX.replace(input, "[REDACTED_PRIVATE_KEY]")
        result = BEARER_REGEX.replace(result, "$1[REDACTED]")
        result = KEY_VALUE_REGEX.replace(result, "$1$2[REDACTED]")
        return result
    }
}
