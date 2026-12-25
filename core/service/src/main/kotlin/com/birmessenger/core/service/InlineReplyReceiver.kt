package com.birmessenger.core.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.birmessenger.core.database.ConversationRepository
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Handles inline notification replies directly through the active protocol session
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
        if (intent.action != ACTION_REPLY) return
        val replyText =
            RemoteInput
                .getResultsFromIntent(intent)
                ?.getCharSequence(KEY_TEXT_REPLY)
                ?.toString()
                ?.trim()
                .orEmpty()
        val convIdRaw = intent.getStringExtra(EXTRA_CONVERSATION_ID) ?: return
        val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, convIdRaw.hashCode())
        if (replyText.isEmpty()) return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val conv = conversationRepository.getConversation(ConversationId(convIdRaw))
                if (conv != null) {
                    val session = coordinator.activeSession(conv.accountId)
                    val msg =
                        conversationRepository.recordOutgoingMessage(
                            conversationId = conv.id,
                            senderAddress = "me",
                            senderDisplayName = "You",
                            bodyText = replyText,
                            securityLevel = conv.encryptionLevel,
                            status = if (session != null) MessageStatus.SENDING else MessageStatus.FAILED,
                        )
                    if (msg != null && session != null) {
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
                }
                context.getSystemService(NotificationManager::class.java)?.cancel(notifId)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_REPLY = "com.birmessenger.app.action.INLINE_REPLY"
        const val KEY_TEXT_REPLY = "key_text_reply"
        const val EXTRA_CONVERSATION_ID = "extra_conversation_id"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    }
}
