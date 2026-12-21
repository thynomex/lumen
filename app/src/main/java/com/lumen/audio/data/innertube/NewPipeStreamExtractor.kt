package com.lumen.audio.data.innertube

import android.content.Context
import android.util.Log
import com.lumen.audio.model.ArtistCredit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.InterruptedIOException

/** URL and metadata consumers share the same bounded, expiring extraction. */
object NewPipeStreamExtractor {
    private const val TAG = "NewPipeExtractor"
    private const val EXTRACTION_TIMEOUT_MS = 20_000L
    @Volatile private var isInitialized = false
    @Volatile private var appContext: Context? = null
    private val extractorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // The fallback player client uses this limit too. Speculation cannot create extra lanes.
    internal val networkSlots = Semaphore(2)
    private val streamInfoCache = StreamRequestCache<String, StreamInfo>(
        scope = extractorScope,
        maxEntries = 150,
        expiresAt = { info, now ->
            (info.audioStreams.map { it.content } + info.videoStreams.map { it.content })
                .minOfOrNull { StreamCachePolicy.expiresAt(it, now) } ?: now
        }
    )

    fun configure(context: Context) {
        appContext = context.applicationContext
    }

    fun init(context: Context) {
        configure(context)
        ensureInitialized()
    }

    @Synchronized
    internal fun ensureInitialized() {
        if (isInitialized) return
        try {
            NewPipe.init(NewPipeDownloader.getInstance())
            isInitialized = true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize NewPipe Extractor", e)
        }
    }

    // SharedPreferences already keeps reads in memory. A second minute-long cache hides changes.
    fun getPreferencesSnapshot(): Pair<String, Boolean> {
        val prefs = appContext?.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        return (prefs?.getString("audio_quality", "High") ?: "High") to
            (prefs?.getBoolean("data_saver", false) ?: false)
    }

    internal fun selectionKey(videoId: String): StreamSelectionKey {
        val (quality, saver) = getPreferencesSnapshot()
        val context = appContext
        val automatic = if (quality.equals("Auto", true)) {
            val network = context?.getSystemService(android.net.ConnectivityManager::class.java)
            if (network?.isActiveNetworkMetered == false) "High" else "Normal"
        } else quality
        val preferOpus = context?.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)?.getBoolean("force_opus", false) == true
        return StreamSelectionKey(videoId, StreamQuality.fromPreferences(automatic, saver), preferOpus)
    }

    fun clearCache() = streamInfoCache.clear()

    fun clearVideoCache(videoId: String) = streamInfoCache.invalidateMatching { it == videoId }

    private suspend fun fetchStreamInfo(videoId: String): StreamInfo? =
        streamInfoCache.get(videoId) {
            try {
                withTimeoutOrNull(EXTRACTION_TIMEOUT_MS) {
                    networkSlots.withPermit {
                        NewPipeDownloader.getInstance().runExtraction(EXTRACTION_TIMEOUT_MS) {
                            ensureInitialized()
                            StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
                        }
                    }
                } ?: throw InterruptedIOException("Stream extraction timed out")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.w(TAG, "Stream extraction failed for $videoId: ${e.message}")
                null
            }
        }

    // NewPipe exposes bitrate in bits/s and its fallback averageBitrate in kbit/s.
    private fun bitrate(stream: AudioStream): Int = stream.bitrate.takeIf { it > 0 }
        ?: (stream.averageBitrate.coerceAtLeast(0) * 1000)

    private fun selectBestStream(info: StreamInfo, key: StreamSelectionKey): AudioStream? {
        val audio = info.audioStreams.filter { it.isUrl }
        val progressive = audio.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        val candidates = progressive.ifEmpty { audio }
        val opus = if (key.preferOpus) candidates.filter { it.codec?.contains("opus", true) == true } else emptyList()
        return StreamCachePolicy.select(opus.ifEmpty { candidates }, key.quality, ::bitrate)
    }

    suspend fun getStreamUrl(videoId: String?): String? {
        if (videoId.isNullOrBlank()) return null
        return getResolvedStream(selectionKey(videoId))?.url
    }

    internal suspend fun getResolvedStream(key: StreamSelectionKey): ResolvedStream? {
        val player = getPlayerResult(key) ?: return null
        return player.streams.firstOrNull()?.let { ResolvedStream.from(key.videoId, it).withMetadataFrom(player) }
    }

    private fun selectedStreamData(info: StreamInfo, key: StreamSelectionKey): StreamData? {
        selectBestStream(info, key)?.let { return streamData(it) }
        // A progressive muxed fallback contains audio but keeps its complete-URL cache identity.
        return info.videoStreams.firstOrNull { it.isUrl && !it.isVideoOnly }?.let(::streamData)
    }

    private fun streamData(stream: AudioStream): StreamData {
        val bitrate = bitrate(stream)
        val itag = stream.itagItem
        return StreamData(
            url = stream.content,
            mimeType = stream.format?.mimeType.orEmpty(),
            bitrate = bitrate,
            contentLength = itag?.contentLength?.takeIf { it > 0 },
            audioQuality = when {
                bitrate >= 256_000 -> "AUDIO_QUALITY_HIGH"
                bitrate >= 128_000 -> "AUDIO_QUALITY_MEDIUM"
                else -> "AUDIO_QUALITY_LOW"
            },
            itag = stream.itag.takeIf { it > 0 },
            codec = stream.codec,
            lastModified = itag?.lastModified?.takeIf { it > 0 },
            audioTrackId = stream.audioTrackId,
            isDrc = itag?.isDrc(),
            xtags = itag?.xtags,
            isProgressive = stream.isUrl && stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
        )
    }

    private fun streamData(stream: VideoStream): StreamData = StreamData(
        url = stream.content,
        mimeType = stream.format?.mimeType.orEmpty(),
        bitrate = stream.itagItem?.bitrate?.coerceAtLeast(0) ?: 0,
        contentLength = stream.itagItem?.contentLength?.takeIf { it > 0 },
        audioQuality = null,
        itag = stream.itag.takeIf { it > 0 },
        isProgressive = stream.isUrl && stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
    )

    /** Metadata never starts a second cold extraction alongside the URL request. */
    suspend fun getPlayerResult(videoId: String?): PlayerResult? {
        if (videoId.isNullOrBlank()) return null
        return getPlayerResult(selectionKey(videoId))
    }

    internal suspend fun getPlayerResult(key: StreamSelectionKey): PlayerResult? {
        val videoId = key.videoId
        val info = fetchStreamInfo(videoId) ?: return null
        if (info.id != videoId) return null
        return playerResult(info, selectedStreamData(info, key))
    }

    internal fun playerResult(info: StreamInfo, stream: StreamData?): PlayerResult {
        val owner = ArtistCredit.known(info.subChannelName)
        return PlayerResult(
            videoId = info.id,
            title = info.name.orEmpty(),
            artist = owner ?: ArtistCredit.known(info.uploaderName).orEmpty(),
            artistSource = if (owner != null) PlayerArtistSource.OWNER else PlayerArtistSource.UPLOADER,
            thumbnailUrl = info.thumbnails.lastOrNull()?.url?.let(InnerTubeParser::getHighResThumbnailUrl),
            durationMs = info.duration.coerceIn(0L, Long.MAX_VALUE / 1000L) * 1000L,
            streams = listOfNotNull(stream),
            likesCount = info.likeCount.takeIf { it > 0 }?.let(::formatLikesCount)
        )
    }

    suspend fun extractBatch(videoIds: List<String>, batchSize: Int = 2): Map<String, String> = coroutineScope {
        val results = linkedMapOf<String, String>()
        videoIds.distinct().chunked(batchSize.coerceIn(1, 2)).forEach { batch ->
            batch.map { id -> async { id to getStreamUrl(id) } }.awaitAll().forEach { (id, url) ->
                if (url != null) results[id] = url
            }
        }
        results
    }

    enum class PrefetchPriority { LOW, MEDIUM }

    @Suppress("UNUSED_PARAMETER")
    fun prefetchBatch(videoIds: List<String>, priority: PrefetchPriority = PrefetchPriority.LOW) {
        // One speculative URL at a time; foreground playback shares or cancels the same work.
        YouTubeMusic.prefetch(videoIds.firstOrNull())
    }

    private fun formatLikesCount(count: Long): String {
        if (count < 1000) return count.toString()
        val divisor = if (count < 1_000_000) 1000.0 else 1_000_000.0
        val suffix = if (count < 1_000_000) "K" else "M"
        val amount = count / divisor
        return if (amount >= 100) {
            String.format(java.util.Locale.US, "%.0f%s", amount, suffix)
        } else {
            String.format(java.util.Locale.US, "%.1f", amount).removeSuffix(".0") + suffix
        }
    }
}
