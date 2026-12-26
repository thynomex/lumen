package com.lumen.audio.model

import android.net.Uri
import java.io.Serializable
import androidx.core.net.toUri
import com.lumen.audio.util.LocalArtwork
import com.lumen.audio.util.LocalArtworkSource
import com.lumen.audio.util.LocalTrackMetadata

data class SongItem(
    @JvmField val id: Long,
    @JvmField val title: String,
    @JvmField val artist: String,
    @JvmField val albumId: Long,
    @JvmField val path: String?,
    @JvmField val duration: Long,
    @JvmField val dateAdded: Long,
    @JvmField val data: String?
) : Serializable {

    @JvmField var thumbnailUrl: String? = null
    @JvmField var videoId: String? = null
    @JvmField var artistId: String? = null
    @JvmField var albumBrowseId: String? = null
    @JvmField var lufs: Float? = null
    @JvmField var isExplicit: Boolean = false
    @JvmField var hasDolbyAtmos: Boolean = false
    @JvmField var atmosStreamUri: String? = null
    @JvmField var albumName: String? = null
    @JvmField var musicVideoType: String? = null
    @JvmField var isVideo: Boolean = false
    @JvmField var thumbnailRatio: Float? = null
    /** MediaStore modification/size revision, read during the existing background scan. */
    @JvmField var artworkVersion: Long = 0L

    private var uriString: String? = null

    val isRealMusicVideo: Boolean
        get() = !videoId.isNullOrBlank() && (
            musicVideoType == "MUSIC_VIDEO_TYPE_OMV" ||
                musicVideoType == "MUSIC_VIDEO_TYPE_UGC" || isVideo
            )

    val hasRealVideo: Boolean
        get() {
            if (!isRealMusicVideo) return false
            val currentPath = path
            if (currentPath != null && !currentPath.startsWith("http", ignoreCase = true) &&
                !currentPath.startsWith("content://", ignoreCase = true)
            ) {
                if (id > 0 && (currentPath.startsWith("/storage") || currentPath.startsWith("/data"))) return false
            }
            return true
        }

    var contentUri: Uri
        get() = uriString?.toUri() ?: "content://media/external/audio/media/$id".toUri()
        set(value) {
            uriString = value.toString()
        }

    // MediaStore and legacy playlist rows may have only a path.
    constructor(
        id: Long,
        rawTitle: String?,
        rawArtist: String?,
        albumId: Long,
        path: String?,
        duration: Long,
        dateAdded: Long
    ) : this(id, LocalTrackMetadata.resolve(LocalTrackMetadata(), LocalTrackMetadata(rawTitle, rawArtist), path, null),
        albumId, path, duration, dateAdded)

    private constructor(id: Long, metadata: LocalTrackMetadata, albumId: Long, path: String?, duration: Long, dateAdded: Long) :
        this(id, metadata.title ?: "Unknown Title", metadata.artist.orEmpty(), albumId, path, duration, dateAdded, path) {
        uriString = path?.takeIf { it.startsWith("content://") || it.startsWith("file://") }
    }

    // Secondary constructor without duration for backwards compatibility
    constructor(id: Long, title: String?, artist: String?, albumId: Long, path: String?, dateAdded: Long) : 
        this(id, title, artist, albumId, path, 0, dateAdded)

    fun getAlbumArtUri(): Uri? {
        if (thumbnailUrl != null) return enhanceThumbnailUrl(thumbnailUrl!!).toUri()
        return contentUri
    }

    /** Constructing an image model performs no filesystem access or artwork decoding. */
    fun getArtworkModel(): Any = getArtworkModel(maxSizePx = 1000)

    /**
     * Size-aware artwork model: rewrites CDN thumbnails to the smallest crisp edge bucket
     * (`256px` for rows, `512px` for cards, `1000px` for hero views) while keeping local
     * tracks on [LocalArtworkSource] with zero filesystem I/O.
     */
    fun getArtworkModel(maxSizePx: Int): Any {
        thumbnailUrl?.takeIf { it.isNotBlank() }?.let { return sizedThumbnailUrl(it, maxSizePx).toUri() }
        videoId?.takeIf { it.isNotBlank() }?.let {
            val variant = if (maxSizePx in 1..256) "mqdefault.jpg" else "hqdefault.jpg"
            return "https://img.youtube.com/vi/$it/$variant".toUri()
        }
        val uri = contentUri
        val revision = LocalArtwork.revision(uri)
        return LocalArtworkSource(uri, path, artworkVersion, revision)
    }

    fun getArtworkCacheKey(): String = when (val model = getArtworkModel()) {
        is LocalArtworkSource -> model.cacheKey
        else -> model.toString()
    }

    internal val storageId: String get() = videoId?.takeIf { it.isNotBlank() } ?: id.toString()
    internal val storedSource: String? get() = thumbnailUrl ?: uriString?.takeIf {
        videoId.isNullOrBlank() && (it.startsWith("content://") || it.startsWith("file://"))
    } ?: path

    internal fun sameTrackAs(other: SongItem): Boolean {
        if (!videoId.isNullOrBlank() || !other.videoId.isNullOrBlank()) return videoId == other.videoId
        return id == other.id && (id >= 0 || uriString == other.uriString)
    }

    /** The data-class copy alone drops the playback URI and fields outside the constructor. */
    internal fun withMetadata(title: String = this.title, artist: String, artistId: String? = this.artistId): SongItem =
        copy(title = title, artist = artist).also {
            it.uriString = uriString
            it.videoId = videoId
            it.thumbnailUrl = thumbnailUrl
            it.artistId = artistId
            it.albumBrowseId = albumBrowseId
            it.albumName = albumName
            it.isExplicit = isExplicit
            it.hasDolbyAtmos = hasDolbyAtmos
            it.atmosStreamUri = atmosStreamUri
            it.musicVideoType = musicVideoType
            it.isVideo = isVideo
            it.thumbnailRatio = thumbnailRatio
            it.lufs = lufs
            it.artworkVersion = artworkVersion
        }

    internal fun withRecoveredMetadata(candidate: String?, candidateId: String? = null, recoveredTitle: String? = null): SongItem {
        val existing = ArtistCredit.known(artist)
        val incoming = ArtistCredit.known(candidate)
        val credit = existing ?: incoming.orEmpty()
        val id = if (incoming != null && (existing == null || artistId.isNullOrBlank() && incoming.equals(existing, true)))
            candidateId?.takeIf { it.isNotBlank() } ?: artistId else artistId
        val newTitle = if (recoveredTitle != null && LocalTrackMetadata.knownTitle(title) == null)
            LocalTrackMetadata.knownTitle(recoveredTitle) ?: title else title
        return if (credit == artist && id == artistId && newTitle == title) this else withMetadata(newTitle, credit, id)
    }

    @androidx.annotation.WorkerThread
    fun getEmbeddedPicture(context: android.content.Context): ByteArray? =
        (getArtworkModel() as? LocalArtworkSource)?.let { LocalArtwork.readEmbeddedPicture(context, it) }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || javaClass != other.javaClass) return false
        val songItem = other as SongItem
        return id == songItem.id
    }

    override fun hashCode(): Int {
        return id.hashCode()
    }

    companion object {
        @JvmStatic
        @JvmOverloads
        fun createOnlineSong(videoId: String?, title: String?, artist: String?, streamUrl: String?, durationMs: Long, thumbnailUrl: String?, artistId: String? = null, isExplicit: Boolean = false, musicVideoType: String? = null, isVideo: Boolean = false, thumbnailRatio: Float? = null): SongItem {
            val id = videoId?.hashCode()?.toLong() ?: (streamUrl?.hashCode()?.toLong() ?: System.currentTimeMillis())
            val song = SongItem(id, title?.takeIf { it.isNotBlank() } ?: "Unknown Title", ArtistCredit.known(artist).orEmpty(),
                -1, streamUrl, durationMs, System.currentTimeMillis(), streamUrl)
            song.uriString = streamUrl.orEmpty()
            song.thumbnailUrl = thumbnailUrl?.let { enhanceThumbnailUrl(it) }
            song.videoId = videoId
            song.artistId = artistId
            song.isExplicit = isExplicit
            song.musicVideoType = musicVideoType
            song.isVideo = isVideo
            song.thumbnailRatio = thumbnailRatio
            return song
        }

        private val GOOGLE_SIZE_SUFFIX_REGEX = Regex("=[ws]\\d+.*$")
        private val YT_LOW_THUMB_REGEX = Regex("/(default|mqdefault|hqdefault)\\.jpg$")

        @JvmStatic
        fun enhanceThumbnailUrl(url: String): String = sizedThumbnailUrl(url, 1000)

        /**
         * Rewrites Google/YouTube CDN thumbnail URLs to an edge-cached size bucket matching [maxSizePx]:
         * - `<= 256px` -> `=w256-h256-l85-rj` (list rows, mini-player, palette sampling)
         * - `<= 512px` -> `=w512-h512-l88-rj` (grid cards, shelves)
         * - `> 512px`  -> `=w1000-h1000-l90-rj` (FullPlayer, ArtworkPager, hero headers)
         */
        @JvmStatic
        fun sizedThumbnailUrl(url: String, maxSizePx: Int): String {
            if (url.isEmpty()) return url

            if (url.contains("googleusercontent.com") || url.contains("ggpht.com")) {
                val suffix = when {
                    maxSizePx in 1..256 -> "=w256-h256-l85-rj"
                    maxSizePx in 257..512 -> "=w512-h512-l88-rj"
                    else -> "=w1000-h1000-l90-rj"
                }
                return if (GOOGLE_SIZE_SUFFIX_REGEX.containsMatchIn(url)) {
                    url.replace(GOOGLE_SIZE_SUFFIX_REGEX, suffix)
                } else {
                    "$url$suffix"
                }
            }

            if (url.contains("ytimg.com") || url.contains("youtube.com/vi/")) {
                if (YT_LOW_THUMB_REGEX.containsMatchIn(url)) {
                    val target = if (maxSizePx in 1..256) "/mqdefault.jpg" else "/hqdefault.jpg"
                    return url.replace(YT_LOW_THUMB_REGEX, target)
                }
            }

            return url
        }
    }
}

fun SongItem.toPlaylistSongEntity(playlistId: Long, position: Int = 0): com.lumen.audio.data.db.PlaylistSongEntity {
    return com.lumen.audio.data.db.PlaylistSongEntity(
        playlistId = playlistId,
        songId = storageId,
        title = this.title,
        artist = ArtistCredit.known(artist).orEmpty(),
        album = albumName.orEmpty(),
        duration = this.duration,
        thumbnailUrl = storedSource,
        addedAt = System.currentTimeMillis(),
        position = position,
        lufs = this.lufs,
        isExplicit = this.isExplicit
    )
}

fun com.lumen.audio.data.db.PlaylistSongEntity.toSongItem(): SongItem {
    return if (this.songId.toLongOrNull() != null && (this.thumbnailUrl == null || !this.thumbnailUrl.startsWith("http"))) {
        // Local device song
        val localId = this.songId.toLong()
        SongItem(
            localId,
            this.title,
            this.artist,
            -1L, // albumId
            this.thumbnailUrl, // path is stored in thumbnailUrl
            this.duration,
            this.addedAt
        ).apply {
            this.lufs = this@toSongItem.lufs
            this.isExplicit = this@toSongItem.isExplicit
            this.albumName = this@toSongItem.album
        }
    } else {
        // Online YouTube Music song
        SongItem.createOnlineSong(
            videoId = this.songId,
            title = this.title,
            artist = this.artist,
            streamUrl = null,
            durationMs = this.duration,
            thumbnailUrl = this.thumbnailUrl,
            isExplicit = this.isExplicit
        ).apply {
            this.lufs = this@toSongItem.lufs
            this.albumName = this@toSongItem.album
        }
    }
}
