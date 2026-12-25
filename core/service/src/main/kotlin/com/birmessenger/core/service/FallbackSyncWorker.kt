package com.birmessenger.core.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.birmessenger.core.protocol.ConnectTrigger
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Battery-friendly WorkManager safety net for OEM-restricted devices where persistent sockets pause.
 */
class FallbackSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params),
    KoinComponent {
    private val coordinator: ConnectionCoordinator by inject()

    override suspend fun doWork(): Result {
        return runCatching {
            coordinator.start(ConnectTrigger.PERIODIC_SYNC)
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }
}
