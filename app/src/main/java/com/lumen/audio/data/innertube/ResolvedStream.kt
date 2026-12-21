package com.lumen.audio.data.innertube

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.URI
import java.security.MessageDigest

/** A fresh transport address and, when known, the identity of its exact encoded bytes. */
data class ResolvedStream(
    val url: String,
    val cacheKey: String? = null,
    val bitrateBps: Int? = null,
    val contentLengthBytes: Long? = null,
    val youtubeVideoId: String? = null,
    val artist: String? = null,
    val artistSource: PlayerArtistSource = PlayerArtistSource.UPLOADER
) {
    val musicArtist: String? get() = if (artistSource >= PlayerArtistSource.MUSIC) MusicByline.performer(artist) else null

    internal fun withMetadataFrom(track: PlayerResult?): ResolvedStream {
        if (track == null || track.videoId != youtubeVideoId) return this
        val credit = track.normalizedArtist ?: return this
        if (artist != null && track.artistSource < artistSource) return this
        return if (credit == artist && track.artistSource == artistSource) this
            else copy(artist = credit, artistSource = track.artistSource)
    }

    companion object {
        fun from(videoId: String, stream: StreamData): ResolvedStream =
            ResolvedStream(
                url = stream.url,
                cacheKey = AudioCacheIdentity.key(videoId, stream),
                bitrateBps = stream.bitrate.takeIf { it > 0 },
                contentLengthBytes = stream.contentLength?.takeIf { it > 0L },
                youtubeVideoId = videoId
            )
    }
}

internal object AudioCacheIdentity {
    private const val PREFIX = "spatialflow:audio:v1:"
    private const val HEX = "0123456789abcdef"

    /** Unknown representations keep Media3's complete-URL key rather than joining byte spans. */
    fun key(videoId: String, stream: StreamData): String? {
        val mime = stream.mimeType.substringBefore(';').trim().lowercase(java.util.Locale.ROOT)
        if (videoId.isBlank() || !stream.isProgressive || !mime.startsWith("audio/") ||
            stream.itag == null || stream.itag <= 0 || stream.contentLength == null ||
            stream.contentLength <= 0 || stream.lastModified == null || stream.lastModified <= 0 ||
            stream.codec.isNullOrBlank()) return null
        val uri = try { URI(stream.url) } catch (_: Exception) { return null }
        if (uri.scheme?.lowercase(java.util.Locale.ROOT) !in listOf("http", "https") || uri.host.isNullOrBlank()) return null
        // A bounded URL or a manifest is not the complete progressive resource.
        val queryKeys = uri.rawQuery.orEmpty().split('&').map { it.substringBefore('=') }
        if (queryKeys.any { it in listOf("range", "sq") } ||
            uri.path.orEmpty().lowercase(java.util.Locale.ROOT).let { it.endsWith(".m3u8") || it.endsWith(".mpd") }) return null

        val fields = listOf(videoId, stream.itag.toString(), mime, stream.codec,
            stream.contentLength.toString(), stream.lastModified.toString(), stream.audioTrackId,
            stream.isDrc?.toString(), stream.xtags)
        // Length prefixes distinguish null, empty and embedded separators in provider metadata.
        val encoded = ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                fields.forEach { field ->
                    val value = field?.toByteArray(Charsets.UTF_8)
                    output.writeInt(value?.size ?: -1)
                    if (value != null) output.write(value)
                }
            }
        }.toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(encoded)
        return PREFIX + buildString(hash.size * 2) {
            hash.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(HEX[value ushr 4]); append(HEX[value and 0xf])
            }
        }
    }
}
