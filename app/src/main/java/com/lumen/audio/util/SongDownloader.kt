package com.lumen.audio.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.ContentUris
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log

import androidx.core.app.NotificationCompat
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import com.lumen.audio.R
import com.lumen.audio.data.innertube.InnerTubeHttpException
import com.lumen.audio.data.innertube.InnerTubeXResolver
import com.lumen.audio.data.innertube.ResolvedStream
import com.lumen.audio.data.innertube.SharedHttpClients
import com.lumen.audio.data.innertube.StreamData
import com.lumen.audio.data.innertube.YouTubeMusic
import com.lumen.audio.service.AudioPlaybackService
import com.lumen.audio.service.PlaybackQolPreferences
import com.lumen.audio.data.lyrics.engine.LyricsFetchManager
import com.lumen.audio.data.sourcepool.HiFiStreams
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.job
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object SongDownloader {
    private const val TAG = "SongDownloader"
    private const val CHANNEL_ID = "spatialflow_downloads"
    private const val DOWNLOAD_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadSlots = Semaphore(3)
    private const val DOWNLOAD_PREFS = "downloaded_songs"
    private const val NETWORK_REQUIRED = "This download needs a permitted network connection"

    private val _downloadProgress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Int>> = _downloadProgress.asStateFlow()

    private data class PausedDownloadRequest(
        val song: SongItem,
        val format: DownloadFormat,
        val playlistTitle: String?,
        val replaceExisting: Boolean
    )

    private val activeJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    private val pausedRequests = java.util.concurrent.ConcurrentHashMap<String, PausedDownloadRequest>()

    fun pauseDownload(context: Context, videoId: String) {
        activeJobs.remove(videoId)?.cancel()
        _downloadProgress.update { it - videoId }
        val notificationId = videoId.hashCode().and(Int.MAX_VALUE).coerceAtLeast(1)
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(notificationId)
    }

    fun resumeDownload(context: Context, videoId: String) {
        val paused = pausedRequests.remove(videoId) ?: return
        downloadSong(context, paused.song, paused.format, paused.playlistTitle, paused.replaceExisting)
    }

    fun cancelDownload(context: Context, videoId: String) {
        pausedRequests.remove(videoId)
        activeJobs.remove(videoId)?.cancel()
        _downloadProgress.update { it - videoId }
        val notificationId = videoId.hashCode().and(Int.MAX_VALUE).coerceAtLeast(1)
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(notificationId)
    }

    private val migrationStarted = AtomicBoolean()
    @Volatile private var downloadIndex: DownloadedSongIndex? = null

    fun cleanTitle(title: String): String = DownloadFileNames.cleanTitle(title)
    fun cleanArtist(artist: String): String = DownloadFileNames.cleanArtist(artist)
    fun cleanAlbum(title: String): String = DownloadFileNames.cleanAlbum(title)

    fun downloadSong(
        context: Context,
        song: SongItem,
        format: DownloadFormat = PlaybackQolPreferences(context).downloadFormat,
        playlistTitle: String? = null,
        replaceExisting: Boolean = false
    ) {
        val videoId = song.videoId
        if (videoId.isNullOrEmpty()) {
            com.lumen.audio.ui.SnackbarController.showMessage("Local songs are already offline")
            return
        }

        synchronized(_downloadProgress) {
            if (_downloadProgress.value.containsKey(videoId)) return
            _downloadProgress.update { it + (videoId to 0) }
        }
        val appContext = context.applicationContext
        val notificationId = videoId.hashCode().and(Int.MAX_VALUE).coerceAtLeast(1)
        val tagTitle = LocalTrackMetadata.knownTitle(cleanTitle(song.title)) ?: LocalTrackMetadata.knownTitle(song.title)
        val cleanTitleStr = tagTitle ?: "Unknown Title"
        fun downloadArtist() = ArtistCredit.known(cleanArtist(song.artist))
            ?: YouTubeMusic.knownMusicArtist(videoId)?.let(::cleanArtist)?.let(ArtistCredit::known)
        fun filename(artist: String?, extension: String) = "$cleanTitleStr - ${ArtistCredit.display(artist)} [$videoId].$extension"
        val folder = playlistTitle?.let {
            val segment = it.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(80).trim(' ', '.').ifBlank { "Playlist" }
            "Lumen/Playlists/$segment"
        } ?: "Lumen/Songs"
        val configuredTree = appContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).getString("download_folder", null)
            ?.takeIf { it.startsWith("content://") }?.let(Uri::parse)

        com.lumen.audio.ui.SnackbarController.showMessage("Extracting and starting download: $cleanTitleStr")

        val job = scope.launch(start = CoroutineStart.LAZY) {
            val owner = currentCoroutineContext().job
            var outputFile: File? = null
            var publicationFile: File? = null
            var published = false
            try {
                downloadSlots.withPermit {
                    val previousDownload = getDownloadedUri(appContext, song)
                    if (shouldSkipDownload(previousDownload?.toString(), replaceExisting)) {
                        com.lumen.audio.ui.SnackbarController.showMessage("Already downloaded: $cleanTitleStr")
                        return@withPermit
                    }
                    // Initialize/Update download notification
                    updateNotification(appContext, cleanTitleStr, 0, notificationId)

                    suspend fun onlineYouTubeStream(): StreamData? {
                        if (!networkDownloadAllowed(appContext)) return null
                        val result = YouTubeMusic.getDownloadStream(videoId)
                        return if (networkDownloadAllowed(appContext)) result.getOrThrow() else null
                    }
                    val destination = AudioFileManager.createOutputFile(appContext, "download.m4a", folder)
                    // A cancelled callback must never write into or delete a retry's file.
                    val targetFile = File.createTempFile("download-", ".part", destination.parentFile)
                    outputFile = targetFile

                    var lastProgressUpdate = 0L
                    val onProgress: (Int) -> Unit = { progress ->
                        val now = System.nanoTime()
                        if (owner.isActive && activeJobs[videoId] === owner && now - lastProgressUpdate >= TimeUnit.MILLISECONDS.toNanos(150)) {
                            lastProgressUpdate = now
                            _downloadProgress.update { it + (videoId to progress) }
                            updateNotification(appContext, cleanTitleStr, progress, notificationId)
                        }
                    }

                    // Fast path: if ExoPlayer already cached this exact audio representation during playback,
                    // copy it directly from local flash cache in milliseconds with zero network bytes.
                    suspend fun transfer(networkStream: StreamData?, priorStream: StreamData?): StreamData {
                        val candidate = networkStream ?: priorStream ?: YouTubeMusic.cachedDownloadStream(videoId)
                            ?: throw IOException(NETWORK_REQUIRED)
                        if (copyFromPlaybackCache(appContext, videoId, candidate, targetFile, onProgress)) return candidate
                        if (networkStream == null || !networkDownloadAllowed(appContext)) {
                            val cached = YouTubeMusic.cachedDownloadStream(videoId)
                            if (cached != null && cached != candidate &&
                                copyFromPlaybackCache(appContext, videoId, cached, targetFile, onProgress)) return cached
                            throw IOException(NETWORK_REQUIRED)
                        }
                        SharedHttpClients.downloads.awaitParallelAudioDownload(
                            url = networkStream.url,
                            userAgent = DOWNLOAD_USER_AGENT,
                            target = targetFile,
                            expectedBytes = networkStream.contentLength,
                            extraHeaders = InnerTubeXResolver.headersFor(networkStream.url).orEmpty(),
                            onProgress = onProgress
                        )
                        return networkStream
                    }
                    // Start artwork only after the network policy permits this transfer.
                    val artworkDeferred = async(Dispatchers.IO) {
                        try {
                            if (!networkDownloadAllowed(appContext) && song.videoId != null) return@async null
                            withTimeoutOrNull(5_000L) {
                                LocalArtwork.loadBitmap(appContext, song.getArtworkModel(), 512)?.let { original ->
                                    val size = minOf(original.width, original.height)
                                    val cropped = Bitmap.createBitmap(
                                        original,
                                        (original.width - size) / 2,
                                        (original.height - size) / 2,
                                        size,
                                        size
                                    )
                                    try {
                                        ByteArrayOutputStream().use { bytes ->
                                            cropped.compress(Bitmap.CompressFormat.JPEG, 95, bytes)
                                            bytes.toByteArray()
                                        }
                                    } finally {
                                        if (cropped !== original) cropped.recycle()
                                    }
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Log.d(TAG, "Download artwork unavailable: ${error.message}")
                            null
                        }
                    }

                    suspend fun ordinaryTransfer(): StreamData {
                        val initial = onlineYouTubeStream()
                        return try {
                            transfer(initial, null)
                        } catch (error: InnerTubeHttpException) {
                            if (initial == null || error.statusCode !in listOf(401, 403, 410)) throw error
                            if (networkDownloadAllowed(appContext)) {
                                InnerTubeXResolver.onRefused(initial.url)
                                YouTubeMusic.invalidateStream(videoId)
                            }
                            transfer(onlineYouTubeStream(), initial)
                        }
                    }
                    val stream = if (format == DownloadFormat.FLAC) DownloadTransfer.losslessTransfer(
                        resolve = {
                            if (networkDownloadAllowed(appContext)) {
                                HiFiStreams.resolve(appContext, song, forLosslessDownload = true)
                                    ?.takeIf { networkDownloadAllowed(appContext) }
                            } else null
                        },
                        transfer = { candidate -> transfer(candidate, null) },
                        reject = { candidate -> HiFiStreams.rejectIfResolved(candidate.url) },
                        fallback = { ordinaryTransfer() }
                    ) else ordinaryTransfer()
                    currentCoroutineContext().ensureActive()
                    val publication = DownloadTransfer.publication(
                        format, stream.mimeType, PlaybackQolPreferences(appContext).downloadAudioQuality,
                        verifiedFlac = format == DownloadFormat.FLAC && isNativeFlac(targetFile)
                    )
                    val metadata = LocalTrackMetadata(tagTitle, downloadArtist(),
                        song.albumName?.takeIf { it.isNotBlank() } ?: tagTitle?.let(::cleanAlbum))
                    val finalName = filename(metadata.artist, publication.extension)
                    val intended = AudioFileManager.createOutputFile(appContext, finalName, folder)
                    val audioFile = if (intended.exists()) {
                        // Legacy downloads can still be the active library copy until the new URI commits.
                        File(intended.parentFile, intended.nameWithoutExtension + " (" + System.nanoTime() + ")." + publication.extension)
                    } else intended
                    publicationFile = audioFile
                    if (publication.convert) {
                        remuxToAudio(targetFile, audioFile, stream.mimeType, publication.format, publication.quality)
                    } else if (!targetFile.renameTo(audioFile)) throw IOException("Could not save downloaded audio")

                    val artworkBytes = artworkDeferred.await()
                    currentCoroutineContext().ensureActive()

                    // Tag containers supported by jaudiotagger; unsupported containers still keep valid audio.
                    try {
                        val lyrics = try {
                            LyricsFetchManager.getInstance(appContext).lyricsForDownload(song.title, metadata.artist.orEmpty(), metadata.album, song.duration, videoId, networkDownloadAllowed(appContext))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Log.d(TAG, "No lyrics available for download", error)
                            null
                        }
                        LocalAudioTagWriter.write(audioFile, metadata.title, metadata.artist, metadata.album, artworkBytes, "image/jpeg", lyrics)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        if (publication.format == DownloadFormat.FLAC || publication.format == DownloadFormat.MP3) {
                            throw IOException("Unable to tag downloaded audio", e)
                        }
                        Log.e(TAG, "Failed to write tags to file", e)
                    }

                    currentCoroutineContext().ensureActive()
                    val localUri = if (configuredTree != null) {
                        DownloadDestination.publish(appContext.contentResolver, configuredTree, playlistTitle?.let { folder.substringAfterLast('/') }, audioFile)
                    } else AudioFileManager.publishFile(appContext, audioFile, folder, metadata)
                    publishDownloadReplacement(
                        videoId = videoId,
                        newUri = localUri.toString(),
                        previousUri = previousDownload?.toString(),
                        writeMapping = { id, uri ->
                            DownloadedSongPreferences(appContext.getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE))
                                .write(id, uri)
                        },
                        deletePrevious = { oldUri ->
                            try {
                                val uri = Uri.parse(oldUri)
                                when (uri.scheme) {
                                    "file" -> uri.path?.let(::File)?.delete()
                                    "content" -> appContext.contentResolver.delete(uri, null, null)
                                }
                            } catch (error: Exception) {
                                Log.d(TAG, "Could not remove replaced download: ${error.message}")
                            }
                        }
                    )
                    published = true

                    // Show completion status
                    showFinishedNotification(appContext, cleanTitleStr + " · " + publication.label, ArtistCredit.display(metadata.artist), notificationId)

                    withContext(Dispatchers.Main) {
                        com.lumen.audio.ui.SnackbarController.showMessage(
                            "Downloaded $cleanTitleStr · " + publication.label,
                            iconResId = R.drawable.ic_downloaded
                        )
                    }
                }

            } catch (e: CancellationException) {
                if (activeJobs[videoId] === owner) cancelNotification(appContext, notificationId)
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Download failed for ${song.title}", e)
                cancelNotification(appContext, notificationId)
                withContext(Dispatchers.Main) {
                    com.lumen.audio.ui.SnackbarController.showMessage("Download failed: ${e.message}")
                }
            } finally {
                if (!published || configuredTree != null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) publicationFile?.delete()
                if (outputFile != publicationFile) outputFile?.delete()
            }
        }
        synchronized(_downloadProgress) {
            activeJobs[videoId] = job
            pausedRequests[videoId] = PausedDownloadRequest(song, format, playlistTitle, replaceExisting)
            job.invokeOnCompletion {
                synchronized(_downloadProgress) {
                    if (activeJobs.remove(videoId, job)) {
                        pausedRequests.remove(videoId)
                        _downloadProgress.update { it - videoId }
                    }
                }
            }
            job.start()
        }
    }

    internal fun isNativeFlac(file: File): Boolean {
        FfmpegRuntime.prepare()
        val info = FFprobeKit.getMediaInformation(file.absolutePath).mediaInformation ?: return false
        return info.format == "flac" && info.streams?.firstOrNull { it.type == "audio" }?.codec == "flac"
    }

    internal fun shouldSkipDownload(existingUri: String?, replaceExisting: Boolean): Boolean =
        existingUri != null && !replaceExisting

    /** Point playback at the completed replacement before best-effort cleanup of the prior file. */
    internal fun publishDownloadReplacement(
        videoId: String,
        newUri: String,
        previousUri: String?,
        writeMapping: (String, String) -> Unit,
        deletePrevious: (String) -> Unit
    ) {
        writeMapping(videoId, newUri)
        if (previousUri != null && previousUri != newUri) runCatching { deletePrevious(previousUri) }
    }

    private fun networkDownloadAllowed(context: Context): Boolean {
        val preferences = PlaybackQolPreferences(context)
        if (preferences.offlineOnlyMode) return false
        if (!preferences.wifiOnlyDownload) return true
        return try {
            val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                ?: return false
            val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
            capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) && !connectivity.isActiveNetworkMetered
        } catch (_: SecurityException) { false }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private suspend fun copyFromPlaybackCache(
        context: Context,
        videoId: String,
        stream: com.lumen.audio.data.innertube.StreamData,
        target: File,
        onProgress: (Int) -> Unit
    ): Boolean {
        val totalLength = stream.contentLength?.takeIf { it > 0L } ?: return false
        val cacheKey = ResolvedStream.from(videoId, stream).cacheKey ?: return false
        return try {
            val cache = AudioPlaybackService.getCache(context)
            if (!cache.isCached(cacheKey, 0L, totalLength)) return false
            val dataSource = CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(null)
                .createDataSource()
            val spec = DataSpec.Builder()
                .setUri(Uri.parse(stream.url))
                .setKey(cacheKey)
                .setPosition(0L)
                .setLength(totalLength)
                .build()
            var copied = 0L
            try {
                dataSource.open(spec)
                val buffer = ByteArray(128 * 1024)
                target.outputStream().use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = dataSource.read(buffer, 0, buffer.size)
                        if (n == androidx.media3.common.C.RESULT_END_OF_INPUT || n <= 0) break
                        out.write(buffer, 0, n)
                        copied += n
                    }
                }
            } finally {
                try { dataSource.close() } catch (_: Exception) { }
            }
            if (copied == totalLength) {
                onProgress(99)
                Log.d(TAG, "Instant cache-hit download for $videoId ($copied bytes)")
                true
            } else {
                target.delete()
                false
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            target.delete()
            Log.d(TAG, "Playback cache copy skipped for $videoId: ${e.message}")
            false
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

    private fun updateNotification(context: Context, title: String, progress: Int, notificationId: Int) {
        createNotificationChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.lumen.audio.R.drawable.ic_music_note)
            .setContentTitle("Downloading Track")
            .setContentText("$title ($progress%)")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, false)

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, builder.build())
    }

    private fun showFinishedNotification(context: Context, title: String, artist: String, notificationId: Int) {
        createNotificationChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.lumen.audio.R.drawable.ic_music_note)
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

    fun isSongDownloaded(context: Context, song: SongItem): Boolean {
        if (song.videoId.isNullOrEmpty()) return true
        return getDownloadedUri(context, song) != null
    }

    /** Only this remux session is cancelled. Playback can run a separate FFmpeg session. */
    internal suspend fun remuxWebmToOgg(source: File, output: File) = remuxToAudio(source, output, "audio/webm")

    internal suspend fun remuxToAudio(source: File, output: File, mimeType: String, format: DownloadFormat = DownloadFormat.ORIGINAL, quality: String = "High") {
        require(source != output) { "Remux requires a separate output file" }
        // A cancelled native callback may finish after a retry starts. Give each session its own file.
        val remuxFile = File.createTempFile("download-remux-", ".${format.extension ?: DownloadTransfer.publicationExtensionFor(mimeType)}", output.parentFile)
        try {
            val completed = withTimeoutOrNull(if (format == DownloadFormat.ORIGINAL) 60_000L else 600_000L) {
                suspendCancellableCoroutine<Unit> { continuation ->
                    val running = AtomicReference<FFmpegSession?>()
                    continuation.invokeOnCancellation {
                        running.get()?.let { FFmpegKit.cancel(it.sessionId) }
                    }
                    FfmpegRuntime.prepare()
                    val session = FFmpegKit.executeWithArgumentsAsync(
                        format.encodeArguments(source.absolutePath, remuxFile.absolutePath, mimeType, quality)
                    ) { result ->
                        if (!continuation.isActive) {
                            remuxFile.delete()
                        } else if (ReturnCode.isSuccess(result.returnCode) && remuxFile.isFile && remuxFile.length() > 0) {
                            continuation.resumeWith(Result.success(Unit))
                        } else {
                            continuation.resumeWith(Result.failure(IOException("Could not prepare downloaded audio")))
                        }
                    }
                    running.set(session)
                    if (!continuation.isActive) FFmpegKit.cancel(session.sessionId)
                }
                true
            }
            if (completed == null) throw IOException("Download preparation timed out. Try again.")
            currentCoroutineContext().ensureActive()
            if (output.exists() && !output.delete()) throw IOException("Could not replace prepared audio")
            if (!remuxFile.renameTo(output)) throw IOException("Could not save prepared audio")
        } catch (error: Throwable) {
            output.delete()
            throw error
        } finally {
            remuxFile.delete()
        }
    }

    /** Discovery never runs on a playback lookup. The marker and all recovered IDs commit together. */
    fun initialize(context: Context) {
        if (!migrationStarted.compareAndSet(false, true)) return
        val app = context.applicationContext
        scope.launch {
            try {
                val store = DownloadedSongPreferences(app.getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE))
                val index = DownloadedSongIndex(store) { isReadableDownload(app, it) }
                downloadIndex = index
                index.migrateOnce { discoverLegacyDownloads(app) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // A denied permission or unavailable volume can be retried on the next process start.
                Log.d(TAG, "Legacy download migration unavailable: ${error.message}")
            }
        }
    }

    /** Constant-time video-ID lookup; only saved URIs require an existence check. Call on I/O. */
    fun getDownloadedUri(context: Context, videoId: String): Uri? {
        initialize(context)
        val index = downloadIndex
        if (index != null) return index.lookup(videoId)?.let(Uri::parse)
        val prefs = context.getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(videoId, null) ?: return null
        if (isReadableDownload(context, saved)) return Uri.parse(saved)
        DownloadedSongPreferences(prefs).write(videoId, null)
        return null
    }

    fun getDownloadedUri(context: Context, song: SongItem): Uri? {
        val videoId = song.videoId?.takeIf { it.isNotBlank() } ?: return null
        initialize(context)
        val index = downloadIndex ?: return getDownloadedUri(context, videoId)
        return index.lookup(videoId) {
            DownloadFileNames.legacyNames(song.title, song.artist, videoId)
        }?.let(Uri::parse)
    }

    private fun isReadableDownload(context: Context, saved: String): Boolean {
        val uri = Uri.parse(saved)
        try {
            if (uri.scheme == "file") {
                val file = uri.path?.let(::File)
                return file?.isFile == true && file.length() > 0
            }
            if (uri.scheme == "content") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { return it.statSize != 0L }
            }
        } catch (_: Exception) { }
        return false
    }

    internal fun listDownloadedFiles(context: Context): List<LegacyDownload> {
        val scanned = discoverLegacyDownloads(context).toMutableList()
        val known = scanned.mapTo(hashSetOf()) { it.uri }
        val preferences = context.getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE)
        val projection = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE)
        for ((id, value) in preferences.all) {
            if (id.startsWith("__") || value !is String || !known.add(value)) continue
            val uri = Uri.parse(value)
            if (!android.provider.DocumentsContract.isDocumentUri(context, uri)) continue
            try {
                context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) scanned.add(LegacyDownload(cursor.getString(0), value, cursor.getLong(1).coerceAtLeast(0)))
                }
            } catch (error: SecurityException) { Log.d(TAG, "Download folder permission changed") }
            catch (error: java.io.FileNotFoundException) { Log.d(TAG, "Download was removed") }
        }
        return scanned
    }

    private fun discoverLegacyDownloads(context: Context): List<LegacyDownload> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return listOf("Lumen", "SpatialFlow").flatMap { folderName ->
                val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), folderName)
                if (!directory.exists()) emptyList()
                else directory.walkTopDown().onFail { _, error -> throw error }
                    .filter { it.isFile && DownloadFileNames.isAudio(it.name) && it.length() > 0 }
                    .sortedByDescending { it.lastModified() }
                    .map { LegacyDownload(it.name, Uri.fromFile(it).toString(), it.length()) }.toList()
            }
        }
        val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.SIZE)
        val selection = "${MediaStore.Audio.Media.SIZE} > 0 AND (${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?)" +
            " AND ${MediaStore.Audio.Media.IS_PENDING} = 0"
        val folders = listOf(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC,
            MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS)
        return buildList {
            for ((collection, folder) in folders) {
                context.contentResolver.query(collection, projection, selection,
                    arrayOf("$folder/Lumen/%", "$folder/SpatialFlow/%"), "${MediaStore.Audio.Media.DATE_ADDED} DESC")?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val filename = cursor.getString(1)
                        if (DownloadFileNames.isAudio(filename)) add(LegacyDownload(filename, ContentUris.withAppendedId(collection, cursor.getLong(0)).toString(), cursor.getLong(2)))
                    }
                } ?: throw IOException("Download collection unavailable")
            }
        }
    }
}
