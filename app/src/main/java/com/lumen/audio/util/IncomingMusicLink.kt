package com.lumen.audio.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.PlayerResult
import com.lumen.audio.data.innertube.SearchFilter
import com.lumen.audio.data.innertube.SearchItem
import com.lumen.audio.data.innertube.YouTubeMusic
import com.lumen.audio.data.repository.SharedSongMetadata
import com.lumen.audio.data.repository.SharedSongRepository
import com.lumen.audio.domain.error.Result
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.SongItem

internal sealed interface IncomingMusicLink {
    data class Search(val query: String) : IncomingMusicLink
    data class Video(val id: String) : IncomingMusicLink
    data class Playlist(val id: String) : IncomingMusicLink
    data class Artist(val id: String) : IncomingMusicLink
    data class Album(val id: String) : IncomingMusicLink
    data class SpotifyPlaylist(val id: String) : IncomingMusicLink
    data class Share(val id: String) : IncomingMusicLink
    data object Supporter : IncomingMusicLink

    companion object {
        private val webLink = Regex("""(?:https?://|lumen://|spatialflow://|spotify:(?://)?playlist[:/])[^\s<>"]+""", RegexOption.IGNORE_CASE)
        private val videoId = Regex("[A-Za-z0-9_-]{11}")
        private val browseId = Regex("[A-Za-z0-9_-]{2,128}")
        private val spotifyId = Regex("[A-Za-z0-9]{22}")

        fun from(intent: Intent): IncomingMusicLink? {
            val uri = when (intent.action) {
                Intent.ACTION_VIEW -> intent.data
                Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?.let { webLink.find(it)?.value?.trimEnd('.', ',', ')', ']') }?.let(Uri::parse)
                else -> null
            } ?: return null
            if (uri.scheme.equals("spotify", true)) {
                return uri.schemeSpecificPart.removePrefix("//").removePrefix("playlist:")
                    .removePrefix("playlist/").takeIf(spotifyId::matches)?.let(::SpotifyPlaylist)
            }
            DeepLinkManager.extractFromUri(uri)?.let { return Share(it) }
            val host = uri.host?.lowercase() ?: return null
            val parts = uri.pathSegments
            if (uri.scheme == "lumen" || uri.scheme == "spatialflow") return when (host) {
                "supporter", "reward" -> Supporter
                "playlist" -> (parts.firstOrNull() ?: uri.getQueryParameter("list") ?: uri.getQueryParameter("id"))
                    ?.takeIf(browseId::matches)?.let(::Playlist)
                "album" -> (parts.firstOrNull() ?: uri.getQueryParameter("id"))
                    ?.takeIf(browseId::matches)?.let(::Album)
                "track", "play" -> (parts.firstOrNull() ?: uri.getQueryParameter("v"))
                    ?.takeIf(videoId::matches)?.let(::Video)
                else -> null
            }
            if (uri.scheme !in setOf("https", "http")) return null
            return when (host) {
                "supportspatialflow.vercel.app" -> Supporter.takeIf { parts.firstOrNull() == "reward" }
                "open.spotify.com" -> parts.indexOf("playlist").takeIf { it >= 0 }?.let { parts.getOrNull(it + 1) }
                    ?.takeIf(spotifyId::matches)?.let(::SpotifyPlaylist)
                "youtu.be" -> parts.firstOrNull()?.takeIf(videoId::matches)?.let(::Video)
                "youtube.com", "www.youtube.com", "music.youtube.com", "m.youtube.com" -> when (parts.firstOrNull()) {
                    "watch" -> uri.getQueryParameter("v")?.takeIf(videoId::matches)?.let(::Video)
                    "search" -> (uri.getQueryParameter("q") ?: uri.getQueryParameter("search_query"))?.take(250)?.let(::Search)
                    "playlist" -> uri.getQueryParameter("list")?.removePrefix("VL")?.takeIf(browseId::matches)?.let(::Playlist)
                    "shorts", "embed", "live" -> parts.getOrNull(1)?.takeIf(videoId::matches)?.let(::Video)
                    "channel" -> parts.getOrNull(1)?.takeIf(browseId::matches)?.let(::Artist)
                    "browse" -> parts.getOrNull(1)?.takeIf(browseId::matches)?.let {
                        when {
                            it.startsWith("VL") -> Playlist(it.drop(2))
                            it.startsWith("UC") -> Artist(it)
                            else -> Album(it)
                        }
                    }
                    else -> null
                }
                else -> null
            }
        }

        suspend fun resolve(context: Context, target: IncomingMusicLink): SongItem? {
            if (context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).getBoolean("offline_only_mode", false)) return null
            val song = when (target) {
                is Video -> videoTrack(target.id, YouTubeMusic.player(target.id).getOrNull())
                is Share -> {
                    val data = (SharedSongRepository.from(context).getSharedSong(target.id) as? Result.Success)?.data ?: return null
                    sharedTrack(data, search = { query ->
                        YouTubeMusic.search(query, SearchFilter.SONGS).getOrNull()?.items
                            ?.filterIsInstance<SearchItem.Song>()?.firstOrNull()?.song
                    }, player = { id -> YouTubeMusic.player(id).getOrNull() }) ?: return null
                }
                else -> return null
            }
            return SongItem.createOnlineSong(song.videoId, song.title, song.artist, "innertube://${song.videoId}",
                song.durationMs, song.thumbnailUrl, song.artistId, song.isExplicit).also { it.albumName = song.albumName }
        }

        internal fun videoTrack(id: String, player: PlayerResult?): OnlineSong {
            val info = player?.takeIf { it.videoId == id }
            return OnlineSong(id, info?.title?.takeIf(String::isNotBlank) ?: id, ArtistCredit.known(info?.artist).orEmpty(),
                durationMs = info?.durationMs ?: 0, thumbnailUrl = info?.thumbnailUrl)
        }

        internal suspend fun sharedTrack(
            data: SharedSongMetadata,
            search: suspend (String) -> OnlineSong?,
            player: suspend (String) -> PlayerResult?,
        ): OnlineSong? {
            val directId = data.providerId.takeIf { data.provider.equals("youtube", true) && videoId.matches(it) }
            val title = data.title.trim().takeUnless { it.isEmpty() || it.equals("Unknown Title", true) }
            val match = if (directId == null) search(shareSearchQuery(title ?: return null, data.artist)) ?: return null else null
            val id = directId ?: match?.videoId?.takeIf(String::isNotBlank) ?: return null
            val shareArtist = ArtistCredit.known(data.artist)
            val matchedArtist = ArtistCredit.known(match?.artist)
            val credit = shareArtist ?: matchedArtist
            val info = if (credit == null || (title == null && match?.title.isNullOrBlank())) player(id)?.takeIf { it.videoId == id } else null
            val sharedDurationMs = data.duration?.takeIf { it > 0 }?.coerceAtMost(Long.MAX_VALUE / 1000)?.times(1000)
            return OnlineSong(
                videoId = id,
                title = title ?: match?.title?.takeIf(String::isNotBlank) ?: info?.title?.takeIf(String::isNotBlank) ?: id,
                artist = (credit ?: ArtistCredit.known(info?.artist)).orEmpty(),
                artistId = match?.artistId?.takeIf { shareArtist == null || shareArtist.equals(matchedArtist, true) },
                albumName = data.album ?: match?.albumName,
                durationMs = sharedDurationMs ?: match?.durationMs?.takeIf { it > 0 } ?: info?.durationMs ?: 0,
                thumbnailUrl = data.artworkUrl ?: match?.thumbnailUrl ?: info?.thumbnailUrl,
                isExplicit = match?.isExplicit == true,
            )
        }
    }
}
