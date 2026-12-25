package com.birmessenger.core.domain

/**
 * Sanitizes arbitrary user search text into safe SQLite FTS4 prefix queries.
 */
object FtsQuerySanitizer {
    private val TOKEN_REGEX = Regex("[\\p{L}\\p{N}_]+")

    fun sanitize(rawInput: String): String {
        val tokens =
            TOKEN_REGEX
                .findAll(rawInput)
                .map { it.value.trim() }
                .filter { it.isNotEmpty() }
                .take(MAX_TOKENS)
                .toList()
        return tokens.joinToString(" ") { "$it*" }
    }

    private const val MAX_TOKENS = 8
}
