package com.lumen.audio.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lumen.audio.data.innertube.AccountManager
import com.lumen.audio.data.innertube.OnlinePlaylist
import com.lumen.audio.data.innertube.PlaylistPage
import com.lumen.audio.data.innertube.YouTubeMusic
import com.lumen.audio.data.innertube.YouTubePlaylistEdits
import com.lumen.audio.model.SongItem
import com.lumen.audio.service.PlaybackQolPreferences
import com.lumen.audio.ui.SnackbarController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AddToYouTubePlaylist(songs: List<SongItem>, initialName: String = "", onSaved: () -> Unit = {}) {
    val context = LocalContext.current
    if (!AccountManager.isLoggedIn(context) || PlaybackQolPreferences(context).offlineOnlyMode) return
    var open by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var name by remember(initialName) { mutableStateOf(initialName) }
    var privacy by remember { mutableStateOf("PRIVATE") }
    val scope = rememberCoroutineScope()
    val createOnly = songs.isEmpty()
    TextButton(onClick = { creating = createOnly; error = null; open = true }) {
        Text(if (createOnly) "Create YouTube playlist" else "Add to YouTube playlist")
    }
    if (!open) return
    val playlists by produceState<Result<List<OnlinePlaylist>>?>(null, creating) {
        if (!creating) value = YouTubeMusic.libraryPlaylists()
    }
    fun submit(target: OnlinePlaylist?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                if (target == null) YouTubePlaylistEdits.create(name, privacy, songs)
                else YouTubePlaylistEdits.add(target.playlistId, songs)
                open = false
                SnackbarController.showMessage("Saved to ${target?.title ?: name}")
                onSaved()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.localizedMessage ?: "Couldn't save the playlist." }
            finally { busy = false }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text(if (creating) "Create YouTube playlist" else "Your YouTube playlists") },
        text = {
            Column {
                if (creating) {
                    OutlinedTextField(name, { name = it }, enabled = !busy, singleLine = true, label = { Text("Name") })
                    Row {
                        listOf("PRIVATE", "UNLISTED", "PUBLIC").forEach { option ->
                            TextButton(onClick = { privacy = option }, enabled = !busy && privacy != option) {
                                Text(option.lowercase().replaceFirstChar { it.uppercase() })
                            }
                        }
                    }
                } else {
                    TextButton(enabled = !busy, onClick = { creating = true }) { Text("Create new playlist") }
                    val list = playlists
                    when {
                        list == null -> Text("Loading playlists…")
                        list.isFailure -> Text("Couldn't load your playlists.")
                        list.getOrThrow().isEmpty() -> Text("No playlists yet")
                        else -> LazyColumn(Modifier.heightIn(max = 280.dp)) {
                            items(
                                items = list.getOrThrow().distinctBy { it.playlistId },
                                key = { it.playlistId },
                                contentType = { "yt_playlist" }
                            ) { playlist ->
                                TextButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = { submit(playlist) }) { Text(playlist.title) }
                            }
                        }
                    }
                }
                if (busy) Text("Saving…")
                error?.let { Text(it) }
            }
        },
        confirmButton = { if (creating) TextButton(enabled = !busy && name.isNotBlank(), onClick = { submit(null) }) { Text("Create") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text("Cancel") } }
    )
}

@Composable
internal fun EditYouTubePlaylist(page: PlaylistPage, onRefresh: () -> Unit, onDeleted: () -> Unit) {
    if (!page.editable) return
    val id = page.playlist.playlistId
    var editing by remember(id) { mutableStateOf(false) }
    var deleting by remember(id) { mutableStateOf(false) }
    var name by remember(page.playlist.title) { mutableStateOf(page.playlist.title) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun change(done: () -> Unit = onRefresh, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action(); editing = false; deleting = false; done() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { SnackbarController.showMessage(error.localizedMessage ?: "Playlist edit failed.") }
            finally { busy = false }
        }
    }
    TextButton(onClick = { editing = true }) { Text("Edit playlist") }
    if (editing) AlertDialog(
        onDismissRequest = { if (!busy) editing = false }, title = { Text("Edit playlist") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(
                        count = page.songs.size,
                        key = { index -> "${page.songs[index].setVideoId ?: page.songs[index].videoId}-$index" },
                        contentType = { "yt_playlist_song" }
                    ) { index ->
                        val song = page.songs[index]
                        Column {
                            Text(song.title)
                            Row {
                                if (index > 0 && page.songs[index - 1].setVideoId != null)
                                    TextButton(enabled = !busy && song.setVideoId != null, onClick = {
                                        change { YouTubePlaylistEdits.move(id, song, page.songs[index - 1]) }
                                    }) { Text("Move up") }
                                TextButton(enabled = !busy && song.setVideoId != null, onClick = {
                                    change { YouTubePlaylistEdits.remove(id, song) }
                                }) { Text("Remove") }
                            }
                        }
                    }
                }
                TextButton(enabled = !busy, onClick = { deleting = true }) { Text("Delete playlist") }
            }
        },
        confirmButton = { TextButton(enabled = !busy && name.isNotBlank() && name != page.playlist.title,
            onClick = { change { YouTubePlaylistEdits.rename(id, name) } }) { Text("Rename") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { editing = false }) { Text("Close") } }
    )
    if (deleting) AlertDialog(
        onDismissRequest = { if (!busy) deleting = false }, title = { Text("Delete ${page.playlist.title}?") },
        confirmButton = { TextButton(enabled = !busy, onClick = { change(onDeleted) { YouTubePlaylistEdits.delete(id) } }) { Text("Delete") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { deleting = false }) { Text("Cancel") } }
    )
}
