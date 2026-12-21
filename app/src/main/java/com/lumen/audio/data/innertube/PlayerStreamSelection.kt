package com.lumen.audio.data.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Playback, metadata, and downloads share the same selected source and quality. */
internal object PlayerStreamSelection {
    suspend fun resolve(
        quality: StreamQuality,
        primary: suspend () -> PlayerResult?,
        fallback: suspend () -> PlayerResult?
    ): PlayerResult? {
        val first = attempt(primary)
        return select(first, quality) ?: select(attempt(fallback), quality)?.withMetadataFrom(first)
    }

    /** Only complete, identified audio can skip the more expensive NewPipe extraction. */
    suspend fun nativeFirst(
        videoId: String,
        quality: StreamQuality,
        native: suspend () -> PlayerResult?,
        newPipe: suspend () -> PlayerResult?,
        nativeTimeoutMs: Long = 1_500L
    ): PlayerResult? {
        val direct = withTimeoutOrNull(nativeTimeoutMs) { attempt(native) }?.takeIf { it.videoId == videoId }
        val eligible = direct?.streams?.filter { isNativeEligible(videoId, it) }.orEmpty()
        select(direct?.copy(streams = eligible), quality)?.let { return it }
        return select(attempt(newPipe)?.takeIf { it.videoId == videoId }, quality)?.withMetadataFrom(direct)
    }

    private suspend fun attempt(load: suspend () -> PlayerResult?): PlayerResult? = try {
        load()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    fun isNativeEligible(videoId: String, stream: StreamData): Boolean {
        val now = System.currentTimeMillis()
        return AudioCacheIdentity.key(videoId, stream) != null && StreamCachePolicy.expiresAt(stream.url, now) > now
    }

    /** Ranking touches metadata only. Deciphering is deferred until a candidate is attempted. */
    fun <T> ranked(candidates: List<T>, quality: StreamQuality, stream: (T) -> StreamData): List<T> {
        val known = candidates.filter { stream(it).bitrate > 0 }.sortedBy { stream(it).bitrate }
        val unknown = candidates.filter { stream(it).bitrate <= 0 }
        return when (quality) {
            StreamQuality.HIGH -> known.asReversed()
            StreamQuality.DATA_SAVER -> known
            StreamQuality.NORMAL -> buildList {
                val remaining = known.toMutableList()
                while (remaining.isNotEmpty()) add(remaining.removeAt(remaining.size / 2))
            }
        } + unknown
    }

    private fun select(result: PlayerResult?, quality: StreamQuality): PlayerResult? {
        if (result == null) return null
        val usable = result.streams.filter { it.url.isNotBlank() }
        val audio = usable.filter { it.mimeType.startsWith("audio/", ignoreCase = true) }
        val progressiveAudio = audio.filter { it.isProgressive }
        val chosen = StreamCachePolicy.select(progressiveAudio.ifEmpty { audio }, quality) { it.bitrate }
            ?: usable.firstOrNull {
                it.mimeType.substringBefore(';').trim().lowercase(java.util.Locale.ROOT) in setOf("video/mp4", "video/webm")
            } ?: return null
        return result.copy(streams = listOf(chosen))
    }
}
