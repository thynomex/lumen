package com.lumen.audio.ui.spotify

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.lumen.audio.data.spotify.SpotifyAuthState
import com.lumen.audio.data.spotify.SpotifyHomeSection
import com.lumen.audio.data.spotify.SpotifyPlaylist
import com.lumen.audio.data.spotify.SpotifyTrack
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.SongItem
import com.lumen.audio.viewmodel.SpotifyPlaylistViewModel
import com.lumen.audio.viewmodel.SpotifyViewModel

@Composable
fun SpotifyExploreScreen(
    onPlaySong: (SongItem) -> Unit,
    onPlayQueue: (List<SongItem>, Int) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onSignIn: () -> Unit,
    queueRevision: () -> Long = { 0L },
    onAppend: ((Long, List<SongItem>) -> Unit)? = null,
    viewModel: SpotifyViewModel = viewModel(),
    libraryOnly: Boolean = false,
) {
    val auth by viewModel.authState.collectAsState()
    val name by viewModel.accountName.collectAsState()
    val avatar by viewModel.accountAvatarUrl.collectAsState()
    val home by viewModel.homeFeed.collectAsState()
    val homeError by viewModel.homeError.collectAsState()
    val error by viewModel.errorMessage.collectAsState()
    val loading by viewModel.isLoadingHome.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    val liked by viewModel.likedTracks.collectAsState()
    val matching by viewModel.matchingTrackId.collectAsState()
    val playlistRows = remember(playlists) { playlists.chunked(2) }
    var spotifyLibrarySubTab by remember { mutableIntStateOf(0) } // 0 = Playlists, 1 = Liked Songs
    val play: (SpotifyTrack, List<SpotifyTrack>) -> Unit = remember(viewModel, onPlaySong, onPlayQueue, queueRevision, onAppend) {
        { track, queue -> viewModel.resolveAndPlayTrack(track, queue, queueRevision = queueRevision, onAppend = onAppend) { songs, index ->
            if (songs.size == 1) onPlaySong(songs.single()) else onPlayQueue(songs, index)
        } }
    }
    Surface(Modifier.fillMaxSize().then(if (libraryOnly) Modifier else Modifier.statusBarsPadding()), color = MaterialTheme.colorScheme.background) {
        LazyColumn(contentPadding = PaddingValues(20.dp, 16.dp, 20.dp, 148.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            item(key = "account", contentType = "account") {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("YOUR SPOTIFY", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    if (auth == SpotifyAuthState.Connected) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SpotifyArtwork(avatar, Modifier.size(48.dp).clip(CircleShape))
                            Column(Modifier.weight(1f)) {
                                Text(name ?: "Connected", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("Your library, in Lumen", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = viewModel::reload) { Icon(Icons.Default.Refresh, "Refresh Spotify") }
                            IconButton(onClick = { viewModel.logout(); clearSpotifyWebCookies() }) { Icon(Icons.AutoMirrored.Filled.Logout, "Disconnect Spotify") }
                        }
                    } else {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), shape = RoundedCornerShape(24.dp)) {
                            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                Text("Make yourself at home.", style = MaterialTheme.typography.headlineMedium)
                                Text("Bring your playlists and liked songs. Play them here with YouTube Music.", style = MaterialTheme.typography.bodyLarge)
                                Button(onClick = onSignIn, enabled = auth != SpotifyAuthState.Authenticating) {
                                    Text(if (auth == SpotifyAuthState.Authenticating) "Connecting…" else "Sign in to Spotify")
                                }
                                if (auth == SpotifyAuthState.Error || auth == SpotifyAuthState.TokenExpired) {
                                    TextButton(onClick = { viewModel.logout(); clearSpotifyWebCookies() }) { Text("Clear saved login") }
                                }
                            }
                        }
                    }
                }
            }
            if (loading) item(key = "loading", contentType = "loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            (homeError ?: error)?.let { message ->
                item(key = "error", contentType = "error") {
                    Column {
                        Text(message, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = viewModel::reload) { Text("Try again") }
                    }
                }
            }
            if (libraryOnly && auth == SpotifyAuthState.Connected) {
                item(key = "spotify-library-subtabs") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("Playlists", "Liked Songs (${liked.size})").forEachIndexed { idx, label ->
                            val selected = spotifyLibrarySubTab == idx
                            Surface(
                                onClick = { spotifyLibrarySubTab = idx },
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                if (spotifyLibrarySubTab == 0) {
                    if (playlists.isNotEmpty()) {
                        itemsIndexed(playlistRows, key = { index, row -> "lib-grid:${row.first().id}:$index" }, contentType = { _, _ -> "playlist-grid-row" }) { _, row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                row.forEach { playlist -> SpotifyPlaylistCard(playlist, Modifier.weight(1f)) { onOpenPlaylist(playlist.id) } }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    } else if (!loading) {
                        item(key = "lib-no-playlists") {
                            Text("No Spotify playlists found yet. Tap refresh to sync.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    if (liked.isNotEmpty()) {
                        itemsIndexed(liked, key = { index, track -> "lib-liked:${track.id}:$index" }) { _, track ->
                            Surface(
                                onClick = { play(track, liked) },
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    SpotifyArtwork(track.imageUrl, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)))
                                    Column(Modifier.weight(1f)) {
                                        Text(track.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(spotifyArtistLabel(track, viewModel), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (matching == track.id) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    }
                                }
                            }
                        }
                    } else if (!loading) {
                        item(key = "lib-no-liked") {
                            TextButton(onClick = { onOpenPlaylist(SpotifyPlaylistViewModel.LIKED_SONGS_ID) }) {
                                Text("Open Liked Songs")
                            }
                        }
                    }
                }
            } else {
                if (auth == SpotifyAuthState.Connected || liked.isNotEmpty()) {
                    item(key = "liked", contentType = "liked") {
                        Card(onClick = { onOpenPlaylist(SpotifyPlaylistViewModel.LIKED_SONGS_ID) }, shape = RoundedCornerShape(24.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                            Row(Modifier.fillMaxWidth().padding(24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                Icon(Icons.Default.Favorite, null, Modifier.size(40.dp))
                                Column {
                                    Text("Liked songs", style = MaterialTheme.typography.headlineSmall)
                                    Text("${liked.size} tracks worth keeping", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                if (!libraryOnly) itemsIndexed(home, key = { index, section -> "home:${section.id}:$index" }, contentType = { _, _ -> "home-section" }) { _, section ->
                    SpotifyHomeCarousel(section, matching, onOpenPlaylist, play, viewModel)
                }
                if (playlists.isNotEmpty()) {
                    item(key = "playlist-heading", contentType = "heading") { Text("Your playlists", style = MaterialTheme.typography.headlineSmall) }
                    itemsIndexed(playlistRows, key = { index, row -> "grid:${row.first().id}:$index" }, contentType = { _, _ -> "playlist-grid-row" }) { _, row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            row.forEach { playlist -> SpotifyPlaylistCard(playlist, Modifier.weight(1f)) { onOpenPlaylist(playlist.id) } }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            if (auth == SpotifyAuthState.Connected && !loading && home.isEmpty() && playlists.isEmpty()) {
                item(key = "empty", contentType = "empty") { Text("Your Spotify library is ready. Save a song or playlist in Spotify, then refresh here.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
internal fun SpotifyExploreBanner(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Card(onClick = onClick, modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(), shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(androidx.compose.ui.res.painterResource(com.lumen.audio.R.drawable.ic_spotify_logo), null, Modifier.size(42.dp))
                Column { Text("Spotify", style = MaterialTheme.typography.titleLarge); Text("Open playlists and liked songs", style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun spotifyArtistLabel(track: SpotifyTrack, viewModel: SpotifyViewModel): String {
    ArtistCredit.known(track.artist)?.let { return it }
    val revision by viewModel.matchCacheRevision.collectAsState()
    return remember(track, revision) { ArtistCredit.display(viewModel.cachedMatch(track)?.artist) }
}

@Composable
internal fun SpotifyHomeCarousel(
    section: SpotifyHomeSection,
    matchingTrackId: String?,
    onOpenPlaylist: (String) -> Unit,
    onPlay: (SpotifyTrack, List<SpotifyTrack>) -> Unit,
    viewModel: SpotifyViewModel,
) {
    val state = rememberLazyListState()
    val firstVisible by remember { derivedStateOf { state.firstVisibleItemIndex } }
    LaunchedEffect(firstVisible, section.tracks) {
        if (section.tracks.isNotEmpty()) viewModel.prefetchMatches(section.tracks.drop(firstVisible).take(8), 8)
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(section.title, style = MaterialTheme.typography.headlineSmall)
        LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(section.tracks, key = { index, track -> "track:${track.id}:$index" }, contentType = { _, _ -> "track" }) { _, track ->
                Column(Modifier.width(156.dp).clip(RoundedCornerShape(16.dp)).clickable { onPlay(track, section.tracks) }) {
                    Box {
                        SpotifyArtwork(track.imageUrl, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)))
                        if (matchingTrackId == track.id) CircularProgressIndicator(Modifier.align(Alignment.Center).size(32.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(spotifyArtistLabel(track, viewModel), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            itemsIndexed(section.playlists, key = { index, playlist -> "playlist:${playlist.id}:$index" }, contentType = { _, _ -> "playlist" }) { _, playlist ->
                SpotifyPlaylistCard(playlist, Modifier.width(156.dp)) { onOpenPlaylist(playlist.id) }
            }
        }
    }
}

@Composable
private fun SpotifyPlaylistCard(playlist: SpotifyPlaylist, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SpotifyArtwork(playlist.imageUrl, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)))
        Text(playlist.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        playlist.ownerName?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
internal fun SpotifyArtwork(url: String?, modifier: Modifier = Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.MusicNote, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!url.isNullOrBlank()) AsyncImage(url, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}
