package com.birmessenger.feature.conversation

import com.birmessenger.core.database.ConversationRepository
import com.birmessenger.core.database.OutboxDao
import com.birmessenger.core.database.PendingOutboxEntity
import com.birmessenger.core.model.Attachment
import com.birmessenger.core.model.AttachmentId
import com.birmessenger.core.model.AttachmentKind
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.ConversationKind
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageId
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.model.PersonAddress
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import com.birmessenger.core.service.ConnectionCoordinator
import com.birmessenger.core.service.OutboxPayload
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

internal data class OutgoingDispatchParams(
    val bodyText: String,
    val replyMsg: Message? = null,
    val attach: PendingAttachment? = null,
    val extras: Map<String, String> = emptyMap(),
    val notice: String? = null,
)

/**
 * Handles message persistence, attachment recording, forwarding, scheduling, and
 * transport dispatch for [ConversationViewModel].
 */
internal class ConversationDispatcher(
    private val conversationRepository: ConversationRepository,
    private val connectionCoordinator: ConnectionCoordinator,
    private val outboxDao: OutboxDao,
    private val json: Json,
) {
    suspend fun sendToConversation(
        conv: Conversation,
        params: OutgoingDispatchParams,
        onNotice: (String?) -> Unit,
    ) {
        val displayBody = params.bodyText.ifBlank { params.attach?.fileName.orEmpty() }
        val liveSession = connectionCoordinator.activeSession(conv.accountId)
        val msg =
            conversationRepository.recordOutgoingMessage(
                conversationId = conv.id,
                senderAddress = "me",
                senderDisplayName = "You",
                bodyText = displayBody,
                securityLevel = conv.encryptionLevel,
                status = if (liveSession != null) MessageStatus.SENDING else MessageStatus.SENT,
                replyToMessageId = params.replyMsg?.id,
            ) ?: return
        persistAttachmentIfAny(msg.id, params.attach)
        if (liveSession != null) {
            val res =
                liveSession.sendMessage(
                    SendRequest(
                        localMessageId = msg.id,
                        conversationId = conv.id,
                        nativeTarget = conv.nativeConversationId,
                        bodyText = params.bodyText,
                        replyToNativeId = params.replyMsg?.nativeMessageId,
                        minimumSecurityLevel = conv.encryptionLevel,
                        extras = params.extras,
                        attachmentLocalPath = params.attach?.localPath,
                        attachmentMimeType = params.attach?.mimeType,
                        attachmentFileName = params.attach?.fileName,
                        attachmentDurationMs = params.attach?.durationMs,
                    ),
                )
            handleSendResult(msg.id, res, params.notice, onNotice)
        } else {
            conversationRepository.updateMessageStatus(msg.id, MessageStatus.DELIVERED)
            onNotice(params.notice)
        }
    }

    suspend fun sendToAddress(
        target: ConversationTarget.UnifiedPerson,
        threads: List<Conversation>,
        personTitle: String,
        address: PersonAddress,
        securityLevel: SecurityLevel,
        params: OutgoingDispatchParams,
        onNotice: (String?) -> Unit,
    ) {
        val convId = ensureConversationForAddress(target, threads, personTitle, address, securityLevel)
        val liveSession = connectionCoordinator.activeSession(address.accountId)
        val msg =
            conversationRepository.recordOutgoingMessage(
                conversationId = convId,
                senderAddress = "me",
                senderDisplayName = "You",
                bodyText = params.bodyText.ifBlank { params.attach?.fileName.orEmpty() },
                securityLevel = securityLevel,
                status = if (liveSession != null) MessageStatus.SENDING else MessageStatus.SENT,
                replyToMessageId = params.replyMsg?.id,
            ) ?: return
        persistAttachmentIfAny(msg.id, params.attach)
        if (liveSession != null) {
            val res =
                liveSession.sendMessage(
                    SendRequest(
                        localMessageId = msg.id,
                        conversationId = convId,
                        nativeTarget = address.nativeAddress,
                        bodyText = params.bodyText,
                        replyToNativeId = params.replyMsg?.nativeMessageId,
                        minimumSecurityLevel = securityLevel,
                        extras = params.extras,
                        attachmentLocalPath = params.attach?.localPath,
                        attachmentMimeType = params.attach?.mimeType,
                        attachmentFileName = params.attach?.fileName,
                        attachmentDurationMs = params.attach?.durationMs,
                    ),
                )
            handleSendResult(msg.id, res, params.notice, onNotice)
        } else {
            conversationRepository.updateMessageStatus(msg.id, MessageStatus.DELIVERED)
            onNotice(params.notice)
        }
    }

    suspend fun scheduleOutgoing(
        conv: Conversation,
        bodyText: String,
        delayMinutes: Long,
        extras: Map<String, String>,
    ) {
        val msg =
            conversationRepository.recordOutgoingMessage(
                conversationId = conv.id,
                senderAddress = "me",
                senderDisplayName = "You",
                bodyText = bodyText,
                securityLevel = conv.encryptionLevel,
                status = MessageStatus.SENDING,
            ) ?: return
        val payload =
            OutboxPayload(
                nativeTarget = conv.nativeConversationId,
                bodyText = bodyText,
                minimumSecurityLevel = conv.encryptionLevel.name,
                extras = extras,
            )
        outboxDao.enqueue(
            PendingOutboxEntity(
                id = UUID.randomUUID().toString(),
                accountId = conv.accountId.value,
                conversationId = conv.id.value,
                localMessageId = msg.id.value,
                payloadJson = json.encodeToString(payload),
                attemptCount = 0,
                nextAttemptAtMs = System.currentTimeMillis() + delayMinutes * MS_PER_MINUTE,
                lastError = null,
            ),
        )
    }

    private suspend fun ensureConversationForAddress(
        target: ConversationTarget.UnifiedPerson,
        threads: List<Conversation>,
        personTitle: String,
        address: PersonAddress,
        securityLevel: SecurityLevel,
    ): ConversationId {
        val existing =
            threads.firstOrNull {
                it.accountId == address.accountId && it.nativeConversationId == address.nativeAddress
            }
        if (existing != null) return existing.id
        val created =
            Conversation(
                id = ConversationId("conv-${address.id.value}"),
                identityId = target.identityId,
                accountId = address.accountId,
                protocol = address.protocol,
                nativeConversationId = address.nativeAddress,
                kind = ConversationKind.DIRECT,
                linkedPersonId = target.personId,
                title = personTitle,
                encryptionLevel = securityLevel,
            )
        conversationRepository.upsertConversation(created)
        return created.id
    }

    private suspend fun persistAttachmentIfAny(
        messageId: MessageId,
        attach: PendingAttachment?,
    ) {
        if (attach == null) return
        val kind =
            when {
                attach.mimeType.startsWith("image/") -> AttachmentKind.IMAGE
                attach.mimeType.startsWith("video/") -> AttachmentKind.VIDEO
                attach.mimeType.startsWith("audio/") && attach.durationMs != null -> AttachmentKind.VOICE
                attach.mimeType.startsWith("audio/") -> AttachmentKind.AUDIO
                else -> AttachmentKind.FILE
            }
        val size = runCatching { File(attach.localPath).length() }.getOrDefault(0L)
        conversationRepository.saveAttachment(
            Attachment(
                id = AttachmentId(UUID.randomUUID().toString()),
                messageId = messageId,
                kind = kind,
                localUri = attach.localPath,
                mimeType = attach.mimeType,
                fileName = attach.fileName,
                sizeBytes = size,
                durationMs = attach.durationMs,
            ),
        )
    }

    private suspend fun handleSendResult(
        messageId: MessageId,
        result: SendResult,
        notice: String?,
        onNotice: (String?) -> Unit,
    ) {
        when (result) {
            is SendResult.Sent -> {
                conversationRepository.updateMessageStatus(messageId, MessageStatus.SENT)
                onNotice(notice)
            }
            is SendResult.Failed -> {
                conversationRepository.updateMessageStatus(messageId, MessageStatus.FAILED, result.code)
                onNotice(
                    if (result.encryptionUnavailable) {
                        "Blocked downgrade: ${result.message}"
                    } else {
                        "Send failed: ${result.message}"
                    },
                )
            }
        }
    }

    companion object {
        private const val MS_PER_MINUTE = 60_000L
    }
}
