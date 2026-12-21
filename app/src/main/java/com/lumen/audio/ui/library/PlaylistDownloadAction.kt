package com.lumen.audio.ui.library

import com.lumen.audio.model.ArtistCredit
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lumen.audio.model.SongItem
import com.lumen.audio.service.PlaybackQolPreferences
import com.lumen.audio.util.DownloadFormat
import com.lumen.audio.util.SongDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun DownloadFormatPicker(format: DownloadFormat, onSelect: (DownloadFormat) -> Unit) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        DownloadFormat.entries.forEach { option ->
            FilterChip(selected = format == option, onClick = { onSelect(option) }, label = { Text(option.label) })
        }
    }
}

@Composable
internal fun PlaylistDownloadAction(title: String, songs: suspend () -> List<SongItem>) {
    var open by remember(title) { mutableStateOf(false) }
    val context = LocalContext.current
    FilledTonalButton(
        onClick = { open = true },
        shape = androidx.compose.foundation.shape.CircleShape,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text("Download", style = MaterialTheme.typography.labelLarge)
    }
    if (!open) return
    var attempt by remember { mutableStateOf(0) }
    val available by produceState<Result<List<Pair<SongItem, Boolean>>>?>(null, title, attempt) {
        value = null
        value = try {
            Result.success(withContext(Dispatchers.IO) {
                songs().filter { !it.videoId.isNullOrBlank() }.distinctBy { it.videoId }
                    .map { it to SongDownloader.isSongDownloaded(context, it) }
            })
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: Exception) { Result.failure(error) }
    }
    val allTracks = available?.getOrNull().orEmpty()
    val offline = remember(allTracks) { allTracks.filter { it.second }.mapNotNull { it.first.videoId }.toSet() }
    val tracks = remember(allTracks) { allTracks.map { it.first } }
    var selected by remember(available) { mutableStateOf(tracks.mapNotNull { it.videoId }.toSet() - offline) }
    var format by remember { mutableStateOf(PlaybackQolPreferences(context).downloadFormat) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column {
                DownloadFormatPicker(format) { format = it }
                when {
                    available == null -> Text("Checking downloads…")
                    available?.isFailure == true -> TextButton(onClick = { attempt++ }) { Text("Unable to load tracks. Retry") }
                    tracks.isEmpty() -> Text("No downloadable tracks.")
                    else -> {
                        if (offline.isNotEmpty()) {
                            val skipOffline = selected.none { it in offline }
                            FilterChip(selected = !skipOffline, onClick = {
                                selected = if (skipOffline) selected + offline else selected - offline
                            }, label = { Text(if (skipOffline) "Include offline (${offline.size})" else "Skip offline") })
                        }
                        TextButton(onClick = {
                            selected = if (selected.size == tracks.size) emptySet() else tracks.map { it.videoId!! }.toSet()
                        }) { Text(if (selected.size == tracks.size) "Deselect all" else "Select all") }
                        LazyColumn(Modifier.heightIn(max = 320.dp)) {
                            items(tracks, key = { it.videoId!! }) { song ->
                                val id = song.videoId!!
                                Row(Modifier.fillMaxWidth().toggleable(id in selected, role = Role.Checkbox) {
                                    selected = if (it) selected + id else selected - id
                                }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(id in selected, onCheckedChange = null)
                                    Column(Modifier.padding(start = 10.dp)) {
                                        Text(song.title + if (id in offline) " · Offline" else "", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(ArtistCredit.display(song.artist), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = selected.isNotEmpty(), onClick = {
                tracks.filter { it.videoId in selected }.forEach { song ->
                    val id = song.videoId
                    SongDownloader.downloadSong(
                        context = context,
                        song = song,
                        format = format,
                        playlistTitle = title,
                        replaceExisting = id in offline
                    )
                }
                open = false
            }) { Text("Download (${selected.size})") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Close") } }
    )
}
