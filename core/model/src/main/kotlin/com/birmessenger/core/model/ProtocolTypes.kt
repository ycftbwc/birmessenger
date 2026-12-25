package com.birmessenger.core.model

import kotlinx.serialization.Serializable

/**
 * Supported communication protocols inside BirMessenger.
 * RCS is intentionally omitted (marked Won't for now; see docs/research/rcs.md).
 */
@Serializable
enum class ProtocolType(
    val displayName: String,
    val badgeCode: String,
) {
    MATRIX(displayName = "Matrix", badgeCode = "MX"),
    XMPP(displayName = "XMPP", badgeCode = "XM"),
    IRC(displayName = "IRC", badgeCode = "IRC"),
    DELTA_CHAT(displayName = "Delta Chat", badgeCode = "DC"),
    EMAIL(displayName = "Email", badgeCode = "EM"),
    SIP(displayName = "SIP", badgeCode = "SIP"),
    SMS(displayName = "SMS", badgeCode = "SMS"),
    MUMBLE(displayName = "Mumble", badgeCode = "MB"),
}

/**
 * Ordered security tiers used to enforce the never-silent-downgrade invariant.
 */
@Serializable
enum class SecurityLevel(
    val rank: Int,
    val label: String,
) {
    PLAINTEXT(rank = 1, label = "Unencrypted"),
    TRANSPORT_TLS(rank = 2, label = "Transport TLS"),
    E2EE_UNVERIFIED(rank = 3, label = "E2EE (Unverified)"),
    E2EE_VERIFIED(rank = 4, label = "E2EE (Verified)"),
    ;

    fun isDowngradeTo(target: SecurityLevel): Boolean = target.rank < rank

    fun isEndToEndEncrypted(): Boolean = rank >= E2EE_UNVERIFIED.rank
}

@Serializable
enum class ConnectionState {
    OFFLINE,
    CONNECTING,
    ONLINE,
    AUTH_ERROR,
    ERROR,
}

@Serializable
enum class ConversationKind {
    DIRECT,
    GROUP,
    CHANNEL,
    SPACE,
    EMAIL_THREAD,
    MUMBLE_CHANNEL,
}

@Serializable
enum class MessageDirection {
    INCOMING,
    OUTGOING,
}

@Serializable
enum class MessageStatus {
    SENDING,
    SENT,
    DELIVERED,
    READ,
    FAILED,
}

@Serializable
enum class AttachmentKind {
    IMAGE,
    VIDEO,
    AUDIO,
    VOICE,
    FILE,
    WEBXDC,
}

@Serializable
enum class VerificationState {
    UNKNOWN,
    UNVERIFIED,
    VERIFIED,
    CHANGED,
}

@Serializable
enum class FallbackMode {
    DISABLED,
    SUGGEST,
    AUTO_SAFE_ONLY,
}

/**
 * Selectable encrypted SMS wire format per contact.
 * Supports both SMSecure/Silence v3 (text SMS) and DekuSMS (binary data SMS).
 */
@Serializable
enum class SmsEncryptionFormat {
    AUTO_DETECT,
    SMSECURE_V3,
    DEKUSMS,
    PLAINTEXT_ONLY,
}
