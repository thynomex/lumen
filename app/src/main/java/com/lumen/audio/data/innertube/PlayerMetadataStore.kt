package com.lumen.audio.data.innertube

import com.lumen.audio.model.ArtistCredit

internal val PlayerResult.musicArtist: String?
    get() = if (artistSource >= PlayerArtistSource.MUSIC) MusicByline.performer(artist) else null

internal val PlayerResult.normalizedArtist: String?
    get() = if (artistSource >= PlayerArtistSource.MUSIC) musicArtist else ArtistCredit.known(artist)

/** Metadata from another format, client or catalog row can only describe the same video. */
internal fun PlayerResult.withMetadataFrom(other: PlayerResult?): PlayerResult {
    val ownArtist = normalizedArtist
    if (other == null || videoId.isBlank() || other.videoId != videoId) {
        return if (artist == ownArtist.orEmpty()) this else copy(artist = ownArtist.orEmpty())
    }
    val otherArtist = other.normalizedArtist
    val useOtherArtist = otherArtist != null && (ownArtist == null || artistSource < other.artistSource)
    return copy(
        title = title.takeUnless { it.isBlank() || it == videoId || it.equals("Unknown", true) || it.equals("Unknown Title", true) }
            ?: other.title.takeIf(String::isNotBlank) ?: title,
        artist = if (useOtherArtist) otherArtist.orEmpty() else ownArtist.orEmpty(),
        artistSource = if (useOtherArtist) other.artistSource else artistSource,
        durationMs = durationMs.takeIf { it > 0L } ?: other.durationMs.coerceAtLeast(0L),
        thumbnailUrl = thumbnailUrl?.takeIf(String::isNotBlank) ?: other.thumbnailUrl
    )
}

/** Public track metadata survives changes in quality or transport without retaining signed URLs. */
internal class PlayerMetadataStore(private val capacity: Int = 200) {
    private val tracks = LinkedHashMap<String, PlayerResult>(capacity, 0.75f, true)

    @Synchronized operator fun get(videoId: String): PlayerResult? = tracks[videoId]

    @Synchronized fun remember(track: PlayerResult) {
        if (track.videoId.isBlank()) return
        tracks[track.videoId] = track.copy(streams = emptyList(), playbackUrl = null, watchtimeUrl = null, likesCount = null)
            .withMetadataFrom(tracks[track.videoId])
        if (tracks.size > capacity) tracks.remove(tracks.keys.first())
    }

    fun remember(song: OnlineSong) = remember(PlayerResult(
        videoId = song.videoId, title = song.title, artist = song.artist, durationMs = song.durationMs,
        thumbnailUrl = song.thumbnailUrl, streams = emptyList(), artistSource = PlayerArtistSource.CATALOG
    ))

    suspend fun resolve(videoId: String, selected: PlayerResult?, loadMusic: suspend () -> OnlineSong?): PlayerResult? {
        val sameVideo = selected?.takeIf { it.videoId == videoId }
        val current = sameVideo?.withMetadataFrom(get(videoId)) ?: get(videoId)
        if (current?.musicArtist != null) return current
        loadMusic()?.takeIf { it.videoId == videoId }?.let(::remember)
        return current?.withMetadataFrom(get(videoId)) ?: get(videoId)
    }

    @Synchronized fun clear() = tracks.clear()
}
