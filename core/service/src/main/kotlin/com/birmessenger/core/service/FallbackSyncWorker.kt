package com.birmessenger.core.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.birmessenger.core.protocol.ConnectTrigger
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Battery-friendly WorkManager safety net for OEM-restricted devices and scheduled outbox flush.
 */
class FallbackSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params),
    KoinComponent {
    private val coordinator: ConnectionCoordinator by inject()

    override suspend fun doWork(): Result =
        runCatching {
            coordinator.start(ConnectTrigger.PERIODIC_SYNC)
            coordinator.flushDueOutbox()
            Result.success()
        }.getOrElse {
            Result.retry()
        }
}
