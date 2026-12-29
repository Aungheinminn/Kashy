package com.aungheinmin.kashy

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aungheinmin.kashy.data.AutoBackup
import com.aungheinmin.kashy.data.AutoBackupInterval
import java.util.concurrent.TimeUnit

class AutoBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as KashyApp
        return when (app.autoBackup.run()) {
            AutoBackup.Result.RETRY -> Result.retry()
            AutoBackup.Result.SKIPPED -> {
                // Left over from before a sign-out or turning it off while the app was closed.
                WorkManager.getInstance(app).cancelUniqueWork(NAME)
                Result.success()
            }
            else -> Result.success()
        }
    }

    companion object {
        private const val NAME = "drive-auto-backup"

        fun schedule(context: Context, interval: AutoBackupInterval) {
            val work = WorkManager.getInstance(context)
            if (interval == AutoBackupInterval.OFF) {
                work.cancelUniqueWork(NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(interval.days.toLong(), TimeUnit.DAYS)
                .setConstraints(constraints)
                .build()
            // UPDATE keeps the next run's time when the app starts again, and only changes how often it runs.
            work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
