package com.quaderno.companion.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.quaderno.companion.data.SettingsStore
import java.util.concurrent.TimeUnit

/**
 * WorkManager background worker that periodically syncs the chosen SAF cloud folder
 * with Quaderno Gen 2 whenever connected to unmetered Wi-Fi.
 */
class AutoSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val settings = SettingsStore(applicationContext)
        if (!settings.autoSyncEnabled || !settings.isPaired || settings.syncFolderUri.isBlank()) {
            return Result.success()
        }
        return runCatching {
            CloudSyncEngine.runSync(applicationContext, settings, dryRun = false)
            Result.success()
        }.getOrElse {
            // Device may simply be asleep / Wi-Fi off; quietly succeed so WorkManager doesn't spam backoff
            Result.success()
        }
    }

    companion object {
        private const val WORK_NAME = "quaderno_periodic_cloud_sync"

        fun schedule(context: Context, intervalMinutes: Long) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .build()
            val req = PeriodicWorkRequestBuilder<AutoSyncWorker>(
                intervalMinutes.coerceAtLeast(15L),
                TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
