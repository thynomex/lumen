package com.lumen.audio.data.sourcepool

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** Renews community accounts while the app is in the background. */
class SourcePoolRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        if (prefs.getBoolean("offline_only_mode", false)) return Result.success()
        return try {
            val refreshed = SourcePoolAccounts.refresh(applicationContext)
            if (refreshed || prefs.getBoolean("offline_only_mode", false)) Result.success() else Result.retry()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Account refresh failed (${error.javaClass.simpleName})")
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "SourcePoolRefreshWorker"
        const val WORK_NAME = "lumen_periodic_source_pool_refresh"

        fun schedulePeriodicRefresh(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<SourcePoolRefreshWorker>(6, TimeUnit.HOURS)
                    .setInitialDelay(6, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            }.onFailure { error ->
                Log.w(TAG, "Account refresh scheduling failed (${error.javaClass.simpleName})")
            }
        }
    }
}
