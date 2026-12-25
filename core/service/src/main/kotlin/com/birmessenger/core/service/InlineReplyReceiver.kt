package com.birmessenger.core.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.birmessenger.core.database.ConversationRepository
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.protocol.ProtocolAction
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Handles inline notification replies and Mark Read actions directly through the active protocol session
 * while preserving the never-silent-downgrade minimum security tier.
 */
class InlineReplyReceiver :
    BroadcastReceiver(),
    KoinComponent {
    private val coordinator: ConnectionCoordinator by inject()
    private val conversationRepository: ConversationRepository by inject()

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val convIdRaw = intent.getStringExtra(EXTRA_CONVERSATION_ID) ?: return
        val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, convIdRaw.hashCode())
        when (intent.action) {
            ACTION_REPLY -> handleReply(context, intent, convIdRaw, notifId)
            ACTION_MARK_READ -> handleMarkRead(context, intent, convIdRaw, notifId)
        }
    }

    private fun handleReply(
        context: Context,
        intent: Intent,
        convIdRaw: String,
        notifId: Int,
    ) {
        val replyText =
            RemoteInput
                .getResultsFromIntent(intent)
                ?.getCharSequence(KEY_TEXT_REPLY)
                ?.toString()
                ?.trim()
                .orEmpty()
        if (replyText.isEmpty()) return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                dispatchReply(convIdRaw, replyText)
                context.getSystemService(NotificationManager::class.java)?.cancel(notifId)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun handleMarkRead(
        context: Context,
        intent: Intent,
        convIdRaw: String,
        notifId: Int,
    ) {
        val nativeMsgId = intent.getStringExtra(EXTRA_NATIVE_MESSAGE_ID).orEmpty()
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val convId = ConversationId(convIdRaw)
                conversationRepository.markConversationRead(convId)
                val conv = conversationRepository.getConversation(convId)
                if (conv != null && nativeMsgId.isNotEmpty()) {
                    coordinator
                        .activeSession(conv.accountId)
                        ?.performAction(ProtocolAction.MarkRead(conv.nativeConversationId, nativeMsgId))
                }
                context.getSystemService(NotificationManager::class.java)?.cancel(notifId)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun dispatchReply(
        convIdRaw: String,
        replyText: String,
    ) {
        val conv = conversationRepository.getConversation(ConversationId(convIdRaw)) ?: return
        val session = coordinator.activeSession(conv.accountId)
        val msg =
            conversationRepository.recordOutgoingMessage(
                conversationId = conv.id,
                senderAddress = "me",
                senderDisplayName = "You",
                bodyText = replyText,
                securityLevel = conv.encryptionLevel,
                status = if (session != null) MessageStatus.SENDING else MessageStatus.FAILED,
            ) ?: return
        if (session == null) return
        val res =
            session.sendMessage(
                SendRequest(
                    localMessageId = msg.id,
                    conversationId = conv.id,
                    nativeTarget = conv.nativeConversationId,
                    bodyText = replyText,
                    minimumSecurityLevel = conv.encryptionLevel,
                ),
            )
        val nextStatus = if (res is SendResult.Sent) MessageStatus.SENT else MessageStatus.FAILED
        val code = (res as? SendResult.Failed)?.code
        conversationRepository.updateMessageStatus(msg.id, nextStatus, code)
    }

    companion object {
        const val ACTION_REPLY = "com.birmessenger.app.action.INLINE_REPLY"
        const val ACTION_MARK_READ = "com.birmessenger.app.action.MARK_READ"
        const val KEY_TEXT_REPLY = "key_text_reply"
        const val EXTRA_CONVERSATION_ID = "extra_conversation_id"
        const val EXTRA_NATIVE_MESSAGE_ID = "extra_native_message_id"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    }
}
