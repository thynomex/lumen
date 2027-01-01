package com.codetrio.spatialflow.util

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.model.SongItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class DownloadPauseTest {
    @Test fun pausingPublishesResumeAndNotificationContinuesFromPartialBytes() = runBlocking<Unit> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val notifications = context.getSystemService(NotificationManager::class.java)
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val grant = Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        if (grant) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        val hadWifiOnly = prefs.contains("wifi_only_download")
        val wifiOnly = prefs.getBoolean("wifi_only_download", false)
        prefs.edit().putBoolean("wifi_only_download", false).apply()
        val song = SongItem.createOnlineSong("lumenDlTest", "Download test", "Fixture", null, 30_000, null)
        val videoId = requireNotNull(song.videoId)
        val partial = File(context.cacheDir, "temp_download_$videoId.tmp")
        val notificationId = song.id.toInt().coerceAtLeast(1)
        val requests = AtomicInteger()
        val resumedRange = CompletableDeferred<String?>()
        val disconnected = CountDownLatch(1)
        val firstReadBlocked = CountDownLatch(1)
        val secondReadBlocked = CountDownLatch(1)
        val chunkSize = 16_384

        suspend fun awaitNotification(action: String) = withTimeout(5_000) {
            var actions = emptyList<android.app.Notification.Action>()
            while (actions.map { it.title.toString() } != listOf(action, "Cancel")) {
                delay(25)
                actions = notifications.activeNotifications.find { it.id == notificationId }
                    ?.notification?.actions?.toList().orEmpty()
            }
            actions
        }

        try {
            check(!partial.exists())
            SongDownloader.downloadFromConnection(context, song) {
                val first = requests.incrementAndGet() == 1
                object : HttpURLConnection(URL("https://download.test/fixture")) {
                    private val closed = CountDownLatch(1)

                    override fun connect() {
                        if (!first) resumedRange.complete(getRequestProperty("Range"))
                        connected = true
                    }
                    override fun disconnect() { closed.countDown() }
                    override fun usingProxy() = false
                    override fun getResponseCode() = if (first) HTTP_OK else HTTP_PARTIAL
                    override fun getContentLengthLong() = if (first) 2L * chunkSize else chunkSize.toLong()
                    override fun getInputStream(): InputStream = object : InputStream() {
                        private var sent = false
                        override fun read() = error("Expected a buffered read")
                        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                            if (first && !sent) {
                                sent = true
                                bytes.fill(0, offset, offset + chunkSize)
                                return chunkSize
                            }
                            if (first) firstReadBlocked.countDown() else secondReadBlocked.countDown()
                            check(closed.await(10, TimeUnit.SECONDS)) { "Download was not interrupted" }
                            if (first) disconnected.countDown()
                            throw IOException("Stopped test transfer")
                        }
                    }
                }
            }
            assertTrue(firstReadBlocked.await(10, TimeUnit.SECONDS))
            assertEquals(50, SongDownloader.downloadProgress.value[videoId]?.percent)
            awaitNotification("Pause")
            SongDownloader.pauseDownload(context, videoId)
            assertTrue(disconnected.await(10, TimeUnit.SECONDS))
            SongDownloader.cancelOrphanedNotifications(context)
            assertEquals(SongDownloader.DownloadProgress(50, isPaused = true), SongDownloader.downloadProgress.value[videoId])
            assertEquals(chunkSize.toLong(), partial.length())
            val actions = awaitNotification("Resume")
            actions.first().actionIntent.send()
            assertEquals("bytes=$chunkSize-", withTimeout(10_000) { resumedRange.await() })
            assertTrue(secondReadBlocked.await(10, TimeUnit.SECONDS))
            assertEquals(SongDownloader.DownloadProgress(50), SongDownloader.downloadProgress.value[videoId])
            awaitNotification("Pause")
        } finally {
            SongDownloader.cancelDownload(context, videoId)
            withTimeout(10_000) { while (partial.exists()) delay(25) }
            prefs.edit().apply {
                if (hadWifiOnly) putBoolean("wifi_only_download", wifiOnly) else remove("wifi_only_download")
            }.apply()
        }
    }
}
