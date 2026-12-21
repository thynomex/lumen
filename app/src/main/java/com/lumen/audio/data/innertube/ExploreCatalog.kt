package com.lumen.audio.data.innertube

import android.content.Context
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.data.db.PlaylistEntity
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.toPlaylistSongEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal fun communityRadio(item: SearchItem): Pair<String?, String> = when (item) {
    is SearchItem.Song -> item.song.videoId to "RDAMVM${item.song.videoId}"
    is SearchItem.Artist -> null to (item.artist.radioEndpoint ?: "RDAMPR${item.artist.browseId}")
    is SearchItem.Album -> null to "RDAMPL${item.album.playlistId?.ifBlank { null } ?: item.album.browseId}"
    is SearchItem.Playlist -> null to "RDAMPL${item.playlist.playlistId.removePrefix("VL")}"
}

internal fun isLikedSongsPlaylistTitle(title: String): Boolean =
    title.equals("Liked Songs", ignoreCase = true) || title.equals("Favorites", ignoreCase = true)

internal fun preferredArtistSongs(sections: List<HomeSection>): List<OnlineSong> =
    sections.firstOrNull {
        it.title.contains("songs", ignoreCase = true) || it.title.contains("popular", ignoreCase = true)
    }?.items.orEmpty().filterIsInstance<SearchItem.Song>().map { it.song }

internal suspend fun resolveArtist(name: String): OnlineArtist {
    val candidates = YouTubeMusic.search(name, SearchFilter.ARTISTS).getOrThrow().items
        .filterIsInstance<SearchItem.Artist>().map { it.artist }.filter { it.browseId.isNotBlank() }
    return candidates.firstOrNull { it.title.equals(name, true) } ?: candidates.first()
}

internal suspend fun resolveAlbum(title: String, artistName: String?, albumName: String?, videoId: String?): String {
    val artist = ArtistCredit.known(artistName)
    val album = albumName?.trim()?.takeUnless { it.isEmpty() || it.equals("Unknown Album", true) }
    val titleQuery = listOfNotNull(title.trim(), artist).joinToString(" ").trim()
    if (titleQuery.isNotEmpty()) {
        val songs = YouTubeMusic.search(titleQuery, SearchFilter.SONGS).getOrNull()?.items.orEmpty()
            .filterIsInstance<SearchItem.Song>().map { it.song }
        songs.firstOrNull { it.videoId == videoId }?.albumId?.takeIf { it.isNotBlank() }?.let { return it }
        songs.firstOrNull { it.title.equals(title, true) && artist != null && it.artist.contains(artist, true) &&
            (album == null || it.albumName.equals(album, true)) }?.albumId?.takeIf { it.isNotBlank() }?.let { return it }
    }
    val queries = listOfNotNull(album, title.trim().takeIf { it.isNotEmpty() }).flatMap {
        listOfNotNull(artist?.let { performer -> "$it $performer" }, it)
    }.distinct()
    for (query in queries) {
        val candidates = YouTubeMusic.search(query, SearchFilter.ALBUMS).getOrNull()?.items.orEmpty()
            .filterIsInstance<SearchItem.Album>().map { it.album }.filter { it.browseId.isNotBlank() }
        candidates.firstOrNull { it.title.equals(album ?: title, true) }?.let { return it.browseId }
        candidates.firstOrNull { artist != null && it.artists.any { credit -> credit.name.equals(artist, true) } }
            ?.let { return it.browseId }
    }
    error("Album unavailable")
}

private suspend fun saveOnline(item: SearchItem): Boolean {
    val result = when (item) {
        is SearchItem.Artist -> return YouTubeMusic.subscribeArtist(item.artist.browseId).getOrThrow()
        is SearchItem.Song -> InnerTubeClient.like(item.song.videoId)
        is SearchItem.Playlist -> InnerTubeClient.like(item.playlist.playlistId.removePrefix("VL"), playlist = true)
        is SearchItem.Album -> {
            val id = item.album.playlistId?.takeIf { it.isNotBlank() }
                ?: YouTubeMusic.album(item.album.browseId).getOrNull()?.album?.playlistId?.takeIf { it.isNotBlank() }
                ?: return false
            InnerTubeClient.like(id.removePrefix("VL"), playlist = true)
        }
    }
    return !result.has("error") && (result.has("actions") || result.has("responseContext"))
}

private val localSaveMutex = Mutex()

internal suspend fun saveCommunityItem(context: Context, item: SearchItem): String = withContext(Dispatchers.IO) {
    val offline = context.getSharedPreferences("AppSettings", 0).getBoolean("offline_only_mode", false)
    if (!offline && AccountManager.isLoggedIn(context)) {
        try {
            if (saveOnline(item)) return@withContext "Saved to YouTube Music"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A local copy is still possible when the account cannot edit its online library.
        }
    }
    ensureActive()
    if (offline && item !is SearchItem.Song) return@withContext "Go online to save this collection"
    val (name, songs) = when (item) {
        is SearchItem.Song -> "Liked Songs" to listOf(item.song)
        is SearchItem.Album -> item.album.title to YouTubeMusic.album(item.album.browseId).getOrThrow().songs
        is SearchItem.Playlist -> item.playlist.title to
            YouTubeMusic.allPlaylistSongs(YouTubeMusic.playlist(item.playlist.playlistId).getOrThrow())
        is SearchItem.Artist -> "${item.artist.title} (Top Tracks)" to
            preferredArtistSongs(YouTubeMusic.artist(item.artist.browseId).getOrThrow().sections)
    }
    check(songs.isNotEmpty())
    val dao = MusicDatabase.getDatabase(context).playlistDao()
    val rows = songs.map { it.toPlayableSong().toPlaylistSongEntity(0) }
    localSaveMutex.withLock {
        val existing = if (item is SearchItem.Song) {
            dao.getAllPlaylists().first().firstOrNull { isLikedSongsPlaylistTitle(it.title) }
        } else null
        if (existing == null) {
            dao.createPlaylistWithSongs(PlaylistEntity(title = name, thumbnailUrl = item.thumbnailUrlOrNull()), rows)
        } else if (dao.getSongsForPlaylist(existing.id).first().none { it.songId == rows.first().songId }) {
            dao.appendSongs(existing.id, rows)
        }
    }
    "Saved to your device library"
}
