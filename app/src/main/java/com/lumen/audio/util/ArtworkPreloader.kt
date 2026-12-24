package com.lumen.audio.util

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.player.PlayerColorExtractor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 3-Tier Lookahead Artwork & Palette Preloader.
 * Pre-fetches high-res album art for queue tracks (N-1, N+1, N+2, N+3) into Coil's memory/disk cache,
 * and extracts palette colors off-thread on Dispatchers.Default for 0ms player transitions.
 */
class ArtworkPreloader(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        private const val TAG = "ArtworkPreloader"
    }

    private var preloadJob: Job? = null

    fun preloadQueueArtwork(
        songs: List<SongItem>,
        currentIndex: Int,
        lookaheadDepth: Int = 3
    ) {
        cancel()
        if (songs.isEmpty() || currentIndex !in songs.indices || lookaheadDepth <= 0) return

        preloadJob = scope.launch(Dispatchers.IO) {
            val targets = mutableListOf<SongItem>()

            // N+1 ... N+depth
            for (i in 1..lookaheadDepth) {
                val nextIdx = currentIndex + i
                if (nextIdx in songs.indices) {
                    targets.add(songs[nextIdx])
                }
            }

            // N-1
            val prevIdx = currentIndex - 1
            if (prevIdx in songs.indices) {
                targets.add(songs[prevIdx])
            }

            targets.distinctBy { it.id }.forEach { song ->
                ensureActive()
                preloadSingleArtwork(song)
            }
        }
    }

    private suspend fun preloadSingleArtwork(song: SongItem) {
        val artworkModel = song.getArtworkModel(maxSizePx = 256)
        val cacheKey = song.id.toString()

        // 1. Check if palette is already cached
        if (PlayerColorExtractor.getCached(cacheKey) != null) {
            warmCoilCache(song.getArtworkModel())
            return
        }

        // 2. Fetch bitmap through Coil (uses LocalArtworkFetcher + DiskCache + negative cache for local files)
        try {
            val req = ImageRequest.Builder(context.applicationContext)
                .data(artworkModel)
                .size(112, 112)
                .allowHardware(false)
                .allowRgb565(false)
                .build()
            val res = context.applicationContext.imageLoader.execute(req)
            val bitmap = res.drawable?.let { d -> (d as? BitmapDrawable)?.bitmap ?: d.toBitmap() }

            if (bitmap != null) {
                val colors = withContext(Dispatchers.Default) {
                    PlayerColorExtractor.extractFromBitmap(cacheKey, bitmap)
                }
                PlayerColorExtractor.putInCache(cacheKey, colors)
                Log.d(TAG, "Off-thread palette extracted and cached for track: ${song.title}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Artwork preloading non-critical issue for ${song.title}: ${e.message}")
        }
    }

    private fun warmCoilCache(model: Any) {
        try {
            val req = ImageRequest.Builder(context.applicationContext)
                .data(model)
                .build()
            context.applicationContext.imageLoader.enqueue(req)
        } catch (_: Exception) {}
    }

    fun cancel() {
        preloadJob?.cancel()
        preloadJob = null
    }
}
