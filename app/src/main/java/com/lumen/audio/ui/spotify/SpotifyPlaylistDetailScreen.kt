package com.lumen.audio.ui.spotify

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.SongItem
import com.lumen.audio.viewmodel.SpotifyPlaylistViewModel

@Composable
fun SpotifyPlaylistDetailScreen(
    playlistId: String,
    onPlaySong: (SongItem) -> Unit,
    onPlayQueue: (List<SongItem>, Int) -> Unit,
    onBack: () -> Unit,
    onEnqueue: (SongItem, Boolean) -> Unit,
    queueRevision: () -> Long = { 0L },
    onAppend: ((Long, List<SongItem>) -> Unit)? = null,
    viewModel: SpotifyPlaylistViewModel = viewModel(),
) {
    val playlist by viewModel.playlist.collectAsState()
    val tracks by viewModel.tracks.collectAsState()
    val loading by viewModel.isLoading.collectAsState()
    val error by viewModel.errorMessage.collectAsState()
    val matching by viewModel.matchingTrackId.collectAsState()
    val cacheRevision by viewModel.matchCacheRevision.collectAsState()
    val matchingQueue by viewModel.isMatchingQueue.collectAsState()
    val listState = rememberLazyListState()
    val firstVisible by remember { derivedStateOf { listState.firstVisibleItemIndex } }
    LaunchedEffect(playlistId) { viewModel.load(playlistId) }
    LaunchedEffect(firstVisible, tracks) { viewModel.prefetchMatches(tracks.drop((firstVisible - 1).coerceAtLeast(0)).take(8)) }
    Surface(Modifier.fillMaxSize().statusBarsPadding(), color = MaterialTheme.colorScheme.background) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                IconButton(onClick = viewModel::reload) { Icon(Icons.Default.Refresh, "Refresh playlist") }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(state = listState, contentPadding = PaddingValues(20.dp, 12.dp, 20.dp, 148.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "header", contentType = "header") {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        SpotifyArtwork(playlist?.imageUrl, Modifier.size(208.dp).clip(RoundedCornerShape(24.dp)))
                        Text(playlist?.name ?: "Spotify playlist", style = MaterialTheme.typography.headlineMedium)
                        Text("${tracks.size} tracks${playlist?.ownerName?.let { " · $it" }.orEmpty()}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        playlist?.description?.takeIf { it.isNotBlank() }?.let { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { viewModel.playAll(onResolved = onPlayQueue) }, enabled = tracks.isNotEmpty() && !matchingQueue) {
                                Icon(Icons.Default.PlayArrow, null)
                                Text(if (matchingQueue) "Preparing…" else "Play all")
                            }
                            OutlinedButton(onClick = { viewModel.playAll(shuffle = true, onResolved = onPlayQueue) }, enabled = tracks.isNotEmpty() && !matchingQueue) {
                                Icon(Icons.Default.Shuffle, null)
                                Text("Shuffle")
                            }
                        }
                        if (tracks.isNotEmpty()) SpotifyPlaylistDownload(playlist?.name ?: "Spotify playlist", tracks, viewModel)
                        Spacer(Modifier.height(12.dp))
                    }
                }
                error?.let { message -> item(key = "error", contentType = "error") {
                    Column {
                        Text(message, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = viewModel::clearError) { Text("Dismiss") }
                    }
                } }
                itemsIndexed(tracks, key = { index, track -> "${track.id}:$index" }, contentType = { _, _ -> "track" }) { index, track ->
                    val match = remember(track, cacheRevision) { viewModel.cachedMatch(track) }
                    val duration = remember(track.durationMs) { "${track.durationMs / 60_000}:${(track.durationMs / 1000 % 60).toString().padStart(2, '0')}" }
                    com.lumen.audio.ui.components.SwipeToEnqueue(track.id, onEnqueue = { next ->
                        viewModel.resolveForQueue(track) { song ->
                            onEnqueue(song, next)
                            com.lumen.audio.ui.SnackbarController.showMessage(if (next) "Playing next" else "Added to queue")
                        }
                    }) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                        viewModel.resolveAndPlayTrack(track, selectedIndex = index, queueRevision = queueRevision, onAppend = onAppend) { songs, selected ->
                            if (songs.size == 1) onPlaySong(songs.single()) else onPlayQueue(songs, selected)
                        }
                    }.padding(vertical = 10.dp, horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${index + 1}", Modifier.size(28.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SpotifyArtwork(track.imageUrl, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)))
                        Column(Modifier.weight(1f)) {
                            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            Text(ArtistCredit.known(track.artist) ?: ArtistCredit.display(match?.artist), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(duration, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (matching == track.id && match == null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else if (match != null) Icon(Icons.Default.CheckCircle, "Ready to play", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
                }
                if (!loading && tracks.isEmpty() && error == null) item(key = "empty", contentType = "empty") {
                    Text("No playable tracks in this playlist yet.", Modifier.padding(vertical = 24.dp))
                }
            }
        }
    }
}
