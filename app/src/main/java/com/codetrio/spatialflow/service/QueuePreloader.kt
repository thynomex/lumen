package com.codetrio.spatialflow.service

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.util.Log
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import com.codetrio.spatialflow.data.cache.DEFAULT_SONG_CACHE_MB
import com.codetrio.spatialflow.data.innertube.YouTubeMusic
import com.codetrio.spatialflow.data.network.NetworkHub
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.util.SongDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@OptIn(UnstableApi::class)
class QueuePreloader(
    private val context: Context,
    private val audioCache: SmartAudioCache,
    private val scope: CoroutineScope
) {
    companion object {
        private const val TAG = "QueuePreloader"
        private const val CACHE_EXPIRY_MS = 4 * 60 * 60 * 1000L
        private const val MIB = 1024L * 1024
    }

    private var preloaderJob: Job? = null
    private val writer = Mutex()
    private var activePlan: Plan? = null
    private data class Plan(
        val source: Uri,
        val videoId: String?,
        val upcoming: List<SongItem>,
        val metered: Boolean
    )
    private val resolvedUrlCache = LruCache<Long, Pair<Uri, Long>>(128)
    private val resolvedVideoIdCache = LruCache<String, Pair<Uri, Long>>(128)

    fun getResolvedUri(songId: Long): Uri? {
        val entry = resolvedUrlCache.get(songId) ?: return null
        val uri = entry.first
        if (System.currentTimeMillis() > entry.second || NetworkHub.isStreamUrlExpiring(uri.toString())) {
            resolvedUrlCache.remove(songId)
            Log.d(TAG, "Evicted expired pre-resolved stream URL for songId: $songId")
            return null
        }
        return uri
    }

    fun getResolvedUriByVideoId(videoId: String): Uri? {
        val entry = resolvedVideoIdCache.get(videoId) ?: return null
        val uri = entry.first
        if (System.currentTimeMillis() > entry.second || NetworkHub.isStreamUrlExpiring(uri.toString())) {
            resolvedVideoIdCache.remove(videoId)
            return null
        }
        return uri
    }

    fun putResolvedUri(songId: Long, uri: Uri) {
        resolvedUrlCache.put(songId, uri to NetworkHub.extractStreamExpiryMs(uri.toString(), CACHE_EXPIRY_MS))
    }

    fun putResolvedUriByVideoId(videoId: String, uri: Uri) {
        resolvedVideoIdCache.put(videoId, uri to NetworkHub.extractStreamExpiryMs(uri.toString(), CACHE_EXPIRY_MS))
    }

    fun invalidate(songId: Long) {
        val uri = resolvedUrlCache.remove(songId)?.first ?: return
        resolvedVideoIdCache.snapshot().forEach { (id, entry) ->
            if (entry.first == uri) resolvedVideoIdCache.remove(id)
        }
        Log.d(TAG, "Invalidated pre-resolved cache for songId: $songId")
    }

    fun invalidateAll() {
        resolvedUrlCache.evictAll()
        resolvedVideoIdCache.evictAll()
        Log.d(TAG, "Invalidated all pre-resolved cache")
    }

    fun completeUri(videoId: String): Uri? = audioCache.completeUri(videoId)

    /** Called on IO. A resolved URL is useful for playback, but says nothing about byte coverage. */
    suspend fun resolveUpcoming(song: SongItem, allowNetwork: Boolean, speculative: Boolean = false): Uri? {
        val uri = song.contentUri
        val videoId = song.videoId?.takeIf(String::isNotBlank) ?: uri.host?.takeIf { uri.scheme == "innertube" }
        if (uri.scheme == "file" || uri.scheme == "content") return uri
        if (videoId.isNullOrBlank()) {
            if (uri.scheme == "innertube") return null
            if (!allowNetwork && (uri.scheme == "http" || uri.scheme == "https")) return audioCache.completeUri(uri)
            return uri
        }
        val resolved = SongDownloader.getDownloadedSongUri(context, song)
            ?: completeUri(videoId)
            ?: if (allowNetwork) {
                getResolvedUriByVideoId(videoId) ?: YouTubeMusic.getStreamUrl(
                    videoId = videoId,
                    title = song.title,
                    artist = song.artist,
                    durationMs = song.duration.takeIf { it > 0 },
                    allowCommunityPool = !speculative
                ).getOrNull()?.toUri()
            } else null
        currentCoroutineContext().ensureActive()
        if (resolved != null && resolved.scheme != SmartAudioCache.SCHEME) {
            putResolvedUri(song.id, resolved)
            putResolvedUriByVideoId(videoId, resolved)
        }
        return resolved
    }

    /** All queue decisions happen on Main. The worker only sees this bounded snapshot. */
    fun updatePreloadQueue(source: Uri, videoId: String?, upcoming: List<SongItem>, metered: Boolean) {
        val plan = Plan(source, videoId, upcoming, metered)
        if (plan == activePlan) return
        cancel()
        activePlan = plan
        preloaderJob = scope.launch(Dispatchers.IO) {
            writer.withLock {
                val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
                val cap = prefs.getInt("song_cache_max_size", DEFAULT_SONG_CACHE_MB)
                // Match the cache trimmer. Speculative reads should never reclaim other apps' caches.
                val available = runCatching { StatFs(context.cacheDir.path).availableBytes }.getOrNull()
                    ?: return@withLock
                val cacheBudget = if (cap > 0) cap * MIB else (available / 10).coerceIn(256 * MIB, 2048 * MIB)
                val limit = minOf(
                    cacheBudget / (upcoming.size + 1),
                    (available - 64 * MIB) / (upcoming.size + 1),
                    if (metered) 32 * MIB else 128 * MIB
                )
                if (limit <= 0) return@withLock
                for (index in -1 until upcoming.size) {
                    ensureActive()
                    try {
                        val target = upcoming.getOrNull(index)
                        val uri = if (target == null) source
                            else resolveUpcoming(target, allowNetwork = true, speculative = index > 0) ?: continue
                        val id = if (target == null) videoId else target.videoId
                            ?: target.contentUri.host?.takeIf { target.contentUri.scheme == "innertube" }
                        audioCache.fill(uri, id, limit)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        ensureActive()
                        Log.w(TAG, "Read-ahead unavailable at offset ${index + 1}: ${error.javaClass.simpleName}")
                    }
                }
            }
        }
    }

    fun cancel() {
        activePlan = null
        preloaderJob?.cancel()
        preloaderJob = null
    }

    fun clearCache() {
        cancel()
        invalidateAll()
    }
}
