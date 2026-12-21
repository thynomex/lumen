package com.lumen.audio.ui.library

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.FilterChip
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.data.db.PlaylistEntity
import com.lumen.audio.model.SongItem
import com.lumen.audio.model.toPlaylistSongEntity
import com.lumen.audio.ui.SnackbarController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SaveQueueToPlaylist(queue: List<SongItem>, compactPill: Boolean = false, currentIndex: Int = 0) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<List<SongItem>?>(null) }
    var name by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var start by remember { mutableStateOf(0) }
    var fromCurrent by remember { mutableStateOf(false) }
    var targetId by remember { mutableStateOf<Long?>(null) }
    fun openPicker() {
        if (queue.isEmpty()) return
        start = currentIndex.coerceIn(queue.indices)
        name = ""
        targetId = null
        fromCurrent = false
        snapshot = queue.toList()
    }
    if (compactPill) {
        Surface(
            onClick = ::openPicker,
            enabled = queue.isNotEmpty(),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    contentDescription = "Save queue",
                    modifier = Modifier.size(18.dp)
                )
                Text("Save", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
        }
    } else {
        TextButton(enabled = queue.isNotEmpty(), onClick = ::openPicker) { Text("Save playlist") }
    }
    val all = snapshot ?: return
    val songs = remember(all, start, fromCurrent) { if (fromCurrent) all.drop(start) else all }
    val dao = remember(context) { MusicDatabase.getDatabase(context).playlistDao() }
    val lists by remember(dao) { dao.getAllPlaylists() }.collectAsStateWithLifecycle(emptyList())
    val existing = targetId
    AlertDialog(onDismissRequest = { if (!saving) snapshot = null }, title = { Text("Save queue as playlist") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!fromCurrent, { fromCurrent = false }, { Text("All queue") }, enabled = !saving)
                    FilterChip(fromCurrent, { fromCurrent = true }, { Text("From current") }, enabled = !saving)
                }
                Text("${songs.size} tracks", style = MaterialTheme.typography.labelMedium)
                FilterChip(existing == null, { targetId = null }, { Text("New local playlist") }, enabled = !saving)
                if (existing == null) OutlinedTextField(name, { name = it }, singleLine = true, enabled = !saving, label = { Text("Playlist name") })
                if (!saving) AddToYouTubePlaylist(songs, initialName = name, onSaved = { snapshot = null })
                lists.forEach { list ->
                    FilterChip(list.id == existing, { targetId = list.id }, { Text(list.title) }, enabled = !saving)
                }
            }
        },
        confirmButton = { TextButton(enabled = !saving && (existing != null || name.isNotBlank()), onClick = {
            saving = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val rows = songs.map { it.toPlaylistSongEntity(0) }
                        if (existing != null) dao.appendSongs(existing, rows)
                        else dao.createPlaylistWithSongs(PlaylistEntity(title = name.trim(), thumbnailUrl = songs.firstOrNull()?.thumbnailUrl), rows)
                    }
                    SnackbarController.showMessage("Playlist saved")
                    snapshot = null
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { SnackbarController.showMessage("Couldn't save playlist") }
                finally { saving = false }
            }
        }) { Text(if (existing == null) "Save to device" else "Add tracks") } },
        dismissButton = { TextButton(enabled = !saving, onClick = { snapshot = null }) { Text("Cancel") } }
    )
}
