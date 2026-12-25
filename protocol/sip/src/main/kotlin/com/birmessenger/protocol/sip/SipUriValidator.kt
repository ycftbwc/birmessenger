package com.birmessenger.protocol.sip

import com.birmessenger.core.model.SecurityLevel

/**
 * Pure Kotlin validation & security-tier mapping for SIP/SIPS URIs and ZRTP/SRTP modes.
 */
object SipUriValidator {
    private val SIP_URI_REGEX = Regex("^sips?:[^@\\s]+@[A-Za-z0-9.\\-]+(:[0-9]{1,5})?$", RegexOption.IGNORE_CASE)

    fun isValidUri(uri: String): Boolean = SIP_URI_REGEX.matches(uri.trim())

    fun normalizeToSips(
        username: String,
        domain: String,
    ): String = "sips:${username.trim()}@${domain.trim().lowercase()}"

    fun extractDomain(uri: String): String? {
        val afterAt = uri.trim().substringAfter('@', "")
        if (afterAt.isEmpty()) return null
        return afterAt.substringBefore(':').substringBefore(';').lowercase()
    }

    fun securityLevelForMedia(
        mediaEncryption: String,
        sasVerified: Boolean,
    ): SecurityLevel =
        when (mediaEncryption.uppercase()) {
            "ZRTP" -> if (sasVerified) SecurityLevel.E2EE_VERIFIED else SecurityLevel.E2EE_UNVERIFIED
            "SRTP", "DTLS" -> SecurityLevel.TRANSPORT_TLS
            else -> SecurityLevel.PLAINTEXT
        }
}
