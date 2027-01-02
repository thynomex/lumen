package com.codetrio.spatialflow.util

import androidx.core.content.edit
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import com.codetrio.spatialflow.service.DownloadNotificationReceiver
import com.antonkarpenko.ffmpegkit.ReturnCode
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.data.innertube.InnerTubeXResolver
import com.codetrio.spatialflow.data.innertube.YouTubeMusic
import com.codetrio.spatialflow.model.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

internal fun resolveDownloadContainerFormat(
    isFlacSource: Boolean,
    preferredFormat: String
): String = when {
    isFlacSource -> "flac"
    preferredFormat.equals("MP3", ignoreCase = true) ||
        preferredFormat.equals("FLAC", ignoreCase = true) -> "mp3"
    else -> "opus"
}

object SongDownloader {
    private const val TAG = "SongDownloader"
    private const val DOWNLOAD_PREFS = "downloaded_songs"
    private const val CHANNEL_ID = "spatialflow_downloads"
    private val scope = CoroutineScope(Dispatchers.IO)

    sealed class DownloadEvent {
        data class Completed(val song: SongItem) : DownloadEvent()
        data class Deleted(val song: SongItem) : DownloadEvent()
    }

    sealed class DeletionResult {
        data object Deleted : DeletionResult()
        data class NeedsPermission(val intentSender: android.content.IntentSender) : DeletionResult()
        data object Failed : DeletionResult()
    }

    val downloadEvents = kotlinx.coroutines.flow.MutableSharedFlow<DownloadEvent>(extraBufferCapacity = 64)

    private data class ActiveDownloadTask(
        val videoId: String,
        val song: SongItem,
        val notificationId: Int,
        @Volatile var isPaused: Boolean = false,
        @Volatile var isCancelled: Boolean = false,
        val customSubFolder: String? = null,
        val overrideFormat: String? = null,
        val openStream: (() -> HttpURLConnection)? = null,
        val transfer: DownloadTransfer,
        @Volatile var job: kotlinx.coroutines.Job? = null
    )

    private val activeTasks = java.util.concurrent.ConcurrentHashMap<String, ActiveDownloadTask>()
    private val downloadSemaphore = kotlinx.coroutines.sync.Semaphore(2)

    data class DownloadProgress(val percent: Int, val isPaused: Boolean = false)

    private val _downloadProgress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, DownloadProgress>> = _downloadProgress.asStateFlow()

    // An in-flight progress update must not overwrite the pause or cancel notification.
    private fun ActiveDownloadTask.publishProgress(context: Context, title: String, percent: Int, notify: Boolean) {
        synchronized(this) {
            if (isPaused || isCancelled || activeTasks[videoId] !== this) return
            _downloadProgress.update { it + (videoId to DownloadProgress(percent)) }
            if (notify) updateNotification(context, title, percent, notificationId, videoId)
        }
    }

    private fun ActiveDownloadTask.fail(context: Context): Boolean = synchronized(this) {
        if (isPaused || isCancelled || !activeTasks.remove(videoId, this)) return@synchronized false
        _downloadProgress.update { it - videoId }
        cancelNotification(context, notificationId)
        true
    }

    private fun ActiveDownloadTask.interrupt() {
        job?.cancel()
        // Capture this request before scheduling a potentially blocking disconnect.
        val connection = transfer.connection ?: return
        scope.launch {
            try {
                connection.disconnect()
            } catch (failure: RuntimeException) {
                Log.w(TAG, "Could not interrupt download connection", failure)
            }
        }
    }

    private fun File.deleteTemporary() {
        try {
            if (!delete() && exists()) Log.w(TAG, "Could not remove temporary file $name")
        } catch (failure: SecurityException) {
            Log.w(TAG, "Cannot access temporary file $name", failure)
        }
    }

    fun pauseDownload(context: Context, videoId: String) {
        val task = activeTasks[videoId] ?: return
        synchronized(task) {
            if (task.isPaused || task.isCancelled || activeTasks[videoId] !== task) return
            task.isPaused = true
            val progress = _downloadProgress.value[videoId] ?: DownloadProgress(0)
            _downloadProgress.update { it + (videoId to progress.copy(isPaused = true)) }
            updatePausedNotification(context, cleanTitle(task.song.title), progress.percent, task.notificationId, videoId)
            task.interrupt()
        }
    }

    fun resumeDownload(context: Context, videoId: String) {
        val task = activeTasks[videoId] ?: return
        if (!task.isPaused || task.isCancelled) return
        // The previous writer must be finished before a resumed request opens its partial file.
        scope.launch {
            task.job?.join()
            synchronized(task) {
                if (!task.isCancelled && activeTasks.remove(videoId, task)) {
                    enqueueDownload(
                        context.applicationContext, task.song, task.customSubFolder,
                        task.overrideFormat, task.openStream, task.transfer
                    )
                }
            }
        }
    }

    fun cancelDownload(context: Context, videoId: String) {
        val task = activeTasks[videoId]
        if (task != null) {
            synchronized(task) {
                if (activeTasks[videoId] !== task || task.isCancelled) return
                task.isCancelled = true
                _downloadProgress.update { it - videoId }
                cancelNotification(context, task.notificationId)
            }
            task.interrupt()
        } else {
            cancelNotification(context, videoId.hashCode() and 0x7FFFFFFF)
        }
        scope.launch {
            task?.job?.join()
            if (activeTasks[videoId] === task) {
                File(context.cacheDir, "temp_download_${videoId}.tmp").deleteTemporary()
                File(context.cacheDir, "temp_art_${videoId}.jpg").deleteTemporary()
                if (task != null) activeTasks.remove(videoId, task)
            }
        }
    }

    fun cancelOrphanedNotifications(context: Context) {
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val active = manager.activeNotifications
                for (statusBarNotification in active) {
                    if (statusBarNotification.notification.channelId == CHANNEL_ID &&
                        activeTasks.values.none { it.notificationId == statusBarNotification.id }
                    ) {
                        manager.cancel(statusBarNotification.id)
                    }
                }
            }
            // Startup cleanup runs asynchronously and may overlap a new download.
            context.cacheDir.listFiles()?.forEach { file ->
                val id = when {
                    file.name.startsWith("temp_download_") -> file.nameWithoutExtension.removePrefix("temp_download_")
                    file.name.startsWith("temp_art_") -> file.nameWithoutExtension.removePrefix("temp_art_")
                    else -> return@forEach
                }
                if (!activeTasks.containsKey(id)) file.deleteTemporary()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error cleaning orphaned notifications: ${e.message}")
        }
    }

    fun cleanTitle(title: String): String {
        var clean = title
        val regexes = listOf(
            "(?i)\\[official music video\\]",
            "(?i)\\(official music video\\)",
            "(?i)\\[official video\\]",
            "(?i)\\(official video\\)",
            "(?i)\\[lyrics\\]",
            "(?i)\\(lyrics\\)",
            "(?i)\\[lyric video\\]",
            "(?i)\\(lyric video\\)",
            "(?i)\\[official audio\\]",
            "(?i)\\(official audio\\)",
            "(?i)official music video",
            "(?i)official video",
            "(?i)lyric video",
            "(?i)\\[video\\]",
            "(?i)\\(video\\)",
            "(?i)\\[official release\\]",
            "(?i)\\(official release\\)"
        )
        for (regex in regexes) {
            clean = clean.replace(Regex(regex), "")
        }
        // Remove trailing dashes, slashes, and spaces
        return clean.trim().replace(Regex("\\s+"), " ").removeSuffix("-").removeSuffix("/").trim()
    }

    fun cleanArtist(artist: String): String {
        return artist.replace(Regex("(?i)\\s*-\\s*Topic"), "").trim().replace(Regex("\\s+"), " ")
    }

    fun cleanAlbum(title: String): String {
        var clean = cleanTitle(title)
        val albumRegexes = listOf(
            "(?i)\\s*\\((slowed|reverb|speed up|sped up|remix|slowed\\s*\\+\\s*reverb|slowed\\s*and\\s*reverb)\\)",
            "(?i)\\s*\\[(slowed|reverb|speed up|sped up|remix|slowed\\s*\\+\\s*reverb|slowed\\s*and\\s*reverb)\\]"
        )
        for (regex in albumRegexes) {
            clean = clean.replace(Regex(regex), "")
        }
        return clean.trim().replace(Regex("\\s+"), " ")
    }

    fun isWifiConnected(context: Context): Boolean {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val activeNetwork = connectivityManager?.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    @JvmOverloads
    fun downloadSong(
        context: Context, 
        song: SongItem, 
        customSubFolder: String? = null, 
        overrideFormat: String? = null
    ) = enqueueDownload(context.applicationContext, song, customSubFolder, overrideFormat)

    internal fun downloadFromConnection(context: Context, song: SongItem, openStream: () -> HttpURLConnection) =
        enqueueDownload(context.applicationContext, song, null, "MP3", openStream)

    private fun enqueueDownload(
        context: Context,
        song: SongItem,
        customSubFolder: String?,
        overrideFormat: String?,
        openStream: (() -> HttpURLConnection)? = null,
        transfer: DownloadTransfer = DownloadTransfer()
    ) {
        val videoId = song.videoId
        if (videoId.isNullOrEmpty()) {
            com.codetrio.spatialflow.ui.SnackbarController.showMessage("Local songs are already offline")
            return
        }

        val notificationId = song.id.toInt().coerceAtLeast(1)
        val task = ActiveDownloadTask(
            videoId, song, notificationId, customSubFolder = customSubFolder,
            overrideFormat = overrideFormat, openStream = openStream, transfer = transfer
        )
        if (activeTasks.putIfAbsent(videoId, task) != null) return
        val cleanTitleStr = cleanTitle(song.title)
        val cleanArtistStr = cleanArtist(song.artist)

        if (customSubFolder == null) {
            com.codetrio.spatialflow.ui.SnackbarController.showMessage(
                message = "Downloading: $cleanTitleStr",
                displayDurationMs = 3500L,
                actionLabel = "CANCEL",
                onActionClick = { cancelDownload(context, videoId) }
            )
        }

        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            downloadSemaphore.withPermit {
                if (task.isPaused || task.isCancelled) return@withPermit
                try {
                    val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
                    val wifiOnly = prefs.getBoolean("wifi_only_download", false)
                    if (wifiOnly && !isWifiConnected(context)) {
                        if (!task.fail(context)) return@withPermit
                        withContext(Dispatchers.Main) {
                            com.codetrio.spatialflow.ui.SnackbarController.showMessage("Download paused: Wi-Fi only mode enabled")
                        }
                        return@withPermit
                    }

                    val preferredFormat = overrideFormat ?: prefs.getString("download_audio_format", "FLAC") ?: "FLAC"
                    val preferredQuality = prefs.getString("download_audio_quality", "High") ?: "High"
                    val offlineLyrics = prefs.getBoolean("offline_lyrics", true)

                    task.publishProgress(context, cleanTitleStr, _downloadProgress.value[videoId]?.percent ?: 0, notify = true)
                    // Count the initial post toward the notification interval. A second post
                    // on the first packet competes with Pause and Resume on fast connections.
                    var lastProgressUpdate = android.os.SystemClock.elapsedRealtime()
                    currentCoroutineContext().ensureActive()

                    val suppliedConnection = task.openStream?.invoke()
                    var isFlacSource = false
                    var streamUrl = suppliedConnection?.url?.toString()

                    // If user prefers FLAC (Lossless) or specified FLAC override, resolve lossless stream
                    val isFlacRequested = preferredFormat.equals("FLAC", ignoreCase = true)
                    if (isFlacRequested && streamUrl == null) {
                        try {
                            ConsoleLogger.stream("Attempting Lossless FLAC download for: $cleanTitleStr")
                            val preferHiRes = preferredQuality.equals("Highest", ignoreCase = true)
                            val pipeline = QualityModeSelector.getActiveLosslessPriorityPipeline(context)
                            val durationSec = song.duration.takeIf { it > 0 }?.let { it / 1000L }
                            val losslessResult = com.codetrio.spatialflow.data.sourcepool.LosslessStreamResolver.resolveStream(
                                videoId = videoId,
                                title = cleanTitleStr,
                                artist = cleanArtistStr,
                                durationSeconds = durationSec,
                                preferHiRes = preferHiRes,
                                pipeline = pipeline,
                                context = context
                            )
                            if (losslessResult != null && losslessResult.url.isNotBlank()) {
                                streamUrl = losslessResult.url
                                isFlacSource = losslessResult.formatTag.contains("FLAC", ignoreCase = true)
                                ConsoleLogger.stream("⚡ ${losslessResult.providerName} download stream acquired: [${losslessResult.formatTag}]")
                            } else {
                                ConsoleLogger.stream("Lossless stream not matched for download, falling back to YouTube Opus/AAC")
                            }
                        } catch (e: Throwable) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            ConsoleLogger.stream("Lossless download resolution failed: ${e.message}")
                        }
                    }

                    val itxStream = if (streamUrl == null) {
                        runCatching {
                            InnerTubeXResolver.extractAudio(videoId = videoId, preferOpus = true, isDataSaver = false)
                        }.getOrNull()
                    } else null

                    currentCoroutineContext().ensureActive()
                    if (streamUrl == null) {
                        streamUrl = itxStream?.url ?: YouTubeMusic.getStreamUrl(videoId, forceHighQuality = true).getOrNull()
                    }

                    currentCoroutineContext().ensureActive()
                    if (streamUrl == null) {
                        if (!task.fail(context)) return@withPermit
                        withContext(Dispatchers.Main) {
                            com.codetrio.spatialflow.ui.SnackbarController.showMessage("Failed to extract download URL for $cleanTitleStr")
                        }
                        return@withPermit
                    }

                    val mimeType = itxStream?.mimeType ?: (if (isFlacSource) "audio/flac" else "")
                    val streamUrlLower = streamUrl.lowercase()
                    val isOpusSource = !isFlacSource && (mimeType.contains("webm", ignoreCase = true) || 
                                       mimeType.contains("opus", ignoreCase = true) ||
                                       streamUrlLower.contains("mime=audio/webm") ||
                                       streamUrlLower.contains("mime=audio%2fwebm") ||
                                       streamUrlLower.contains("codecs=opus") ||
                                       streamUrlLower.contains("codecs%3dopus") ||
                                       streamUrlLower.contains("itag=251") ||
                                       streamUrlLower.contains("itag=250") ||
                                       streamUrlLower.contains("itag=249"))

                    val tempDownloadFile = File(context.cacheDir, "temp_download_${videoId}.tmp")
                    task.transfer.download(
                        file = tempDownloadFile,
                        first = suppliedConnection ?: URL(streamUrl).openConnection() as HttpURLConnection,
                        reopen = task.openStream,
                        headers = itxStream?.headers ?: InnerTubeXResolver.headersFor(streamUrl).orEmpty()
                    ) { progress ->
                        val now = android.os.SystemClock.elapsedRealtime()
                        val notify = now - lastProgressUpdate > 400
                        if (notify) lastProgressUpdate = now
                        if (notify || _downloadProgress.value[videoId]?.percent != progress) {
                            task.publishProgress(context, cleanTitleStr, progress, notify)
                        }
                    }

                    currentCoroutineContext().ensureActive()
                    // Load, auto-crop 1:1, and compress thumbnail to a temp file
                    var artworkFile: File? = null
                    val artworkUrl = song.getAlbumArtUri()?.toString()
                        ?: song.thumbnailUrl
                        ?: song.videoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }

                    if (!artworkUrl.isNullOrEmpty() && !artworkUrl.startsWith("content://")) {
                        try {
                            val req = coil.request.ImageRequest.Builder(context)
                                .data(artworkUrl)
                                .allowHardware(false)
                                .build()
                            val res = coil.Coil.imageLoader(context).execute(req)
                            val originalBitmap = res.drawable?.let { d ->
                                (d as? android.graphics.drawable.BitmapDrawable)?.bitmap
                                    ?: d.toBitmap()
                            }
                            if (originalBitmap != null) {
                                val size = originalBitmap.width.coerceAtMost(originalBitmap.height)
                                val x = (originalBitmap.width - size) / 2
                                val y = (originalBitmap.height - size) / 2
                                val croppedBitmap = Bitmap.createBitmap(originalBitmap, x, y, size, size)
                                
                                val artFile = File(context.cacheDir, "temp_art_${videoId}.jpg")
                                FileOutputStream(artFile).use { fos ->
                                    croppedBitmap.compress(Bitmap.CompressFormat.JPEG, 95, fos)
                                }
                                artworkFile = artFile
                                Log.d(TAG, "Thumbnail successfully cropped and saved to ${artFile.absolutePath}")
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to fetch and crop thumbnail from $artworkUrl", e)
                        }
                    }

                    val resolvedContainer = resolveDownloadContainerFormat(
                        isFlacSource = isFlacSource,
                        preferredFormat = preferredFormat
                    )
                    val isFlac = resolvedContainer == "flac"
                    val isMp3 = resolvedContainer == "mp3"
                    val ext = resolvedContainer
                    val fileName = DownloadFiles.Track(cleanTitleStr, cleanArtistStr, videoId).filename(ext)
                    val targetSubFolder = DownloadFiles.outputFolder(customSubFolder)
                    val outputFile = AudioFileManager.createOutputFile(context, fileName, targetSubFolder)
                    val cleanAlbumStr = cleanAlbum(song.title)

                    val pictureBase64: String = artworkFile?.let { art ->
                        try {
                            val jpegBytes = art.readBytes()
                            val mime = "image/jpeg"
                            val mimeBytes = mime.toByteArray(Charsets.US_ASCII)
                            val buf = java.nio.ByteBuffer.allocate(
                                32 + mimeBytes.size + jpegBytes.size
                            ).order(java.nio.ByteOrder.BIG_ENDIAN)
                            buf.putInt(3)
                            buf.putInt(mimeBytes.size)
                            buf.put(mimeBytes)
                            buf.putInt(0)
                            buf.putInt(0)
                            buf.putInt(0)
                            buf.putInt(0)
                            buf.putInt(0)
                            buf.putInt(jpegBytes.size)
                            buf.put(jpegBytes)
                            android.util.Base64.encodeToString(buf.array(), android.util.Base64.NO_WRAP)
                        } catch (e: Exception) {
                            Log.e(TAG, "METADATA_BLOCK_PICTURE encoding failed", e)
                            ""
                        }
                    } ?: ""

                    var embeddedLyricsText = ""
                    if (offlineLyrics) {
                        val cachedLyrics = com.codetrio.spatialflow.data.lyrics.engine.LyricsHelper.getSingle(cleanTitleStr, cleanArtistStr)
                        if (!cachedLyrics.isNullOrBlank()) {
                            embeddedLyricsText = cachedLyrics
                            Log.d(TAG, "Using cached lyrics for $cleanTitleStr")
                        } else {
                            try {
                                val latch = java.util.concurrent.CountDownLatch(1)
                                val manager = com.codetrio.spatialflow.data.lyrics.engine.LyricsFetchManager.getInstance(context)
                                manager.fetchLyrics(
                                    title = cleanTitleStr,
                                    artist = cleanArtistStr,
                                    album = cleanAlbumStr,
                                    durationMs = song.duration,
                                    filePath = "",
                                    callback = object : com.codetrio.spatialflow.data.lyrics.engine.LyricsFetchManager.LyricsCallback {
                                        override fun onLyricsFound(result: com.codetrio.spatialflow.data.lyrics.LyricsResult) {
                                            val text = result.syncedLyrics ?: result.plainLyrics
                                            if (!text.isNullOrBlank()) {
                                                embeddedLyricsText = text
                                            }
                                            latch.countDown()
                                        }

                                        override fun onLyricsUpgraded(betterResult: com.codetrio.spatialflow.data.lyrics.LyricsResult) {
                                            onLyricsFound(betterResult)
                                        }

                                        override fun onLyricsNotFound(reason: String) {
                                            latch.countDown()
                                        }

                                        override fun onInstrumental() {
                                            latch.countDown()
                                        }
                                    },
                                    videoId = song.videoId
                                )
                                latch.await(8, java.util.concurrent.TimeUnit.SECONDS)
                            } catch (e: Exception) {
                                Log.w(TAG, "Lyrics pre-fetch timed out or failed for $cleanTitleStr", e)
                            }
                        }
                    }

                    val ffmpegArgs = when {
                        isFlac -> {
                            FFmpegCommandBuilder.buildFlacPackageArgs(
                                inputPath = tempDownloadFile.absolutePath,
                                outputPath = outputFile.absolutePath,
                                title = cleanTitleStr,
                                artist = cleanArtistStr,
                                album = cleanAlbumStr,
                                pictureBase64 = pictureBase64,
                                lyrics = embeddedLyricsText
                            ).toTypedArray()
                        }
                        isMp3 -> {
                            val bitrate = when (preferredQuality.lowercase()) {
                                "low" -> "96k"
                                "medium" -> "160k"
                                else -> "320k"
                            }
                            FFmpegCommandBuilder.buildMp3PackageArgs(
                                inputPath = tempDownloadFile.absolutePath,
                                outputPath = outputFile.absolutePath,
                                bitrate = bitrate,
                                title = cleanTitleStr,
                                artist = cleanArtistStr,
                                album = cleanAlbumStr,
                                coverArtPath = artworkFile?.absolutePath,
                                lyrics = embeddedLyricsText
                            ).toTypedArray()
                        }
                        else -> {
                            FFmpegCommandBuilder.buildOpusPackageArgs(
                                inputPath = tempDownloadFile.absolutePath,
                                outputPath = outputFile.absolutePath,
                                isOpusSource = isOpusSource,
                                title = cleanTitleStr,
                                artist = cleanArtistStr,
                                album = cleanAlbumStr,
                                pictureBase64 = pictureBase64,
                                lyrics = embeddedLyricsText
                            ).toTypedArray()
                        }
                    }

                    currentCoroutineContext().ensureActive()
                    if (task.isPaused || task.isCancelled) return@withPermit

                    Log.d(TAG, "Executing FFmpeg packaging (${ffmpegArgs.size} args, embeddedLyrics=${embeddedLyricsText.isNotEmpty()})")
                    val session = withFFmpegKit {
                        com.antonkarpenko.ffmpegkit.FFmpegKit.executeWithArguments(ffmpegArgs)
                    }
                    val success = ReturnCode.isSuccess(session.returnCode)

                    // Clean up temp files
                    tempDownloadFile.deleteTemporary()
                    artworkFile?.deleteTemporary()

                    if (task.isCancelled) {
                        outputFile.deleteTemporary()
                        cancelNotification(context, notificationId)
                        return@withPermit
                    }

                    if (!success) {
                        Log.e(TAG, "FFmpeg packaging failed with code ${session.returnCode}\n${session.allLogsAsString}")
                        throw Exception("FFmpeg failed to remux audio stream")
                    }

                    // Save the exact published URI so legacy downloads and new files share the same index.
                    val uri = AudioFileManager.scanFile(context, outputFile, targetSubFolder)
                    if (!videoId.startsWith("__")) {
                        context.getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE).edit { putString(videoId, uri.toString()) }
                    }

                    synchronized(task) {
                        if (!task.isCancelled) showFinishedNotification(context, cleanTitleStr, cleanArtistStr, notificationId)
                        _downloadProgress.update { it - videoId }
                        activeTasks.remove(videoId, task)
                    }
                    downloadEvents.tryEmit(DownloadEvent.Completed(song))

                    val formatLabel = if (isFlac) "Lossless FLAC" else ext.uppercase()
                    withContext(Dispatchers.Main) {
                        com.codetrio.spatialflow.ui.SnackbarController.showMessage(
                            "Downloaded ($formatLabel): $cleanTitleStr",
                            iconResId = R.drawable.ic_downloaded
                        )
                    }

                } catch (e: Exception) {
                    if (task.isCancelled || task.isPaused || e is kotlinx.coroutines.CancellationException) {
                        // The command that stopped the task owns cleanup. Pausing retains partial bytes.
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        return@withPermit
                    }
                    if (!task.fail(context)) return@withPermit
                    Log.e(TAG, "Download failed for ${song.title}", e)
                    withContext(Dispatchers.Main) {
                        com.codetrio.spatialflow.ui.SnackbarController.showMessage("Download failed: ${e.message}")
                    }
                }
            }
        }
        task.job = job
        job.start()
    }

    fun downloadPlaylist(context: Context, songs: List<SongItem>) {
        val downloadable = songs.filter { !it.videoId.isNullOrEmpty() && !isSongDownloaded(context, it) }
        if (downloadable.isEmpty()) {
            com.codetrio.spatialflow.ui.SnackbarController.showMessage("All tracks in playlist are already downloaded")
            return
        }
        com.codetrio.spatialflow.ui.SnackbarController.showMessage("Queuing ${downloadable.size} tracks for download")
        scope.launch {
            downloadable.forEach { song ->
                downloadSong(context, song)
            }
        }
    }

    private fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress of active song downloads"
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(context: Context, title: String, progress: Int, notificationId: Int, videoId: String = "") {
        createNotificationChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle("Downloading Track")
            .setContentText("$title ($progress%)")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, false)

        if (videoId.isNotEmpty()) {
            val pauseIntent = Intent(context, DownloadNotificationReceiver::class.java).apply {
                action = DownloadNotificationReceiver.ACTION_PAUSE_DOWNLOAD
                putExtra(DownloadNotificationReceiver.EXTRA_VIDEO_ID, videoId)
                putExtra(DownloadNotificationReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            }
            val pausePendingIntent = PendingIntent.getBroadcast(
                context,
                notificationId * 10 + 1,
                pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val cancelIntent = Intent(context, DownloadNotificationReceiver::class.java).apply {
                action = DownloadNotificationReceiver.ACTION_CANCEL_DOWNLOAD
                putExtra(DownloadNotificationReceiver.EXTRA_VIDEO_ID, videoId)
                putExtra(DownloadNotificationReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            }
            val cancelPendingIntent = PendingIntent.getBroadcast(
                context,
                notificationId * 10 + 2,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            builder.addAction(R.drawable.ic_pause, "Pause", pausePendingIntent)
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPendingIntent)
        }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, builder.build())
    }

    private fun updatePausedNotification(context: Context, title: String, progress: Int, notificationId: Int, videoId: String) {
        createNotificationChannel(context)
        val resumeIntent = Intent(context, DownloadNotificationReceiver::class.java).apply {
            action = DownloadNotificationReceiver.ACTION_RESUME_DOWNLOAD
            putExtra(DownloadNotificationReceiver.EXTRA_VIDEO_ID, videoId)
            putExtra(DownloadNotificationReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val resumePendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId * 10 + 3,
            resumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(context, DownloadNotificationReceiver::class.java).apply {
            action = DownloadNotificationReceiver.ACTION_CANCEL_DOWNLOAD
            putExtra(DownloadNotificationReceiver.EXTRA_VIDEO_ID, videoId)
            putExtra(DownloadNotificationReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val cancelPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId * 10 + 2,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle("Download Paused")
            .setContentText("$title ($progress%) — Tap resume to continue")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(false)
            .setAutoCancel(true)
            .setProgress(100, progress, false)
            .addAction(R.drawable.ic_play, "Resume", resumePendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPendingIntent)

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, builder.build())
    }

    private fun showFinishedNotification(context: Context, title: String, artist: String, notificationId: Int) {
        createNotificationChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle("Download Complete")
            .setContentText("$title — $artist")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, builder.build())
    }

    private fun cancelNotification(context: Context, notificationId: Int) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(notificationId)
    }

    fun isSongDownloaded(context: Context, song: SongItem): Boolean =
        song.videoId.isNullOrBlank() || getDownloadedSongUri(context, song) != null

    suspend fun filterMissingSongsAsync(context: Context, songs: List<SongItem>): List<SongItem> =
        withContext(Dispatchers.IO) {
            songs.filter { !isSongDownloaded(context, it) }
        }

    private data class Download(
        val uri: Uri,
        val path: String,
        val size: Long,
        val id: Long = path.hashCode().toLong(),
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val albumId: Long = 0L,
        val duration: Long = 0L,
        val dateAdded: Long = 0L
    ) {
        fun asSong(): SongItem {
            val stem = DownloadFiles.withoutSuffix(File(path).name)
            return SongItem(
                id = id,
                rawTitle = title?.takeIf { it.isNotBlank() } ?: stem.substringBefore(" - "),
                rawArtist = artist?.takeUnless { it.isBlank() || it == "<unknown>" } ?: stem.substringAfter(" - ", "Unknown Artist"),
                albumId = albumId,
                path = path,
                duration = duration,
                dateAdded = dateAdded
            ).also {
                it.contentUri = uri
                it.videoId = if (uri.scheme == "file") "downloaded_local_$id" else "downloaded_$id"
                it.thumbnailUrl = uri.toString()
                it.albumName = album.orEmpty()
            }
        }
    }

    // Query only the app's music and download folders. MediaStore can index one file in both collections.
    @Suppress("DEPRECATION")
    private fun downloads(context: Context, track: DownloadFiles.Track? = null, selected: Uri? = null): List<Download> {
        val root = Environment.getExternalStorageDirectory()
        val indexed = linkedMapOf<String, Download>()
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        var queried = false
        val audio = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val collections = if (modern) listOf(audio, MediaStore.Downloads.EXTERNAL_CONTENT_URI) else listOf(audio)
        val pathColumn = if (modern) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
        val nameColumn = MediaStore.MediaColumns.DISPLAY_NAME
        val args = DownloadFiles.folders.map { if (modern) "$it/%" else "${File(root, it).absolutePath}/%" }.toMutableList()
        val selection = buildString {
            append(args.joinToString(" OR ", "(", ")") { "$pathColumn LIKE ?" })
            append(" AND ${MediaStore.MediaColumns.SIZE} > 0")
            if (modern) append(" AND ${MediaStore.MediaColumns.IS_PENDING} = 0")
            if (track != null) {
                append(" AND ($nameColumn IN (${track.legacyNames.joinToString { "?" }})")
                args.addAll(track.legacyNames)
                if (track.id != null) {
                    append(" OR $nameColumn LIKE ?")
                    args.add("% [${track.id}]%")
                }
                append(")")
            }
        }
        for (collection in collections) {
            if (selected != null && !selected.toString().startsWith("$collection/")) continue
            val projection = buildList {
                add(MediaStore.MediaColumns._ID)
                add(nameColumn)
                add(MediaStore.MediaColumns.SIZE)
                add(MediaStore.MediaColumns.DATA)
                add(MediaStore.MediaColumns.DATE_ADDED)
                if (modern) add(pathColumn)
                if (collection == audio) {
                    add(MediaStore.Audio.Media.TITLE)
                    add(MediaStore.Audio.Media.ARTIST)
                    add(MediaStore.Audio.Media.ALBUM)
                    add(MediaStore.Audio.Media.ALBUM_ID)
                    add(MediaStore.Audio.Media.DURATION)
                }
            }
            try {
                context.contentResolver.query(
                    selected ?: collection, projection.toTypedArray(), selection, args.toTypedArray(),
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC"
                )?.use { cursor ->
                    fun text(column: String) = cursor.getColumnIndex(column).takeIf { it >= 0 }?.let(cursor::getString)
                    fun number(column: String) = cursor.getColumnIndex(column).takeIf { it >= 0 }?.let(cursor::getLong) ?: 0L
                    queried = true
                    while (cursor.moveToNext()) {
                        val name = text(nameColumn) ?: continue
                        if (!DownloadFiles.isAudio(name) || track?.matches(name) == false) continue
                        val relative = if (modern) text(pathColumn)?.takeIf(DownloadFiles::isFolder) ?: continue else null
                        val path = text(MediaStore.MediaColumns.DATA)?.takeIf { it.isNotBlank() }
                            ?: relative?.let { File(File(root, it), name).absolutePath } ?: continue
                        if (!modern && !DownloadFiles.managedFile(root, File(path))) continue
                        val id = number(MediaStore.MediaColumns._ID)
                        val uri = ContentUris.withAppendedId(collection, id)
                        if (selected != null && selected != uri) continue
                        indexed.putIfAbsent(path, Download(
                            uri, path, number(MediaStore.MediaColumns.SIZE), id,
                            text(MediaStore.Audio.Media.TITLE), text(MediaStore.Audio.Media.ARTIST),
                            text(MediaStore.Audio.Media.ALBUM), number(MediaStore.Audio.Media.ALBUM_ID),
                            number(MediaStore.Audio.Media.DURATION), number(MediaStore.MediaColumns.DATE_ADDED) * 1000L
                        ))
                    }
                }
            } catch (error: Exception) {
                Log.w(TAG, "Cannot query $collection for downloaded audio", error)
            }
            if (selected != null) break
            if (track?.id != null && indexed.values.any { DownloadFiles.videoId(File(it.path).name) == track.id }) break
        }
        if (selected == null && track == null) {
            for (file in DownloadFiles.files(root)) {
                indexed.putIfAbsent(file.absolutePath, file.asDownload())
            }
        } else if (selected == null && track != null && indexed.isEmpty()) {
            // Avoid scanning every playlist during streaming. A successful MediaStore query covers
            // scoped storage. On older devices the media scanner may not have indexed the file yet.
            if (!modern || !queried) DownloadFiles.find(root, track)?.let { return listOf(it.asDownload()) }
        }
        return if (track?.id == null) indexed.values.toList() else indexed.values.sortedByDescending {
            DownloadFiles.videoId(File(it.path).name) == track.id
        }
    }

    private fun File.asDownload() = Download(Uri.fromFile(this), absolutePath, length(), dateAdded = lastModified())

    fun getDownloadedSongUri(context: Context, song: SongItem): Uri? {
        val videoId = song.videoId?.takeIf { it.isNotBlank() } ?: return null
        if (videoId == "downloaded_${song.id}" || videoId == "downloaded_local_${song.id}") {
            // Only the selected file may be removed, even if another playlist has the same display name.
            val uri = song.contentUri
            return if (uri.scheme == "file") {
                val file = File(uri.path ?: return null)
                uri.takeIf { DownloadFiles.managedFile(Environment.getExternalStorageDirectory(), file) && file.isFile }
            } else {
                downloads(context, selected = uri).firstOrNull { it.path == song.path }?.uri
            }
        }
        val track = DownloadFiles.Track(cleanTitle(song.title), cleanArtist(song.artist), videoId)
        val saved = context.getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE)
        if (!videoId.startsWith("__")) {
            val uri = saved.getString(videoId, null)?.let(Uri::parse)
            if (uri != null && uri.scheme == "file") {
                val file = uri.path?.let(::File)
                if (file != null && track.matches(file.name) && file.isFile && file.length() > 0 &&
                    DownloadFiles.managedFile(Environment.getExternalStorageDirectory(), file)
                ) return uri
            }
            if (uri != null && uri.scheme == "content") {
                try {
                    if (android.provider.DocumentsContract.isDocumentUri(context, uri)) {
                        val columns = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE)
                        context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst() && cursor.getLong(1) > 0 && track.matches(cursor.getString(0).orEmpty())) return uri
                        }
                    } else {
                        downloads(context, track, uri).firstOrNull()?.let { return it.uri }
                    }
                } catch (error: Exception) {
                    Log.d(TAG, "Saved download is no longer accessible", error)
                }
            }
        }
        return downloads(context, track).firstOrNull()?.uri
    }

    fun getDownloadedSongsCount(context: Context): Int = downloads(context).size

    fun getDownloadedStorageBytes(context: Context): Long = downloads(context).sumOf { it.size }

    fun getAllDownloadedSongs(context: Context): List<SongItem> =
        downloads(context).sortedByDescending { it.dateAdded }.map { it.asSong() }

    // Library > Device Files contains MediaStore rows, including music outside Lumen's
    // download folders. Never resolve a device deletion by title, video ID or filename.
    internal fun deleteDeviceSongWithResult(
        context: Context,
        song: SongItem,
        afterSystemApproval: Boolean = false
    ): DeletionResult {
        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
        if (song.id <= 0 || !song.videoId.isNullOrBlank() || song.contentUri != uri) return DeletionResult.Failed
        val resolver = context.contentResolver
        try {
            val columns = arrayOf(MediaStore.Audio.Media.DATA)
            resolver.query(uri, columns, null, null, null)?.use { cursor ->
                val exists = cursor.moveToFirst()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && afterSystemApproval) {
                    // createDeleteRequest performs the deletion itself. Never delete a replacement row.
                    return if (exists) DeletionResult.Failed else DeletionResult.Deleted
                }
                if (!exists || song.path.isNullOrBlank() || cursor.getString(0) != song.path) {
                    return DeletionResult.Failed
                }
            } ?: return DeletionResult.Failed

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val request = MediaStore.createDeleteRequest(resolver, listOf(uri))
                return DeletionResult.NeedsPermission(request.intentSender)
            }
            return if (resolver.delete(uri, null, null) == 1) DeletionResult.Deleted else DeletionResult.Failed
        } catch (error: SecurityException) {
            // Android 10 grants write access only. Retry the same validated row once on approval.
            if (!afterSystemApproval && Build.VERSION.SDK_INT == Build.VERSION_CODES.Q &&
                error is android.app.RecoverableSecurityException
            ) {
                return DeletionResult.NeedsPermission(error.userAction.actionIntent.intentSender)
            }
            Log.w(TAG, "Cannot delete device audio", error)
        } catch (error: Exception) {
            Log.e(TAG, "Failed to delete device audio", error)
        }
        return DeletionResult.Failed
    }

    fun deleteDownloadedSong(context: Context, song: SongItem): Boolean {
        return when (val res = deleteDownloadedSongWithResult(context, song)) {
            is DeletionResult.Deleted -> true
            is DeletionResult.NeedsPermission -> {
                val activity = context.findActivity()
                if (activity != null) {
                    runCatching {
                        activity.startIntentSenderForResult(res.intentSender, 9999, null, 0, 0, 0)
                    }
                }
                false
            }
            is DeletionResult.Failed -> false
        }
    }

    fun deleteDownloadedSongWithResult(context: Context, song: SongItem): DeletionResult {
        val uri = getDownloadedSongUri(context, song) ?: return DeletionResult.Failed
        try {
            when (uri.scheme) {
                "content" -> {
                    if (android.provider.DocumentsContract.isDocumentUri(context, uri)) {
                        if (!android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)) return DeletionResult.Failed
                    } else if (context.contentResolver.delete(uri, null, null) == 0) {
                        return DeletionResult.Failed
                    }
                }
                "file" -> {
                    val file = File(uri.path ?: return DeletionResult.Failed)
                    if (!DownloadFiles.managedFile(Environment.getExternalStorageDirectory(), file) || !file.delete()) {
                        return DeletionResult.Failed
                    }
                    AudioFileManager.scanDeletedFile(context, file)
                }
                else -> return DeletionResult.Failed
            }
        } catch (error: SecurityException) {
            buildDeletionIntentSender(context, listOf(uri), error)?.let { return DeletionResult.NeedsPermission(it) }
            return DeletionResult.Failed
        } catch (error: Exception) {
            Log.e(TAG, "Failed to delete downloaded track", error)
            return DeletionResult.Failed
        }
        val saved = context.getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE)
        song.videoId?.takeUnless { it.startsWith("__") }?.let { id ->
            if (saved.getString(id, null) == uri.toString()) saved.edit { remove(id) }
        }
        downloadEvents.tryEmit(DownloadEvent.Deleted(song))
        com.codetrio.spatialflow.ui.SnackbarController.showMessage("Deleted: ${song.title}")
        return DeletionResult.Deleted
    }

    fun createBatchDeleteIntentSender(context: Context, songs: List<SongItem>): android.content.IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || songs.isEmpty()) return null
        val uris = songs.mapNotNull { getDownloadedSongUri(context, it) }
            .filter { it.scheme == "content" && it.authority == MediaStore.AUTHORITY }.distinct()
        return buildDeletionIntentSender(context, uris)
    }

    private fun buildDeletionIntentSender(
        context: Context,
        uris: List<Uri>,
        securityException: SecurityException? = null
    ): android.content.IntentSender? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && uris.isNotEmpty()) {
                MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender
            } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q &&
                securityException is android.app.RecoverableSecurityException
            ) {
                securityException.userAction.actionIntent.intentSender
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to build deletion IntentSender", e)
            null
        }
    }

    fun clearAllDownloadedSongs(context: Context) {
        val songs = getAllDownloadedSongs(context)
        if (songs.isEmpty()) return

        var count = 0
        val remaining = mutableListOf<SongItem>()
        songs.forEach { song ->
            if (deleteDownloadedSongWithResult(context, song) is DeletionResult.Deleted) count++
            else remaining.add(song)
        }
        if (remaining.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sender = createBatchDeleteIntentSender(context, remaining)
            val activity = context.findActivity()
            if (sender != null && activity != null) {
                runCatching {
                    activity.startIntentSenderForResult(sender, 9999, null, 0, 0, 0)
                    return
                }
            }
        }
        com.codetrio.spatialflow.ui.SnackbarController.showMessage("Cleared $count downloaded tracks")
    }

    fun requestDeletionPermission(context: Context, uris: List<Uri>, securityException: SecurityException? = null) {
        val activity = context.findActivity() ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                securityException is android.app.RecoverableSecurityException
            ) {
                val intentSender = securityException.userAction.actionIntent.intentSender
                activity.startIntentSenderForResult(intentSender, 9999, null, 0, 0, 0)
                return
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && uris.isNotEmpty()) {
                val pendingIntent = MediaStore.createDeleteRequest(context.contentResolver, uris)
                activity.startIntentSenderForResult(
                    pendingIntent.intentSender,
                    9999,
                    null, 0, 0, 0
                )
            } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                val firstUri = uris.firstOrNull() ?: return
                try {
                    context.contentResolver.delete(firstUri, null, null)
                } catch (e: android.app.RecoverableSecurityException) {
                    activity.startIntentSenderForResult(
                        e.userAction.actionIntent.intentSender,
                        9999,
                        null, 0, 0, 0
                    )
                }
            } else {
                if (androidx.core.content.ContextCompat.checkSelfPermission(
                        context,
                        android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                    ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    androidx.core.app.ActivityCompat.requestPermissions(
                        activity,
                        arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE),
                        9999
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch deletion permission dialog", e)
        }
    }

    private fun Context.findActivity(): android.app.Activity? {
        var ctx = this
        while (ctx is android.content.ContextWrapper) {
            if (ctx is android.app.Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    fun downloadPlaylist(
        context: Context,
        playlistTitle: String,
        songs: List<SongItem>,
        format: String // "opus" or "mp3"
    ) {
        if (songs.isEmpty()) {
            com.codetrio.spatialflow.ui.SnackbarController.showMessage("No songs to download in '$playlistTitle'")
            return
        }
        val cleanPlaylistName = playlistTitle.replace(Regex("[^a-zA-Z0-9._\\s-]"), "_").trim()
        val subFolder = "Lumen/Playlists/$cleanPlaylistName"
        com.codetrio.spatialflow.ui.SnackbarController.showMessage("Starting batch download: ${songs.size} songs from '$playlistTitle' ($format)")
        
        scope.launch {
            songs.forEach { song ->
                downloadSong(
                    context = context,
                    song = song,
                    customSubFolder = subFolder,
                    overrideFormat = format
                )
            }
        }
    }
}
