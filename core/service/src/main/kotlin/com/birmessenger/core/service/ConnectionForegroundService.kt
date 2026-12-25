package com.birmessenger.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.birmessenger.core.protocol.ConnectTrigger
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Self-contained foreground service maintaining resilient protocol connections without FCM/GMS.
 */
class ConnectionForegroundService : LifecycleService() {
    private val coordinator: ConnectionCoordinator by inject()

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val initial = buildNotification(coordinator.summary.value)
        val serviceType =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
            } else {
                0
            }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, initial, serviceType)

        lifecycleScope.launch {
            coordinator.summary.collectLatest { summary ->
                val nm = getSystemService(NotificationManager::class.java)
                nm?.notify(NOTIFICATION_ID, buildNotification(summary))
            }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                coordinator.stop()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RECONNECT -> coordinator.start(ConnectTrigger.MANUAL_RETRY)
            else -> coordinator.start(ConnectTrigger.APP_START)
        }
        return START_STICKY
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                "Background connections",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Keeps self-contained protocol connections active without Google services"
                setShowBadge(false)
            }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(summary: ConnectivitySummary): Notification {
        val stopIntent =
            PendingIntent.getService(
                this,
                1,
                Intent(this, ConnectionForegroundService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val reconnectIntent =
            PendingIntent.getService(
                this,
                2,
                Intent(this, ConnectionForegroundService::class.java).setAction(ACTION_RECONNECT),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val body =
            when {
                !summary.networkAvailable -> "Waiting for network"
                summary.totalEnabledCount == 0 -> "Ready • no accounts added yet"
                else -> "${summary.connectedCount}/${summary.totalEnabledCount} accounts connected"
            }

        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle("BirMessenger")
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Reconnect", reconnectIntent)
            .addAction(0, "Pause", stopIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "birmessenger_connections"
        const val NOTIFICATION_ID = 4100
        const val ACTION_START = "com.birmessenger.app.action.START_SERVICE"
        const val ACTION_STOP = "com.birmessenger.app.action.STOP_SERVICE"
        const val ACTION_RECONNECT = "com.birmessenger.app.action.RECONNECT_SERVICE"

        fun start(context: Context) {
            val intent = Intent(context, ConnectionForegroundService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ConnectionForegroundService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
