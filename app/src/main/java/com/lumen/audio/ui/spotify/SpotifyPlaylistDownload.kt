package com.lumen.audio.ui.spotify

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lumen.audio.data.spotify.SpotifyTrack
import com.lumen.audio.service.PlaybackQolPreferences
import com.lumen.audio.ui.SnackbarController
import com.lumen.audio.ui.library.DownloadFormatPicker
import com.lumen.audio.util.SongDownloader
import com.lumen.audio.viewmodel.SpotifyPlaylistViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun SpotifyPlaylistDownload(title: String, tracks: List<SpotifyTrack>, viewModel: SpotifyPlaylistViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Download tracks") }
    if (!open) return
    val all = remember(tracks) { tracks.distinctBy { it.id } }
    val ids = remember(all) { all.map { it.id }.toSet() }
    var selected by remember(ids) { mutableStateOf(ids) }
    var format by remember { mutableStateOf(PlaybackQolPreferences(context).downloadFormat) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun close() { job?.cancel(); open = false }
    AlertDialog(
        onDismissRequest = ::close,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                if (job != null) {
                    Text("Matching tracks for download…")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    DownloadFormatPicker(format) { format = it }
                    TextButton(onClick = { selected = if (selected == ids) emptySet() else ids }) {
                        Text(if (selected == ids) "Clear selection" else "Select all")
                    }
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(all, key = { it.id }) { track ->
                            val checked = track.id in selected
                            Row(Modifier.fillMaxWidth().toggleable(checked) {
                                selected = if (it) selected + track.id else selected - track.id
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = checked, onCheckedChange = null)
                                Text(track.title + " · " + track.artist, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = selected.isNotEmpty() && job == null, onClick = {
                val batch = all.filter { it.id in selected }
                job = scope.launch {
                    val queued = viewModel.downloadSelection(batch) { match ->
                        SongDownloader.downloadSong(context, match, format, title)
                    }
                    SnackbarController.showMessage("Queued $queued of ${batch.size} tracks for download")
                    open = false
                }
            }) { Text("Download (${selected.size})") }
        },
        dismissButton = { TextButton(onClick = ::close) { Text(if (job == null) "Cancel" else "Stop matching") } }
    )
}
