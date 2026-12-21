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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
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
    // Reads are observable by Compose; ordinary row reads do not allocate a state per song.
    private val revisions = mutableStateMapOf<String, Long>()
    private data class Picture(
        val bytes: ByteArray?, val authoritative: Boolean, val storedAt: Long = SystemClock.elapsedRealtime()
    )
    private val pictures = object : LruCache<String, Picture>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Picture): Int = (value.bytes?.size ?: 0) + key.length * 2 + 128
    }
    private val sourceLocks = Array(32) { Mutex() }
    private val extractionSlots = Semaphore(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
    private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val widgetJobs = mutableMapOf<Pair<Int, Int>, Job>()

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
        val loader = LumenApplication.instance.imageLoader
        loader.memoryCache?.let { cache ->
            cache.keys.filter { it.key.startsWith(prefix) }.forEach { sourceKeys.add(it.key); cache.remove(it) }
        }
        // This fetcher stores no embedded bytes on disk. Also remove known prior entries if present.
        widgetScope.launch(Dispatchers.IO) {
            sourceKeys.forEach { loader.diskCache?.remove(it) }
        }
        revisions[uri] = (revisions[uri] ?: 0L) + 1L
    }

    suspend fun embeddedPicture(context: Context, source: LocalArtworkSource): ByteArray? = withContext(Dispatchers.IO) {
        fun cached(): Picture? = pictures.get(source.cacheKey)?.takeIf {
            it.bytes != null || it.authoritative || SystemClock.elapsedRealtime() - it.storedAt < 5_000L
        }
        cached()?.let { return@withContext it.bytes }
        val lock = sourceLocks[(source.cacheKey.hashCode() and Int.MAX_VALUE) % sourceLocks.size]
        lock.withLock {
            cached()?.let { return@withLock it.bytes }
            extractionSlots.withPermit {
                coroutineContext.ensureActive()
                var authoritative = false
                val bytes = readEmbeddedPictureInternal(context, source) { authoritative = true }
                coroutineContext.ensureActive()
                if (source.revision == revision(source.uri)) pictures.put(source.cacheKey, Picture(bytes, authoritative))
                bytes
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
        var uriReadable = false
        try {
            context.contentResolver.openFileDescriptor(source.uri, "r")?.use { descriptor ->
                uriReadable = true
                retrieve { it.setDataSource(descriptor.fileDescriptor) }?.let { return it }
            }
        } catch (_: Exception) {
            // Old playlist entries can retain a valid path after their MediaStore ID disappears.
        }
        val path = source.filePath?.takeUnless { it.startsWith("http://") || it.startsWith("https://") }
        val maybeContainerWithVorbisArt = path == null ||
            path.endsWith(".ogg", ignoreCase = true) ||
            path.endsWith(".opus", ignoreCase = true) ||
            path.endsWith(".flac", ignoreCase = true) ||
            path.endsWith(".oga", ignoreCase = true)
        // Some Android versions omit Vorbis/Opus METADATA_BLOCK_PICTURE. Parse only headers.
        if (maybeContainerWithVorbisArt) {
            try {
                context.contentResolver.openInputStream(source.uri)?.use {
                    uriReadable = true
                    EmbeddedArtworkReader.read(it)?.let { picture -> return picture }
                }
            } catch (_: Exception) { }
        }
        // Only fall back to direct File access if the ContentResolver URI could not be opened.
        if (uriReadable || path == null) return null
        return try {
            val file = File(path)
            if (!file.isFile) null else {
                val native = retrieve { it.setDataSource(file.absolutePath) }
                native ?: if (maybeContainerWithVorbisArt) {
                    file.inputStream().use(EmbeddedArtworkReader::read)
                } else {
                    null
                }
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

class LocalArtworkFetcher(private val data: LocalArtworkSource, private val options: Options) : Fetcher {
    override suspend fun fetch(): DrawableResult = withContext(Dispatchers.IO) {
        val targetWidth = (options.size.width as? Dimension.Pixels)?.px ?: 2048
        val targetHeight = (options.size.height as? Dimension.Pixels)?.px ?: 2048
        val bytes = LocalArtwork.embeddedPicture(options.context, data)
        if (bytes == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && data.uri.authority == MediaStore.AUTHORITY) {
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
                val bitmap = resolver.loadThumbnail(data.uri, Size(targetWidth.coerceIn(1, 2048), targetHeight.coerceIn(1, 2048)), null)
                return@withContext DrawableResult(BitmapDrawable(options.context.resources, bitmap), true, DataSource.DISK)
            }
        }
        bytes
            ?: throw IOException("This audio file has no embedded artwork")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Invalid embedded artwork")
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetWidth &&
            bounds.outHeight / (sample * 2) >= targetHeight && sample <= (1 shl 28)) sample *= 2
        coroutineContext.ensureActive()
        val decoding = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decoding)
            ?: throw IOException("Invalid embedded artwork")
        DrawableResult(BitmapDrawable(options.context.resources, bitmap), sample > 1, DataSource.DISK)
    }

    private companion object {
        val GENERIC_TAGS = setOf("unknown album", "various artists",
            "download", "downloads", "music", "audio", "internal storage", "sd card", "telegram", "whatsapp audio", "media")
    }

    class Factory : Fetcher.Factory<LocalArtworkSource> {
        override fun create(data: LocalArtworkSource, options: Options, imageLoader: ImageLoader): Fetcher =
            LocalArtworkFetcher(data, options)
    }
}
