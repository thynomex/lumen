package com.codetrio.spatialflow.service

import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import com.codetrio.spatialflow.data.innertube.ChunkedRangeDataSource
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import okio.ByteString.Companion.encodeUtf8

/** Shared by the normal player, the standby player, and one sequential read-ahead job. */
@Singleton
@OptIn(UnstableApi::class)
class SmartAudioCache @Inject constructor(
    private val cache: SimpleCache,
    private val factory: CacheDataSource.Factory
) : DataSource.Factory {
    private val offline = CacheDataSource.Factory().setCache(cache).setCacheWriteDataSinkFactory(null)
    private val readers = ConcurrentHashMap.newKeySet<PlaybackSource>()

    override fun createDataSource(): DataSource = PlaybackSource()

    // Only progressive resources are complete after one contiguous range. A playlist or a
    // manifest on its own can never be an offline copy of the audio it references.
    internal fun eligible(uri: Uri): Boolean {
        if (uri.scheme != "http" && uri.scheme != "https") return false
        val path = uri.path.orEmpty().lowercase()
        return !path.endsWith(".m3u8") && !path.endsWith(".mpd") &&
            !path.contains("/manifest/") && !path.endsWith(".ism")
    }

    private fun key(uri: Uri): String {
        // Only strip expiring URL parameters when the provider supplies an immutable
        // media identity, format, length and revision. Keep other CDN versions separate.
        val identity = if (ChunkedRangeDataSource.shouldUseChunkedRange(uri.host.orEmpty())) {
            val parts = listOf("id", "itag", "clen", "lmt").map { uri.getQueryParameter(it) }
            if (parts.all { !it.isNullOrBlank() }) "googlevideo:" + parts.joinToString("|") else uri.toString()
        } else uri.toString()
        return PREFIX + identity.encodeUtf8().sha256().hex()
    }

    /** IO only. Recheck every byte on lookup because LRU eviction can remove individual spans. */
    fun completeUri(videoId: String): Uri? {
        if (videoId.isBlank()) return null
        val match = cache.keys.asSequence().filter { it.startsWith(PREFIX) }.firstOrNull { key ->
            val metadata = cache.getContentMetadata(key)
            val length = ContentMetadata.getContentLength(metadata)
            metadata.get(TRACK, "") == videoId && length > 0 && cache.isCached(key, 0, length)
        } ?: return null
        return offlineUri(match)
    }

    fun completeUri(uri: Uri): Uri? {
        if (!eligible(uri)) return null
        val key = key(uri)
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return if (length > 0 && cache.isCached(key, 0, length)) offlineUri(key) else null
    }

    private fun offlineUri(key: String): Uri =
        Uri.Builder().scheme(SCHEME).authority("audio").appendPath(key).build()

    /** IO only. A foreground load gets priority over speculative network reads. */
    suspend fun fill(uri: Uri, videoId: String?, maxBytes: Long) {
        if (!eligible(uri) || maxBytes <= 0) return
        val key = key(uri)
        var total = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        if (total > maxBytes) return
        val buffer = ByteArray(64 * 1024)
        var pos = 0L
        var waits = 0
        val context = currentCoroutineContext()
        while (pos < maxBytes && (total < 0 || pos < total)) {
            context.ensureActive()
            val boundary = pos + WINDOW - pos % WINDOW
            val length = if (total > 0) minOf(boundary, total) - pos else C.LENGTH_UNSET.toLong()
            val span = cache.startReadWriteNonBlocking(key, pos, length)
            if (span?.isCached == true) {
                pos = span.position + span.length
                continue
            }
            if (span == null && waits++ < 40) {
                // A busy reader is already downloading this audio. When LoadControl
                // pauses partway through a window, commit its prefix before continuing.
                if (readers.none { it.commitIdleRange(key) }) delay(300L)
                total = ContentMetadata.getContentLength(cache.getContentMetadata(key))
                if (total > maxBytes) return
                continue
            }
            if (span != null) {
                cache.releaseHoleSpan(span)
                val spec = DataSpec.Builder().setUri(uri).setKey(key).setPosition(pos).setLength(length).build()
                val source = factory.createDataSource()
                runInterruptible {
                    try {
                        val opened = source.open(spec)
                        if (total < 0 && opened >= 0) total = pos + opened
                        if (total <= 0 || total > maxBytes) return@runInterruptible
                        // Non-range servers must stay on a single continuous connection.
                        val end = if (pos == 0L && length < 0 && !supportsRanges(uri, source)) total
                            else minOf(boundary, total)
                        var cursor = pos
                        while (cursor < end) {
                            context.ensureActive()
                            val count = source.read(buffer, 0, minOf(buffer.size.toLong(), end - cursor).toInt())
                            if (count == C.RESULT_END_OF_INPUT) throw EOFException("Short audio cache read")
                            cursor += count
                        }
                    } finally {
                        source.close()
                    }
                }
            }
            if (total <= 0 || total > maxBytes) return
            pos = boundary
        }
        // An active player can still hold one window. Record the identity, never a
        // permanent "complete" bit. Once the player closes that window it is reusable.
        if (!videoId.isNullOrBlank() && total > 0 && cache.getCachedBytes(key, 0, total) > 0 &&
            cache.getContentMetadata(key).get(TRACK, "") != videoId
        ) {
            cache.applyContentMetadataMutations(key, ContentMetadataMutations().set(TRACK, videoId))
        }
    }

    private fun supportsRanges(uri: Uri, source: DataSource): Boolean =
        ChunkedRangeDataSource.shouldUseChunkedRange(uri.host.orEmpty()) ||
            source.responseHeaders.any { (name, values) ->
                name.equals("Content-Range", true) ||
                    name.equals("Accept-Ranges", true) && values.any { it.equals("bytes", true) }
            }

    /**
     * Media3 otherwise holds a write lock from the current offset through EOF even when
     * LoadControl suspends reading. Close at window boundaries above CacheDataSource,
     * so the next read sees any ranges the worker has filled in the meantime.
     */
    private inner class PlaybackSource : DataSource {
        private val listeners = mutableListOf<TransferListener>()
        private var delegate: CacheDataSource? = null
        private lateinit var spec: DataSpec
        private var offset = 0L
        private var remaining = 0L
        private var windowLeft = Long.MAX_VALUE
        private val access = ReentrantLock()
        private var lastRead = 0L

        // The worker never waits for an active network read. The decoder retains its
        // samples and resumes at the next unread byte when it needs more audio.
        fun commitIdleRange(key: String): Boolean {
            if (!access.tryLock()) return false
            try {
                if (delegate == null || spec.key != key || windowLeft == 0L ||
                    SystemClock.elapsedRealtime() - lastRead < 250L
                ) return false
                windowLeft = 0L
                delegate?.close()
                return true
            } finally {
                access.unlock()
            }
        }

        override fun addTransferListener(transferListener: TransferListener) {
            listeners += transferListener
            delegate?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long = access.withLock {
            val uri = dataSpec.uri
            val local = uri.scheme == SCHEME
            val progressive = !local && eligible(uri) && dataSpec.key == null
            spec = when {
                local -> {
                    val key = uri.lastPathSegment?.takeIf { it.startsWith(PREFIX) }
                        ?: throw IOException("Unknown audio cache entry")
                    dataSpec.buildUpon().setKey(key).build()
                }
                progressive -> dataSpec.buildUpon().setKey(key(uri)).build()
                else -> dataSpec
            }
            offset = 0
            windowLeft = Long.MAX_VALUE
            val source = if (local) offline.createDataSource() else factory.createDataSource()
            delegate = source
            listeners.forEach(source::addTransferListener)
            remaining = source.open(spec)
            if (progressive && remaining > 0 && supportsRanges(uri, source)) {
                windowLeft = minOf(remaining, WINDOW - spec.position % WINDOW)
                lastRead = SystemClock.elapsedRealtime()
                readers.add(this)
            }
            remaining
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = access.withLock {
            if (length == 0) return 0
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            val source = checkNotNull(delegate)
            if (windowLeft == 0L) {
                windowLeft = minOf(WINDOW - (spec.position + this.offset) % WINDOW, remaining)
                source.open(spec.subrange(this.offset, windowLeft))
            }
            val count = source.read(buffer, offset, minOf(length.toLong(), windowLeft).toInt())
            if (count > 0) {
                lastRead = SystemClock.elapsedRealtime()
                this.offset += count
                if (remaining > 0) remaining -= count
                windowLeft -= count
                if (windowLeft == 0L) source.close()
            } else if (count == C.RESULT_END_OF_INPUT && remaining > 0 && windowLeft <= WINDOW) {
                throw EOFException("Short playback range")
            }
            count
        }

        override fun getUri(): Uri? = delegate?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders.orEmpty()
        override fun close() = access.withLock {
            readers.remove(this)
            delegate?.close()
            delegate = null
        }
    }

    companion object {
        const val SCHEME = "lumen-cache"
        private const val WINDOW = 1024L * 1024
        private const val PREFIX = "lumen.audio."
        private const val TRACK = "custom_lumen_track"
    }
}
