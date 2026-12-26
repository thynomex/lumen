package com.lumen.audio.data.innertube

/**
 * Data models for YouTube Music online content.
 * These are separate from the local SongItem to cleanly handle online vs offline songs.
 */

/** Represents an online song from YouTube Music */
data class OnlineSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val albumName: String? = null,
    val albumId: String? = null,
    val artistId: String? = null,
    val duration: String? = null,       // "3:45" formatted
    val durationMs: Long = 0,           // milliseconds
    val thumbnailUrl: String? = null,
    val isExplicit: Boolean = false,
    val setVideoId: String? = null,
    /** InnerTubeX's typed video classification, when available. */
    val isVideo: Boolean = false,
    val musicVideoType: String? = null,
    val thumbnailRatio: Float? = null
)

fun OnlineSong.toPlayableSong() = com.lumen.audio.model.SongItem.createOnlineSong(
    videoId, title, artist, null, durationMs, thumbnailUrl, artistId, isExplicit, musicVideoType, isVideo, thumbnailRatio
).also { it.albumName = albumName; it.albumBrowseId = albumId }

/** Represents an online album */
data class OnlineAlbum(
    val browseId: String,
    val playlistId: String? = null,
    val title: String,
    val artists: List<OnlineArtistRef>,
    val year: Int? = null,
    val thumbnailUrl: String? = null,
    val songCount: String? = null
)

/** Represents an online artist */
data class OnlineArtist(
    val browseId: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val subscriberCount: String? = null,
    val shuffleEndpoint: String? = null,
    val radioEndpoint: String? = null,
    val isSubscribed: Boolean = false
)

/** Lightweight artist reference (used in songs/albums) */
data class OnlineArtistRef(
    val name: String,
    val id: String? = null
)

/** Represents an online playlist */
data class OnlinePlaylist(
    val playlistId: String,
    val title: String,
    val author: OnlineArtistRef? = null,
    val songCount: String? = null,
    val thumbnailUrl: String? = null
)

/** Union type for search results */
sealed class SearchItem {
    abstract val topResult: Boolean
    data class Song(val song: OnlineSong, override val topResult: Boolean = false) : SearchItem()
    data class Album(val album: OnlineAlbum, override val topResult: Boolean = false) : SearchItem()
    data class Artist(val artist: OnlineArtist, override val topResult: Boolean = false) : SearchItem()
    data class Playlist(val playlist: OnlinePlaylist, override val topResult: Boolean = false) : SearchItem()
}

/** Search result container */
data class SearchResult(
    val items: List<SearchItem>,
    val continuation: String? = null
)

/** Stream URL data extracted from player response */
data class StreamData(
    val url: String,
    val mimeType: String,
    val bitrate: Int,
    val contentLength: Long?,
    val audioQuality: String?,
    val itag: Int? = null,
    val codec: String? = null,
    val lastModified: Long? = null,
    val audioTrackId: String? = null,
    val isDrc: Boolean? = null,
    val xtags: String? = null,
    val isProgressive: Boolean = false
)

/** Increasing credit specificity for the same video across extraction and catalog responses. */
enum class PlayerArtistSource { UPLOADER, OWNER, MUSIC, CATALOG }

/** Player response containing streaming data */
data class PlayerResult(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String?,
    val durationMs: Long,
    val streams: List<StreamData>,
    val playbackUrl: String? = null,
    val watchtimeUrl: String? = null,
    val likesCount: String? = null,
    val artistSource: PlayerArtistSource = PlayerArtistSource.MUSIC
)

/** Home feed section (carousel) */
data class HomeSection(
    val title: String,
    val items: List<SearchItem>,
    val browseEndpoint: String? = null,
    val params: String? = null
)

/** Home page data */
data class HomePage(
    val sections: List<HomeSection>,
    val continuation: String? = null,
    val moods: List<String> = emptyList()
)

/** Album page data */
data class AlbumPage(
    val album: OnlineAlbum,
    val songs: List<OnlineSong>,
    val otherVersions: List<OnlineAlbum> = emptyList()
)

/** Artist page data */
data class ArtistPage(
    val artist: OnlineArtist,
    val sections: List<HomeSection>,
    val description: String? = null
)

/** Playlist page data */
data class PlaylistPage(
    val playlist: OnlinePlaylist,
    val songs: List<OnlineSong>,
    val continuation: String? = null,
    val editable: Boolean = false
)

/** Search filter types */
enum class SearchFilter(val value: String) {
    SONGS("EgWKAQIIAWoSEAQQAxAKEAUQEBAJEBUQDhAR"),
    ALBUMS("EgWKAQIYAWoSEAQQAxAKEAUQEBAJEBUQDhAR"),
    ARTISTS("EgWKAQIgAWoSEAQQAxAKEAUQEBAJEBUQDhAR"),
    PLAYLISTS("EgeKAQQoAEABahIQBBADEAoQBRAQEAkQFRAOEBE%3D"),
}

/** Represents a user profile */
data class UserProfile(
    val name: String,
    val handle: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null
)

/** Represents a YouTube channel/brand account returned from accounts list */
data class YouTubeChannelAccount(
    val name: String,
    val handle: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null,
    val pageId: String? = null,
    val isSelected: Boolean = false
)

/** Represents a locally saved Google/YouTube Music session */
data class SavedAccount(
    val id: String,
    val name: String,
    val handle: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null,
    val cookie: String,
    val visitorData: String? = null,
    val dataSyncId: String? = null,
    val pageId: String? = null,
    val isActive: Boolean = false
)


