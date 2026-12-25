package com.birmessenger.protocol.matrix

/**
 * Pure Kotlin validation and normalization helpers for Matrix identifiers and homeserver URLs.
 */
object MatrixAddressValidator {
    private val USER_ID_REGEX = Regex("^@[a-zA-Z0-9._=\\-/+]+:[a-zA-Z0-9.\\-]+(:[0-9]{1,5})?$")
    private val ROOM_ID_REGEX = Regex("^![a-zA-Z0-9._=\\-/+]+(:[a-zA-Z0-9.\\-]+(:[0-9]{1,5})?)?$")
    private val ROOM_ALIAS_REGEX = Regex("^#[a-zA-Z0-9._=\\-/+]+:[a-zA-Z0-9.\\-]+(:[0-9]{1,5})?$")

    fun isValidUserId(value: String): Boolean = USER_ID_REGEX.matches(value.trim())

    fun isValidRoomId(value: String): Boolean = ROOM_ID_REGEX.matches(value.trim())

    fun isValidRoomAlias(value: String): Boolean = ROOM_ALIAS_REGEX.matches(value.trim())

    fun isValidTarget(value: String): Boolean = isValidUserId(value) || isValidRoomId(value) || isValidRoomAlias(value)

    fun extractServerName(mxidOrAlias: String): String? {
        val trimmed = mxidOrAlias.trim()
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx <= 1 || colonIdx == trimmed.lastIndex) return null
        return trimmed.substring(colonIdx + 1)
    }

    fun normalizeHomeserverUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val withScheme =
            if (trimmed.startsWith("https://", ignoreCase = true)) {
                trimmed
            } else if (trimmed.startsWith("http://", ignoreCase = true)) {
                return null
            } else {
                "https://$trimmed"
            }
        val hostPart = withScheme.removePrefix("https://").substringBefore('/')
        if (hostPart.isBlank() || hostPart.contains(' ')) return null
        return withScheme
    }
}
