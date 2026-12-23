package com.lumen.audio.ui.library

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.data.db.PlaylistEntity
import com.lumen.audio.model.toSongItem
import com.lumen.audio.ui.SnackbarController
import com.lumen.audio.ui.dialogs.PlaylistExportBottomSheet
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun LocalPlaylistMenuButton(playlist: PlaylistEntity, player: PlayerSharedViewModel, dismiss: () -> Unit) {
    var show by remember { mutableStateOf(false) }
    IconButton(onClick = { show = true }) { Icon(Icons.Rounded.MoreVert, "Playlist options") }
    if (show) LocalPlaylistOptions(playlist, player, afterChange = dismiss) { show = false }
}

@Composable
internal fun LocalPlaylistOptions(
    playlist: PlaylistEntity,
    player: PlayerSharedViewModel,
    afterChange: () -> Unit = {},
    dismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rows by remember(playlist.id) { player.getSongsForLocalPlaylist(playlist.id) }.collectAsStateWithLifecycle(emptyList())
    val songs = remember(rows) { rows.map { it.toSongItem() } }
    var name by remember { mutableStateOf(playlist.title) }
    var action by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    val rename = action == "Rename"
    val delete = action == "Delete"
    fun finish() { dismiss(); afterChange() }
    if (showExport) {
        PlaylistExportBottomSheet(
            playlist = playlist,
            songs = rows,
            onDismissRequest = { showExport = false }
        )
        return
    }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text(if (rename) "Rename playlist" else if (delete) "Delete playlist?" else playlist.title) },
        text = {
            when {
                rename -> OutlinedTextField(name, { name = it }, label = { Text("Playlist name") }, singleLine = true)
                delete -> Text("Remove “${playlist.title}” from your library? Your audio files will stay on this device.")
                else -> Column(Modifier.verticalScroll(rememberScrollState())) {
                    listOf("Play next", "Add to queue", "Shuffle play").forEach { option ->
                        TextButton(enabled = songs.isNotEmpty(), modifier = Modifier.fillMaxWidth(), onClick = {
                            if (option == "Shuffle play") player.playQueue(songs.shuffled(), 0)
                            else player.enqueueTracks(songs, playNext = option == "Play next")
                            finish()
                        }) { Text(option) }
                    }
                    if (songs.any { !it.videoId.isNullOrBlank() }) PlaylistDownloadAction(playlist.title) { songs }
                    TextButton(onClick = { action = "Rename" }) { Text("Rename") }
                    TextButton(onClick = {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, playlist.title)
                            putExtra(Intent.EXTRA_TEXT, "Listen to “${playlist.title}” on Lumen")
                        }
                        context.startActivity(Intent.createChooser(share, "Share playlist"))
                    }) { Text("Share playlist") }
                    TextButton(enabled = songs.isNotEmpty(), onClick = { showExport = true }) {
                        Text("Export playlist")
                    }
                    TextButton(onClick = { action = "Delete" }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            if (rename || delete) TextButton(enabled = !busy && (delete || name.isNotBlank()), onClick = {
                if (delete) {
                    player.deleteLocalPlaylist(playlist.id)
                    finish()
                } else {
                    busy = true
                    scope.launch {
                        try {
                            check(MusicDatabase.getDatabase(context).playlistDao().renamePlaylist(playlist.id, name.trim()) == 1)
                            SnackbarController.showMessage("Playlist renamed")
                            finish()
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { SnackbarController.showMessage("Couldn’t rename playlist") }
                        finally { busy = false }
                    }
                }
            }) { Text(action) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text("Cancel") } }
    )
}
