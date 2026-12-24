package com.lumen.audio.util

import android.appwidget.AppWidgetManager
import android.content.Context
import com.lumen.audio.model.ArtistCredit
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.util.LruCache
import android.widget.RemoteViews
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateMapOf
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.Fetcher
import coil.fetch.DrawableResult
import coil.imageLoader
import coil.key.Keyer
import coil.request.ImageRequest
import coil.request.Options
import coil.request.SuccessResult
import coil.size.Dimension
import com.lumen.audio.R
import com.lumen.audio.LumenApplication
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.widget.LumenWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** Album IDs identify an album, not an individual file's embedded cover. */
@Immutable
data class LocalArtworkSource(
    val uri: Uri,
    val filePath: String?,
    val version: Long,
    val revision: Long
) {
    val cacheKey: String = "local-art-v1:$uri:$filePath:$version:$revision"
}

/** All local covers use the same per-file source, irrespective of the UI displaying them. */
object LocalArtwork {
    internal val DISK_BUCKETS = intArrayOf(256, 512, 1024)

    // Reads are observable by Compose; ordinary row reads do not allocate a state per song.
    private val revisions = mutableStateMapOf<String, Long>()
    internal data class PictureLookup(val bytes: ByteArray?, val authoritative: Boolean)
    private data class Picture(
        val bytes: ByteArray?, val authoritative: Boolean, val storedAt: Long = SystemClock.elapsedRealtime()
    )
    private val pictures = object : LruCache<String, Picture>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Picture): Int = (value.bytes?.size ?: 0) + key.length * 2 + 128
    }
    private val sourceLocks = Array(32) { Mutex() }
    private val extractionSlots = Semaphore(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
    private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val widgetJobs = mutableMapOf<Pair<Int, Int>, Job>()
    @Volatile private var negativeCache: LocalArtworkNegativeCache? = null
    private val negativeCacheLock = Any()
    @Volatile private var negativeFlushJob: Job? = null

    internal fun diskBucketFor(maxDimPx: Int): Int = LocalArtworkDiskBuckets.bucketFor(maxDimPx)

    internal fun diskCacheKey(cacheKey: String, bucket: Int): String = LocalArtworkDiskBuckets.cacheKey(cacheKey, bucket)

    private fun negativeCacheFor(context: Context): LocalArtworkNegativeCache {
        negativeCache?.let { return it }
        return synchronized(negativeCacheLock) {
            negativeCache ?: LocalArtworkNegativeCache(
                File(context.applicationContext.cacheDir, "image_cache/local_art_negative_v1.txt")
            ).also { negativeCache = it }
        }
    }

    private fun scheduleNegativeFlush(cache: LocalArtworkNegativeCache) {
        negativeFlushJob?.cancel()
        negativeFlushJob = ioScope.launch {
            delay(350L)
            cache.flush()
        }
    }

    internal fun isKnownMissing(context: Context, cacheKey: String): Boolean =
        negativeCacheFor(context).contains(cacheKey)

    internal fun markMissing(context: Context, cacheKey: String) {
        val cache = negativeCacheFor(context)
        if (cache.markMissing(cacheKey)) {
            scheduleNegativeFlush(cache)
        }
    }

    fun clearCaches(context: Context) {
        pictures.evictAll()
        negativeFlushJob?.cancel()
        negativeCacheFor(context).clear()
    }

    fun revision(uri: Uri): Long = revisions[uri.toString()] ?: 0L

    @MainThread
    @JvmStatic
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun invalidate(song: SongItem) {
        val uri = song.contentUri.toString()
        val prefix = "local-art-v1:$uri:"
        val sourceKeys = pictures.snapshot().keys.filterTo(mutableSetOf()) { it.startsWith(prefix) }
        sourceKeys.add(song.getArtworkCacheKey())
        sourceKeys.forEach(pictures::remove)
        val app = LumenApplication.instance
        val loader = app.imageLoader
        loader.memoryCache?.let { cache ->
            cache.keys.filter { it.key.startsWith(prefix) }.forEach { sourceKeys.add(it.key); cache.remove(it) }
        }
        ioScope.launch {
            val neg = negativeCacheFor(app)
            if (neg.removeByPrefix(prefix)) neg.flush()
            val disk = loader.diskCache ?: return@launch
            for (key in sourceKeys) {
                disk.remove(key)
                for (bucket in DISK_BUCKETS) disk.remove(diskCacheKey(key, bucket))
            }
        }
        revisions[uri] = (revisions[uri] ?: 0L) + 1L
    }

    suspend fun embeddedPicture(context: Context, source: LocalArtworkSource): ByteArray? =
        embeddedPictureWithStatus(context, source).bytes

    internal suspend fun embeddedPictureWithStatus(context: Context, source: LocalArtworkSource): PictureLookup = withContext(Dispatchers.IO) {
        fun cached(): Picture? = pictures.get(source.cacheKey)?.takeIf {
            it.bytes != null || it.authoritative || SystemClock.elapsedRealtime() - it.storedAt < 5_000L
        }
        cached()?.let { return@withContext PictureLookup(it.bytes, it.authoritative) }
        val lock = sourceLocks[(source.cacheKey.hashCode() and Int.MAX_VALUE) % sourceLocks.size]
        lock.withLock {
            cached()?.let { return@withLock PictureLookup(it.bytes, it.authoritative) }
            extractionSlots.withPermit {
                coroutineContext.ensureActive()
                var authoritative = false
                val bytes = readEmbeddedPictureInternal(context, source) { authoritative = true }
                coroutineContext.ensureActive()
                if (source.revision == revision(source.uri)) pictures.put(source.cacheKey, Picture(bytes, authoritative))
                PictureLookup(bytes, authoritative)
            }
        }
    }

    @WorkerThread
    internal fun readEmbeddedPicture(context: Context, source: LocalArtworkSource): ByteArray? =
        readEmbeddedPictureInternal(context, source) { }

    private fun readEmbeddedPictureInternal(
        context: Context, source: LocalArtworkSource, onReadable: () -> Unit
    ): ByteArray? {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Local artwork must be extracted off the main thread" }
        fun retrieve(setSource: (MediaMetadataRetriever) -> Unit): ByteArray? {
            val retriever = MediaMetadataRetriever()
            try {
                setSource(retriever)
                return retriever.embeddedPicture.also { onReadable() }
            } finally {
                retriever.release()
            }
        }
        val path = source.filePath?.takeUnless { it.startsWith("http://") || it.startsWith("https://") }
        val isOggOrFlacExt = path != null && (
            path.endsWith(".ogg", ignoreCase = true) ||
                path.endsWith(".opus", ignoreCase = true) ||
                path.endsWith(".flac", ignoreCase = true) ||
                path.endsWith(".oga", ignoreCase = true)
            )
        var uriReadable = false

        // Fast path for FLAC/OGG/Opus: parse container headers directly in a single stream open
        // without spawning native MediaMetadataRetriever (which also misses Vorbis METADATA_BLOCK_PICTURE).
        if (isOggOrFlacExt) {
            try {
                context.contentResolver.openInputStream(source.uri)?.use { stream ->
                    uriReadable = true
                    onReadable()
                    val headerResult = EmbeddedArtworkReader.readWithStatus(stream)
                    if (headerResult.recognizedContainer) return headerResult.bytes
                }
            } catch (_: Exception) {
            }
        }

        try {
            context.contentResolver.openFileDescriptor(source.uri, "r")?.use { descriptor ->
                uriReadable = true
                retrieve { it.setDataSource(descriptor.fileDescriptor) }?.let { return it }
            }
        } catch (_: Exception) {
            // Old playlist entries can retain a valid path after their MediaStore ID disappears.
        }

        // Unknown-extension content URIs may still be Ogg/Opus/FLAC containers.
        if (path == null) {
            try {
                context.contentResolver.openInputStream(source.uri)?.use { stream ->
                    uriReadable = true
                    onReadable()
                    EmbeddedArtworkReader.read(stream)?.let { return it }
                }
            } catch (_: Exception) {
            }
        }

        // Only fall back to direct File access if the ContentResolver URI could not be opened.
        if (uriReadable || path == null) return null
        return try {
            val file = File(path)
            if (!file.isFile) null else {
                if (isOggOrFlacExt) {
                    val headerResult = file.inputStream().use(EmbeddedArtworkReader::readWithStatus)
                    onReadable()
                    if (headerResult.recognizedContainer) return headerResult.bytes
                }
                retrieve { it.setDataSource(file.absolutePath) }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun loadBitmap(context: Context, model: Any?, size: Int): Bitmap? = withContext(Dispatchers.IO) {
        if (model == null) return@withContext null
        try {
            val result = context.imageLoader.execute(
                ImageRequest.Builder(context).data(model).size(size.coerceAtLeast(1))
                    .allowHardware(false).build()
            )
            ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** A narrow partial update cannot restore an old widget title or transport state. */
    @JvmStatic
    fun loadIntoWidget(
        context: Context, song: SongItem?, views: RemoteViews, widgetId: Int,
        imageViewId: Int, size: Int, blurred: Boolean
    ) {
        val target = widgetId to imageViewId
        widgetJobs.remove(target)?.cancel()
        views.setImageViewResource(imageViewId, R.drawable.default_album_art)
        if (song == null) return
        val model = song.getArtworkModel()
        val app = context.applicationContext
        widgetJobs[target] = widgetScope.launch {
            try {
                var bitmap = loadBitmap(app, model, size) ?: return@launch
                if (blurred) bitmap = withContext(Dispatchers.Default) { LumenWidgetProvider.blur(bitmap) }
                ensureActive()
                val patch = RemoteViews(app.packageName, views.layoutId)
                patch.setImageViewBitmap(imageViewId, bitmap)
                AppWidgetManager.getInstance(app).partiallyUpdateAppWidget(widgetId, patch)
            } finally {
                if (widgetJobs[target] === coroutineContext[Job]) widgetJobs.remove(target)
            }
        }
    }
}

class LocalArtworkKeyer : Keyer<LocalArtworkSource> {
    override fun key(data: LocalArtworkSource, options: Options): String = data.cacheKey
}

@OptIn(coil.annotation.ExperimentalCoilApi::class)
class LocalArtworkFetcher(
    private val data: LocalArtworkSource,
    private val options: Options,
    private val imageLoader: ImageLoader
) : Fetcher {
    override suspend fun fetch(): DrawableResult = withContext(Dispatchers.IO) {
        val targetWidth = (options.size.width as? Dimension.Pixels)?.px ?: 1024
        val targetHeight = (options.size.height as? Dimension.Pixels)?.px ?: 1024
        val maxDim = maxOf(targetWidth, targetHeight).coerceIn(1, 2048)
        val bucket = LocalArtwork.diskBucketFor(maxDim)
        val diskKey = LocalArtwork.diskCacheKey(data.cacheKey, bucket)
        val preferredConfig = if (
            options.config == Bitmap.Config.RGB_565 ||
            (options.allowRgb565 && options.config != Bitmap.Config.ARGB_8888)
        ) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888

        // 1. Fast negative-hit bypass: skip file opens & MediaStore IPC for known-artless files.
        if (LocalArtwork.isKnownMissing(options.context, data.cacheKey)) {
            throw IOException("Cached: audio file has no embedded artwork")
        }

        // 2. Coil DiskCache hit: decode pre-scaled thumbnail directly without touching audio files.
        val diskCache = imageLoader.diskCache
        if (diskCache != null && options.diskCachePolicy.readEnabled) {
            try {
                diskCache.openSnapshot(diskKey)?.use { snapshot ->
                    val cachedBitmap = decodeFileScaled(snapshot.data.toFile(), targetWidth, targetHeight, preferredConfig)
                    if (cachedBitmap != null) {
                        return@withContext DrawableResult(
                            BitmapDrawable(options.context.resources, cachedBitmap),
                            isSampled = true,
                            dataSource = DataSource.DISK
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }

        // 3. Extract embedded artwork from container headers / MediaMetadataRetriever.
        val lookup = LocalArtwork.embeddedPictureWithStatus(options.context, data)
        val bytes = lookup.bytes
        if (bytes == null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && data.uri.authority == MediaStore.AUTHORITY) {
                // MediaProvider sometimes serves album thumbnails even for a track URI.
                // An unknown or directory-derived album must keep the per-track placeholder.
                val resolver = options.context.contentResolver
                val albumAndArtist = arrayOf(MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ARTIST)
                val albumIsKnown = resolver.query(data.uri, albumAndArtist, null, null, null)?.use {
                    it.moveToFirst() && (0..1).all { column ->
                        val value = ArtistCredit.known(it.getString(column))
                        value != null && value.lowercase(java.util.Locale.ROOT) !in GENERIC_TAGS
                    }
                } == true
                if (albumIsKnown) {
                    val bitmap = try {
                        resolver.loadThumbnail(data.uri, Size(bucket, bucket), null)
                    } catch (_: Exception) {
                        null
                    }
                    if (bitmap != null) {
                        if (diskCache != null && options.diskCachePolicy.writeEnabled) {
                            writeThumbnailToDiskCache(diskCache, diskKey, bitmap)
                        }
                        return@withContext DrawableResult(
                            BitmapDrawable(options.context.resources, bitmap),
                            isSampled = true,
                            dataSource = DataSource.DISK
                        )
                    }
                }
            }
            if (lookup.authoritative) {
                LocalArtwork.markMissing(options.context, data.cacheKey)
            }
            throw IOException("This audio file has no embedded artwork")
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Invalid embedded artwork")
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetWidth &&
            bounds.outHeight / (sample * 2) >= targetHeight && sample <= (1 shl 28)
        ) sample *= 2
        coroutineContext.ensureActive()
        val decoding = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = preferredConfig
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decoding)
            ?: throw IOException("Invalid embedded artwork")
        val finalBitmap = scaleToFit(decoded, bucket)
        if (diskCache != null && options.diskCachePolicy.writeEnabled) {
            writeThumbnailToDiskCache(diskCache, diskKey, finalBitmap)
        }
        DrawableResult(
            BitmapDrawable(options.context.resources, finalBitmap),
            isSampled = sample > 1 || finalBitmap !== decoded,
            dataSource = DataSource.DISK
        )
    }

    private fun decodeFileScaled(file: File, targetW: Int, targetH: Int, config: Bitmap.Config): Bitmap? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetW &&
            bounds.outHeight / (sample * 2) >= targetH && sample <= (1 shl 28)
        ) sample *= 2
        val decoding = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = config
        }
        return BitmapFactory.decodeFile(file.absolutePath, decoding)
    }

    private fun scaleToFit(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= maxEdge || maxEdge <= 0) return bitmap
        val scale = maxEdge.toFloat() / largest.toFloat()
        val scaledW = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val scaledH = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, scaledW, scaledH, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    private fun writeThumbnailToDiskCache(diskCache: coil.disk.DiskCache, key: String, bitmap: Bitmap) {
        val editor = diskCache.openEditor(key) ?: return
        var committed = false
        try {
            val format = if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val quality = if (format == Bitmap.CompressFormat.JPEG) 88 else 100
            FileOutputStream(editor.data.toFile()).use { out ->
                if (!bitmap.compress(format, quality, out)) return
            }
            editor.commit()
            committed = true
        } catch (_: Exception) {
        } finally {
            if (!committed) {
                try { editor.abort() } catch (_: Exception) {}
            }
        }
    }

    private companion object {
        val GENERIC_TAGS = setOf(
            "unknown album", "various artists",
            "download", "downloads", "music", "audio", "internal storage", "sd card", "telegram", "whatsapp audio", "media"
        )
    }

    class Factory : Fetcher.Factory<LocalArtworkSource> {
        override fun create(data: LocalArtworkSource, options: Options, imageLoader: ImageLoader): Fetcher =
            LocalArtworkFetcher(data, options, imageLoader)
    }
}
