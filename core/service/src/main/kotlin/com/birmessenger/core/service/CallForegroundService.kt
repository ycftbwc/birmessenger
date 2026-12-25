package com.birmessenger.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService

/**
 * Dedicated foreground service for active in-app MatrixRTC, XMPP Jingle, and SIP calls.
 */
class CallForegroundService : LifecycleService() {
    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val notification = buildNotification("Call active")
        val serviceType =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val label = intent?.getStringExtra(EXTRA_LABEL) ?: "Call active"
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification(label))
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                "Active calls",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Keeps in-app encrypted audio and video calls active"
                setShowBadge(false)
            }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(label: String): Notification =
        NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle("BirMessenger call")
            .setContentText(label)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .build()

    companion object {
        const val CHANNEL_ID = "birmessenger_calls"
        const val NOTIFICATION_ID = 2002
        const val ACTION_START = "com.birmessenger.app.action.START_CALL_SERVICE"
        const val ACTION_STOP = "com.birmessenger.app.action.STOP_CALL_SERVICE"
        const val EXTRA_LABEL = "call_label"

        fun start(
            context: Context,
            label: String,
        ) {
            val intent =
                Intent(context, CallForegroundService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_LABEL, label)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, CallForegroundService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
