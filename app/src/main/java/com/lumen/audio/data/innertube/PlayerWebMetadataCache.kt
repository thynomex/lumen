package com.lumen.audio.data.innertube

import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineScope

internal data class PlayerWebMetadata(
    val playbackUrl: String?,
    val watchtimeUrl: String?,
    val loudnessDb: Float?,
    val startSeconds: Long,
    val track: PlayerResult? = null
) {
    companion object {
        fun parse(response: JsonObject) = PlayerWebMetadata(
            playbackUrl = response.path("playbackTracking.videostatsPlaybackUrl.baseUrl")?.takeUnless { it.isJsonNull }?.asString,
            watchtimeUrl = response.path("playbackTracking.videostatsWatchtimeUrl.baseUrl")?.takeUnless { it.isJsonNull }?.asString,
            loudnessDb = response.path("playerConfig.audioConfig.loudnessDb")?.takeUnless { it.isJsonNull }?.asFloat,
            startSeconds = response.path("playerConfig.playbackStartConfig.startSeconds")?.takeUnless { it.isJsonNull }?.asLong ?: 0L,
            track = InnerTubeParser.parsePlayerMetadata(response)
        )
    }
}

/** Tracking, normalization, and resume consumers share a single metadata POST per video. */
internal class PlayerWebMetadataCache(
    scope: CoroutineScope,
    private val request: suspend (String) -> JsonObject,
    maxEntries: Int = 200,
    now: () -> Long = System::currentTimeMillis
) {
    private val cache = StreamRequestCache<String, PlayerWebMetadata>(
        scope = scope,
        maxEntries = maxEntries,
        expiresAt = { metadata, timestamp ->
            val trackingExpiry = listOfNotNull(metadata.playbackUrl, metadata.watchtimeUrl)
                .minOfOrNull { StreamCachePolicy.expiresAt(it, timestamp) } ?: Long.MAX_VALUE
            minOf(timestamp + 5 * 60_000L, trackingExpiry)
        },
        now = now
    )

    suspend fun get(videoId: String): PlayerWebMetadata? = cache.get(videoId) {
        PlayerWebMetadata.parse(request(videoId))
    }

    fun invalidate(videoId: String) = cache.invalidateMatching { it == videoId }
    fun clear() = cache.clear()
}
