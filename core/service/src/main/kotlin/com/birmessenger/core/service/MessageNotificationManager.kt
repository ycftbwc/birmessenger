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
import com.birmessenger.core.model.Message

/**
 * Posts incoming message notifications with direct inline reply (`RemoteInput`) and zero FCM/GMS.
 */
class MessageNotificationManager(
    private val context: Context,
) {
    fun notifyIncoming(
        message: Message,
        conversationTitle: String,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted =
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(nm)

        val replyIntent =
            Intent(context, InlineReplyReceiver::class.java)
                .setAction(InlineReplyReceiver.ACTION_REPLY)
                .putExtra(InlineReplyReceiver.EXTRA_CONVERSATION_ID, message.conversationId.value)
                .putExtra(InlineReplyReceiver.EXTRA_NOTIFICATION_ID, message.conversationId.value.hashCode())
        val flags =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
        val replyPendingIntent =
            PendingIntent.getBroadcast(
                context,
                message.conversationId.value.hashCode(),
                replyIntent,
                flags,
            )
        val remoteInput =
            RemoteInput
                .Builder(InlineReplyReceiver.KEY_TEXT_REPLY)
                .setLabel("Reply")
                .build()
        val replyAction =
            NotificationCompat.Action
                .Builder(android.R.drawable.ic_menu_send, "Reply", replyPendingIntent)
                .addRemoteInput(remoteInput)
                .setAllowGeneratedReplies(false)
                .build()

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
                .build()
        nm.notify(message.conversationId.value.hashCode(), notification)
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                "Messages",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Incoming messages across all connected protocols"
            }
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "birmessenger_messages"
    }
}
