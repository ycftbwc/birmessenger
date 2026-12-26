package com.birmessenger.core.database

import androidx.room.withTransaction
import com.birmessenger.core.common.AppClock
import com.birmessenger.core.common.IdGenerator
import com.birmessenger.core.domain.FtsQuerySanitizer
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.Attachment
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageDirection
import com.birmessenger.core.model.MessageId
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.model.PersonId
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.Reaction
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.model.UnifiedTimelineItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ConversationRepository(
    private val database: BirMessengerDatabase,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val reactionDao: ReactionDao,
    private val attachmentDao: AttachmentDao,
    private val clock: AppClock,
    private val idGenerator: IdGenerator,
) {
    fun observeByIdentity(identityId: IdentityId): Flow<List<Conversation>> =
        conversationDao.observeByIdentity(identityId.value).map { rows -> rows.map { it.toDomain() } }

    fun observeForPerson(
        identityId: IdentityId,
        personId: PersonId,
    ): Flow<List<Conversation>> =
        conversationDao.observeForPerson(identityId.value, personId.value).map { rows -> rows.map { it.toDomain() } }

    fun observeUnifiedTimeline(
        identityId: IdentityId,
        personId: PersonId,
    ): Flow<List<UnifiedTimelineItem>> =
        conversationDao
            .observeUnifiedTimelineForPerson(identityId.value, personId.value)
            .map { rows -> rows.map { it.toDomain() } }

    fun observeMessages(conversationId: ConversationId): Flow<List<Message>> =
        messageDao.observeByConversation(conversationId.value).map { rows -> rows.map { it.toDomain() } }

    suspend fun getConversation(conversationId: ConversationId): Conversation? =
        conversationDao.getById(conversationId.value)?.toDomain()

    suspend fun upsertConversation(conversation: Conversation) {
        conversationDao.upsert(conversation.toEntity())
    }

    suspend fun setPinned(
        conversationId: ConversationId,
        pinned: Boolean,
    ) {
        conversationDao.setPinned(conversationId.value, pinned)
    }

    suspend fun markConversationRead(conversationId: ConversationId) {
        conversationDao.clearUnread(conversationId.value)
    }

    suspend fun markConversationUnread(conversationId: ConversationId) {
        conversationDao.markUnread(conversationId.value)
    }

    suspend fun deleteConversation(conversationId: ConversationId) {
        conversationDao.deleteById(conversationId.value)
    }

    suspend fun loadMessagesByIds(ids: Set<String>): List<Message> {
        if (ids.isEmpty()) return emptyList()
        return messageDao.listByIds(ids.toList()).map { it.toDomain() }
    }

    suspend fun setMutedUntil(
        conversationId: ConversationId,
        mutedUntilMs: Long?,
    ) {
        conversationDao.setMutedUntil(conversationId.value, mutedUntilMs)
    }

    suspend fun markMessageEdited(
        messageId: MessageId,
        newBodyText: String,
    ) {
        messageDao.updateBodyEdited(messageId.value, newBodyText)
    }

    suspend fun markMessageRetracted(messageId: MessageId) {
        messageDao.markRetracted(messageId.value)
    }

    fun observeReactionsForConversation(conversationId: ConversationId): Flow<List<Reaction>> =
        reactionDao.observeByConversation(conversationId.value).map { rows -> rows.map { it.toDomain() } }

    suspend fun upsertReaction(reaction: Reaction) {
        reactionDao.upsert(reaction.toEntity())
    }

    suspend fun removeReaction(reaction: Reaction) {
        reactionDao.delete(reaction.messageId.value, reaction.senderAddress, reaction.emoji)
    }

    fun observeAttachmentsForConversation(conversationId: ConversationId): Flow<List<Attachment>> =
        attachmentDao.observeByConversation(conversationId.value).map { rows -> rows.map { it.toDomain() } }

    suspend fun saveAttachment(attachment: Attachment) {
        attachmentDao.upsert(attachment.toEntity())
    }

    suspend fun recordOutgoingMessage(
        conversationId: ConversationId,
        senderAddress: String,
        senderDisplayName: String,
        bodyText: String,
        securityLevel: SecurityLevel,
        status: MessageStatus = MessageStatus.SENDING,
        protocolExtrasJson: String = "{}",
        replyToMessageId: MessageId? = null,
    ): Message? =
        database.withTransaction {
            val conv = conversationDao.getById(conversationId.value) ?: return@withTransaction null
            val now = clock.nowMs()
            val message =
                Message(
                    id = MessageId(idGenerator.nextId()),
                    conversationId = conversationId,
                    accountId = AccountId(conv.accountId),
                    protocol = ProtocolType.valueOf(conv.protocol),
                    nativeMessageId = "local-${idGenerator.nextId()}",
                    direction = MessageDirection.OUTGOING,
                    senderAddress = senderAddress,
                    senderDisplayName = senderDisplayName,
                    bodyText = bodyText,
                    replyToMessageId = replyToMessageId,
                    timestampMs = now,
                    status = status,
                    encryptionLevel = securityLevel,
                    protocolExtrasJson = protocolExtrasJson,
                )
            messageDao.upsert(message.toEntity())
            conversationDao.upsert(
                conv.copy(
                    lastMessageAtMs = now,
                    lastMessagePreview = bodyText,
                    encryptionLevel = securityLevel.name,
                ),
            )
            message
        }

    suspend fun updateMessageStatus(
        messageId: MessageId,
        status: MessageStatus,
        errorCode: String? = null,
    ) {
        messageDao.updateStatus(messageId.value, status.name, errorCode)
    }

    suspend fun recordIncomingMessage(message: Message) {
        database.withTransaction {
            messageDao.upsert(message.toEntity())
            val conv = conversationDao.getById(message.conversationId.value) ?: return@withTransaction
            conversationDao.upsert(
                conv.copy(
                    lastMessageAtMs = maxOf(conv.lastMessageAtMs, message.timestampMs),
                    lastMessagePreview = message.bodyText,
                    unreadCount = conv.unreadCount + 1,
                    encryptionLevel = message.encryptionLevel.name,
                ),
            )
        }
    }

    suspend fun searchMessages(
        identityId: IdentityId,
        rawQuery: String,
    ): List<Message> {
        val fts = FtsQuerySanitizer.sanitize(rawQuery)
        if (fts.isEmpty()) return emptyList()
        return messageDao.searchMessages(identityId.value, fts).map { it.toDomain() }
    }
}
