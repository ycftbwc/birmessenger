package com.birmessenger.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "identities")
data class IdentityEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val avatarUri: String?,
    val colorSeed: Int,
    val isDefault: Boolean,
    val settingsJson: String,
    val createdAtMs: Long,
)

@Entity(
    tableName = "accounts",
    foreignKeys = [
        ForeignKey(
            entity = IdentityEntity::class,
            parentColumns = ["id"],
            childColumns = ["identityId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("identityId")],
)
data class AccountEntity(
    @PrimaryKey val id: String,
    val identityId: String,
    val protocol: String,
    val label: String,
    val address: String,
    val serverHost: String?,
    val enabled: Boolean,
    val state: String,
    val secretRef: String?,
    val configJson: String,
    val createdAtMs: Long,
)

@Entity(
    tableName = "groups",
    foreignKeys = [
        ForeignKey(
            entity = IdentityEntity::class,
            parentColumns = ["id"],
            childColumns = ["identityId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("identityId")],
)
data class GroupEntity(
    @PrimaryKey val id: String,
    val identityId: String,
    val name: String,
    val colorHex: String,
    val iconName: String,
    val defaultPriorityJson: String,
    val sortOrder: Int,
)

@Entity(
    tableName = "people",
    foreignKeys = [
        ForeignKey(
            entity = IdentityEntity::class,
            parentColumns = ["id"],
            childColumns = ["identityId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("identityId")],
)
data class PersonEntity(
    @PrimaryKey val id: String,
    val identityId: String,
    val displayName: String,
    val avatarUri: String?,
    val notes: String,
    val pinned: Boolean,
    val fallbackMode: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "person_groups",
    primaryKeys = ["personId", "groupId"],
    foreignKeys = [
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["personId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = GroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("groupId")],
)
data class PersonGroupCrossRefEntity(
    val personId: String,
    val groupId: String,
)

@Entity(
    tableName = "person_addresses",
    foreignKeys = [
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["personId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("personId"), Index("accountId")],
)
data class PersonAddressEntity(
    @PrimaryKey val id: String,
    val personId: String,
    val accountId: String,
    val protocol: String,
    val nativeAddress: String,
    val displayLabel: String?,
    val priorityOrder: Int?,
    val verifiedState: String,
    val lastSeenAtMs: Long?,
)

@Entity(
    tableName = "conversations",
    foreignKeys = [
        ForeignKey(
            entity = IdentityEntity::class,
            parentColumns = ["id"],
            childColumns = ["identityId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
        // Deleting a Person never destroys protocol-native conversation history.
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["linkedPersonId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["accountId", "nativeConversationId"], unique = true),
        Index(value = ["identityId", "lastMessageAtMs"]),
        Index("linkedPersonId"),
    ],
)
data class ConversationEntity(
    @PrimaryKey val id: String,
    val identityId: String,
    val accountId: String,
    val protocol: String,
    val nativeConversationId: String,
    val kind: String,
    val linkedPersonId: String?,
    val title: String,
    val avatarUri: String?,
    val pinned: Boolean,
    val mutedUntilMs: Long?,
    val unreadCount: Int,
    val lastMessageAtMs: Long,
    val lastMessagePreview: String,
    val encryptionLevel: String,
    val protocolMetadataJson: String,
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["conversationId", "timestampMs"]),
        Index(value = ["accountId", "nativeMessageId"]),
    ],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val accountId: String,
    val protocol: String,
    val nativeMessageId: String,
    val direction: String,
    val senderAddress: String,
    val senderDisplayName: String,
    val bodyText: String,
    val bodyHtml: String?,
    val replyToMessageId: String?,
    val threadRootId: String?,
    val timestampMs: Long,
    val serverTimestampMs: Long?,
    val status: String,
    val encryptionLevel: String,
    val isEdited: Boolean,
    val isRetracted: Boolean,
    val errorCode: String?,
    val protocolExtrasJson: String,
)

@Fts4(contentEntity = MessageEntity::class)
@Entity(tableName = "messages_fts")
data class MessageFtsEntity(
    val bodyText: String,
    val senderDisplayName: String,
)

@Entity(
    tableName = "attachments",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("messageId")],
)
data class AttachmentEntity(
    @PrimaryKey val id: String,
    val messageId: String,
    val kind: String,
    val localUri: String?,
    val remoteRefJson: String?,
    val mimeType: String,
    val fileName: String,
    val sizeBytes: Long,
    val durationMs: Long?,
    val thumbnailUri: String?,
    val encryptedMetaJson: String?,
)

@Entity(
    tableName = "reactions",
    primaryKeys = ["messageId", "senderAddress", "emoji"],
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ReactionEntity(
    val messageId: String,
    val senderAddress: String,
    val emoji: String,
    val timestampMs: Long,
)

@Entity(
    tableName = "call_records",
    foreignKeys = [
        ForeignKey(
            entity = IdentityEntity::class,
            parentColumns = ["id"],
            childColumns = ["identityId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["identityId", "startedAtMs"])],
)
data class CallRecordEntity(
    @PrimaryKey val id: String,
    val identityId: String,
    val accountId: String,
    val protocol: String,
    val conversationId: String?,
    val linkedPersonId: String?,
    val direction: String,
    val isVideo: Boolean,
    val state: String,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val securityLevel: String,
    val sasFingerprint: String?,
)

@Entity(
    tableName = "sync_cursors",
    primaryKeys = ["accountId", "scopeKey"],
)
data class SyncCursorEntity(
    val accountId: String,
    val scopeKey: String,
    val cursorValue: String,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "pending_outbox",
    indices = [Index("accountId"), Index("nextAttemptAtMs")],
)
data class PendingOutboxEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val conversationId: String,
    val localMessageId: String,
    val payloadJson: String,
    val attemptCount: Int,
    val nextAttemptAtMs: Long,
    val lastError: String?,
)
