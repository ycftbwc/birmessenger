package com.birmessenger.core.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.birmessenger.core.model.CallRecord
import com.birmessenger.core.model.Message

/**
 * Posts incoming message notifications with inline reply (`RemoteInput`) and `Mark read`,
 * plus incoming call notifications — zero FCM/GMS.
 */
class MessageNotificationManager(
    private val context: Context,
) {
    fun notifyIncoming(
        message: Message,
        conversationTitle: String,
    ) {
        if (!canPostNotifications()) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureMessageChannel(nm)

        val notifId = message.conversationId.value.hashCode()
        val replyAction = buildReplyAction(message, notifId)
        val markReadAction = buildMarkReadAction(message, notifId)

        val sender =
            Person
                .Builder()
                .setName(message.senderDisplayName.ifBlank { message.senderAddress })
                .build()
        val style =
            NotificationCompat
                .MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle(conversationTitle)
                .addMessage(message.bodyText, message.timestampMs, sender)

        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setStyle(style)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .addAction(replyAction)
                .addAction(markReadAction)
                .build()
        nm.notify(notifId, notification)
    }

    fun notifyIncomingCall(call: CallRecord) {
        if (!canPostNotifications()) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureCallChannel(nm)
        val kind = if (call.isVideo) "video call" else "voice call"
        val notification =
            NotificationCompat
                .Builder(context, CALL_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_phone_call)
                .setContentTitle("Incoming ${call.protocol.name} $kind")
                .setContentText("Encrypted tier: ${call.securityLevel.name}")
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setAutoCancel(true)
                .build()
        nm.notify(call.id.value.hashCode(), notification)
    }

    private fun buildReplyAction(
        message: Message,
        notifId: Int,
    ): NotificationCompat.Action {
        val replyIntent =
            Intent(context, InlineReplyReceiver::class.java)
                .setAction(InlineReplyReceiver.ACTION_REPLY)
                .putExtra(InlineReplyReceiver.EXTRA_CONVERSATION_ID, message.conversationId.value)
                .putExtra(InlineReplyReceiver.EXTRA_NOTIFICATION_ID, notifId)
        val mutableFlags =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
        val replyPendingIntent = PendingIntent.getBroadcast(context, notifId, replyIntent, mutableFlags)
        val remoteInput =
            RemoteInput
                .Builder(InlineReplyReceiver.KEY_TEXT_REPLY)
                .setLabel("Reply")
                .build()
        return NotificationCompat.Action
            .Builder(android.R.drawable.ic_menu_send, "Reply", replyPendingIntent)
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()
    }

    private fun buildMarkReadAction(
        message: Message,
        notifId: Int,
    ): NotificationCompat.Action {
        val readIntent =
            Intent(context, InlineReplyReceiver::class.java)
                .setAction(InlineReplyReceiver.ACTION_MARK_READ)
                .putExtra(InlineReplyReceiver.EXTRA_CONVERSATION_ID, message.conversationId.value)
                .putExtra(InlineReplyReceiver.EXTRA_NATIVE_MESSAGE_ID, message.nativeMessageId)
                .putExtra(InlineReplyReceiver.EXTRA_NOTIFICATION_ID, notifId)
        val immutableFlags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val readPendingIntent =
            PendingIntent.getBroadcast(context, notifId + MARK_READ_OFFSET, readIntent, immutableFlags)
        return NotificationCompat.Action
            .Builder(android.R.drawable.ic_menu_view, "Mark read", readPendingIntent)
            .build()
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun ensureMessageChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(CHANNEL_ID, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Incoming messages across all connected protocols"
            }
        nm.createNotificationChannel(channel)
    }

    private fun ensureCallChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CALL_CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(CALL_CHANNEL_ID, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Incoming in-app SIP, MatrixRTC, and XMPP Jingle calls"
            }
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "birmessenger_messages"
        const val CALL_CHANNEL_ID = "birmessenger_incoming_calls"
        private const val MARK_READ_OFFSET = 1
    }
}
