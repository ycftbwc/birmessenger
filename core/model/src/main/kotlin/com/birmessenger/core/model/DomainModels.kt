package com.birmessenger.core.model

import kotlinx.serialization.Serializable

@Serializable
data class Identity(
    val id: IdentityId,
    val displayName: String,
    val avatarUri: String? = null,
    val colorSeed: Int = 0,
    val isDefault: Boolean = false,
    val settingsJson: String = "{}",
    val createdAtMs: Long,
)

@Serializable
data class Account(
    val id: AccountId,
    val identityId: IdentityId,
    val protocol: ProtocolType,
    val label: String,
    val address: String,
    val serverHost: String? = null,
    val enabled: Boolean = true,
    val state: ConnectionState = ConnectionState.OFFLINE,
    val secretRef: String? = null,
    val configJson: String = "{}",
    val createdAtMs: Long,
)

@Serializable
data class Group(
    val id: GroupId,
    val identityId: IdentityId,
    val name: String,
    val colorHex: String = "#4F6D7A",
    val iconName: String = "group",
    val defaultPriority: List<ProtocolType> = emptyList(),
    val sortOrder: Int = 0,
)

@Serializable
data class Person(
    val id: PersonId,
    val identityId: IdentityId,
    val displayName: String,
    val avatarUri: String? = null,
    val notes: String = "",
    val pinned: Boolean = false,
    val fallbackMode: FallbackMode = FallbackMode.SUGGEST,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Serializable
data class PersonAddress(
    val id: AddressId,
    val personId: PersonId,
    val accountId: AccountId,
    val protocol: ProtocolType,
    val nativeAddress: String,
    val displayLabel: String? = null,
    val priorityOrder: Int? = null,
    val verifiedState: VerificationState = VerificationState.UNKNOWN,
    val lastSeenAtMs: Long? = null,
)

@Serializable
data class Conversation(
    val id: ConversationId,
    val identityId: IdentityId,
    val accountId: AccountId,
    val protocol: ProtocolType,
    val nativeConversationId: String,
    val kind: ConversationKind,
    val linkedPersonId: PersonId? = null,
    val title: String,
    val avatarUri: String? = null,
    val pinned: Boolean = false,
    val mutedUntilMs: Long? = null,
    val unreadCount: Int = 0,
    val lastMessageAtMs: Long = 0L,
    val lastMessagePreview: String = "",
    val encryptionLevel: SecurityLevel = SecurityLevel.PLAINTEXT,
    val protocolMetadataJson: String = "{}",
)

@Serializable
data class Message(
    val id: MessageId,
    val conversationId: ConversationId,
    val accountId: AccountId,
    val protocol: ProtocolType,
    val nativeMessageId: String,
    val direction: MessageDirection,
    val senderAddress: String,
    val senderDisplayName: String,
    val bodyText: String,
    val bodyHtml: String? = null,
    val replyToMessageId: MessageId? = null,
    val threadRootId: String? = null,
    val timestampMs: Long,
    val serverTimestampMs: Long? = null,
    val status: MessageStatus,
    val encryptionLevel: SecurityLevel,
    val isEdited: Boolean = false,
    val isRetracted: Boolean = false,
    val errorCode: String? = null,
    val protocolExtrasJson: String = "{}",
)

@Serializable
data class Attachment(
    val id: AttachmentId,
    val messageId: MessageId,
    val kind: AttachmentKind,
    val localUri: String? = null,
    val remoteRefJson: String? = null,
    val mimeType: String,
    val fileName: String,
    val sizeBytes: Long = 0L,
    val durationMs: Long? = null,
    val thumbnailUri: String? = null,
    val encryptedMetaJson: String? = null,
)

@Serializable
data class Reaction(
    val messageId: MessageId,
    val senderAddress: String,
    val emoji: String,
    val timestampMs: Long,
)

@Serializable
data class CallRecord(
    val id: CallId,
    val identityId: IdentityId,
    val accountId: AccountId,
    val protocol: ProtocolType,
    val conversationId: ConversationId? = null,
    val linkedPersonId: PersonId? = null,
    val direction: MessageDirection,
    val isVideo: Boolean,
    val state: String,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val securityLevel: SecurityLevel,
    val sasFingerprint: String? = null,
)

@Serializable
data class UnifiedTimelineItem(
    val message: Message,
    val conversationTitle: String,
    val linkedPersonId: PersonId?,
)
