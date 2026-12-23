package com.lumen.audio.data.cache

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Removes stale, app-generated temporary files without touching managed media or image caches. */
class CacheAutoTrimWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        trimNow(applicationContext)
        Result.success()
    } catch (error: Exception) {
        Log.w(TAG, "Cache auto-trim failed", error)
        Result.retry()
    }

    companion object {
        private const val TAG = "CacheAutoTrimWorker"
        const val WORK_NAME = "lumen_periodic_cache_auto_trim"
        private const val MINIMUM_AGE_MS = 24L * 60L * 60L * 1000L
        private val TEMP_PREFIXES = setOf("temp_", "8d_audio_", "transcode_", "share_story_", "lyric_share_")

        /** A safe manual/startup hook for the storage settings screen. */
        suspend fun trimNow(context: Context): Long = withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val cutoff = System.currentTimeMillis() - MINIMUM_AGE_MS
            var reclaimed = 0L
            for (root in listOfNotNull(app.cacheDir, app.externalCacheDir)) {
                if (!root.isDirectory) continue
                root.listFiles().orEmpty().forEach { file ->
                    reclaimed += if (file.isFile && (file.name.startsWithAny(TEMP_PREFIXES) ||
                                file.name.endsWith(".tmp", ignoreCase = true)) && file.lastModified() < cutoff
                    ) deleteFile(file) else 0L
                }
                val output = File(root, "Lumen_output")
                if (output.isDirectory) reclaimed += deleteExpiredFiles(output, cutoff)
            }
            Log.d(TAG, "Cache auto-trim reclaimed $reclaimed bytes")
            reclaimed
        }

        fun schedulePeriodicTrim(context: Context) {
            val request = PeriodicWorkRequestBuilder<CacheAutoTrimWorker>(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        private fun String.startsWithAny(prefixes: Set<String>) = prefixes.any { startsWith(it, ignoreCase = true) }

        private fun deleteExpiredFiles(directory: File, cutoff: Long): Long {
            if (!directory.isDirectory) return 0L
            var reclaimed = 0L
            directory.listFiles().orEmpty().forEach { child ->
                if (child.isDirectory) {
                    reclaimed += deleteExpiredFiles(child, cutoff)
                    if (child.lastModified() < cutoff && child.listFiles().isNullOrEmpty()) child.delete()
                } else if (child.lastModified() < cutoff) {
                    reclaimed += deleteFile(child)
                }
            }
            return reclaimed
        }

        private fun deleteFile(file: File): Long {
            val length = file.length().coerceAtLeast(0L)
            return if (file.delete()) length else 0L
        }
    }
}
