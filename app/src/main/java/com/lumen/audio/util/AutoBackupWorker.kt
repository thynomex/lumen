package com.lumen.audio.util

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** A single periodic request follows the selected backup interval. */
class AutoBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean(AutoBackupManager.ENABLED_KEY, false)) return Result.success()
        return try {
            AutoBackupManager.runIfDue(applicationContext)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Scheduled backup failed (${error.javaClass.simpleName})")
            Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "lumen_periodic_auto_backup"
        private const val TAG = "AutoBackupWorker"

        fun reconcile(context: Context, enabled: Boolean, frequency: String) {
            reconcile(WorkManager.getInstance(context.applicationContext), WORK_NAME, enabled, frequency)
        }

        internal fun reconcile(manager: WorkManager, name: String, enabled: Boolean, frequency: String): androidx.work.Operation {
            val days = AutoBackupManager.intervalDays(frequency)
            if (!enabled || days == null) {
                return manager.cancelUniqueWork(name)
            }
            val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(days, TimeUnit.DAYS)
                .setConstraints(androidx.work.Constraints.Builder().setRequiresStorageNotLow(true).build())
                .build()
            return manager.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
