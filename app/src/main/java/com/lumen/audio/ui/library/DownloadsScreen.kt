package com.lumen.audio.ui.library

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumen.audio.R
import com.lumen.audio.data.personalization.ContentFilterStore
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.SongItem
import com.lumen.audio.service.PlaybackQolPreferences
import com.lumen.audio.util.LegacyDownload
import com.lumen.audio.util.LocalSongResolver
import com.lumen.audio.util.SongDownloader
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

private class DownloadTrack(val file: LegacyDownload, val song: SongItem)

private data class DownloadResolveKey(val uri: String, val bytes: Long, val filename: String)

private object ResolvedDownloadsCache {
    private val entries = ConcurrentHashMap<DownloadResolveKey, SongItem>()
    private val resolveDispatcher = Dispatchers.IO.limitedParallelism(4)

    suspend fun resolveAll(context: Context, files: List<LegacyDownload>): List<DownloadTrack> = coroutineScope {
        val activeKeys = HashSet<DownloadResolveKey>(files.size * 2)
        val uncachedCount = files.count { !entries.containsKey(DownloadResolveKey(it.uri, it.bytes, it.filename)) }
        val roomIndexed = if (uncachedCount > 0) {
            try {
                com.lumen.audio.data.db.MusicDatabase.getDatabase(context).localSongDao().getAll()
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }
        val byId = if (roomIndexed.isEmpty()) emptyMap() else roomIndexed.associateBy { it.mediaStoreId }
        val byPath = if (roomIndexed.isEmpty()) emptyMap() else roomIndexed.mapNotNull { e -> e.path?.let { it to e } }.toMap()

        val tasks = files.map { file ->
            val key = DownloadResolveKey(file.uri, file.bytes, file.filename)
            activeKeys.add(key)
            val cached = entries[key]
            if (cached != null) {
                async(Dispatchers.Unconfined) { DownloadTrack(file, cached) }
            } else {
                val roomMatch = com.lumen.audio.data.library.LocalLibraryIndex.matchDownloadedEntity(
                    file.uri, file.bytes, byId, byPath
                )
                if (roomMatch != null) {
                    val song = roomMatch.toSongItem()
                    entries[key] = song
                    async(Dispatchers.Unconfined) { DownloadTrack(file, song) }
                } else {
                    async(resolveDispatcher) {
                        ensureActive()
                        val resolved = LocalSongResolver.resolve(context, Uri.parse(file.uri), file.filename, lumenDownload = true)
                        entries[key] = resolved
                        DownloadTrack(file, resolved)
                    }
                }
            }
        }
        val tracks = tasks.awaitAll()
        if (entries.size > activeKeys.size + 64) {
            entries.keys.retainAll(activeKeys)
        }
        tracks
    }
}

@Composable
internal fun DownloadsScreen(player: PlayerSharedViewModel, onFolder: () -> Unit) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) } // 0 = Manager & Format, 1 = Tracks
    var revision by remember { mutableIntStateOf(0) }
    val downloading by SongDownloader.downloadProgress.collectAsStateWithLifecycle()
    val result by produceState<Result<List<DownloadTrack>>?>(null, revision, downloading.keys.toSet()) {
        value = try {
            Result.success(withContext(Dispatchers.IO) {
                val listed = SongDownloader.listDownloadedFiles(context)
                ResolvedDownloadsCache.resolveAll(context, listed)
            })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    val rows = result?.getOrNull().orEmpty()
    val files = remember(rows) { rows.map { it.file } }
    val totalBytes = remember(files) { files.sumOf { it.bytes } }
    val tracks = remember(rows) { rows.map { it.song } }
    var pendingDelete by remember { mutableStateOf<List<LegacyDownload>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val remove = rememberMediaDeletion { busy = false; revision++ }

    if (pendingDelete.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { pendingDelete = emptyList() },
            title = {
                Text(
                    if (pendingDelete.size == 1) "Delete downloaded track?"
                    else "Delete ${pendingDelete.size} downloaded tracks?"
                )
            },
            text = {
                Text(
                    if (pendingDelete.size == 1) pendingDelete.first().filename
                    else "These offline audio files will be permanently removed from device storage."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val uris = pendingDelete.map { Uri.parse(it.uri) }
                    pendingDelete = emptyList()
                    busy = true
                    remove(uris)
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = emptyList() }) { Text("Cancel") }
            }
        )
    }

    Column(Modifier.fillMaxSize()) {
        // Pill Tabs: Manager & Format | Tracks (N) — matching official 1.8.2
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("Manager & Format", "Tracks (${files.size})").forEachIndexed { index, label ->
                val selected = tab == index
                Surface(
                    onClick = { tab = index },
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

        if (result == null || busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        }

        if (tab == 0) {
            DownloadManagerAndFormatTab(
                context = context,
                trackCount = files.size,
                totalBytes = totalBytes,
                onViewAllTracks = { tab = 1 },
                onFolder = onFolder
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "tracks-header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Downloaded Offline Songs (${files.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = Formatter.formatFileSize(context, totalBytes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row {
                            IconButton(onClick = { revision++ }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh downloads")
                            }
                            if (files.isNotEmpty()) {
                                IconButton(enabled = !busy, onClick = { pendingDelete = files }) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete all downloads",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
                if (result?.isFailure == true) {
                    item(key = "tracks-err") {
                        Text("Couldn't read your downloads", color = MaterialTheme.colorScheme.error)
                    }
                } else if (files.isEmpty() && result != null) {
                    item(key = "tracks-empty") {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.MusicNote, null, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("No offline tracks yet", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    "Tap Download on any track or playlist to listen offline.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    itemsIndexed(
                        items = files,
                        key = { _, file -> file.uri },
                        contentType = { _, _ -> "download_row" }
                    ) { index, file ->
                        val artworkPlaceholder = painterResource(R.drawable.ic_music_note)
                        val artSizePx = with(LocalDensity.current) { 44.dp.roundToPx().coerceAtLeast(1) }
                        val artwork = tracks[index].getArtworkModel(artSizePx)
                        val artRequest = com.lumen.audio.ui.rememberArtworkRequest(
                            model = artwork,
                            sizePx = artSizePx,
                            cacheKey = tracks[index].getArtworkCacheKey()
                        )
                        Surface(
                            onClick = { player.playQueue(tracks, index) },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    AsyncImage(
                                        model = artRequest,
                                        contentDescription = null,
                                        placeholder = artworkPlaceholder,
                                        error = artworkPlaceholder,
                                        fallback = artworkPlaceholder,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tracks[index].title,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${ArtistCredit.display(tracks[index].artist)} • ${Formatter.formatFileSize(context, file.bytes)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    enabled = !busy,
                                    onClick = { pendingDelete = listOf(file) }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete track",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadManagerAndFormatTab(
    context: Context,
    trackCount: Int,
    totalBytes: Long,
    onViewAllTracks: () -> Unit,
    onFolder: () -> Unit
) {
    val preferences = remember { PlaybackQolPreferences(context) }
    val appSettings = remember { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    var format by remember { mutableStateOf(preferences.downloadFormat) }
    var quality by remember { mutableStateOf(preferences.downloadAudioQuality) }
    var wifi by remember { mutableStateOf(preferences.wifiOnlyDownload) }
    var auto by remember { mutableStateOf(preferences.autoDownloadFavorites) }
    var lyrics by remember { mutableStateOf(appSettings.getBoolean("offline_lyrics", true)) }
    val filters = remember { ContentFilterStore.getInstance(context) }
    val filter by filters.state.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Storage & Offline Status hero card
        item(key = "storage-hero") {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Storage, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                            Column {
                                Text("Storage & Offline Status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    "$trackCount ${if (trackCount == 1) "track" else "tracks"} • ${Formatter.formatFileSize(context, totalBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    val fillFraction = (totalBytes.toFloat() / (1024f * 1024f * 1024f)).coerceIn(0.03f, 1f)
                    LinearProgressIndicator(
                        progress = { if (trackCount == 0) 0f else fillFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                    Button(
                        onClick = onViewAllTracks,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("View All Tracks ($trackCount)", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Offline behavior switches card
        item(key = "offline-toggles") {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    DownloadSettingSwitchRow(
                        icon = Icons.Rounded.CloudOff,
                        title = "Offline Only Mode",
                        subtitle = "Hide online catalog and play downloaded or device audio only",
                        checked = filter.offlineOnlyMode,
                        onCheckedChange = filters::setOfflineOnlyMode
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                    DownloadSettingSwitchRow(
                        icon = Icons.Rounded.Wifi,
                        title = "Download over Wi-Fi Only",
                        subtitle = "Pause automatic and manual downloads on cellular data",
                        checked = wifi,
                        onCheckedChange = { wifi = it; preferences.wifiOnlyDownload = it }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                    DownloadSettingSwitchRow(
                        icon = Icons.Rounded.Favorite,
                        title = "Auto-Download Favorites",
                        subtitle = "Automatically save liked tracks for offline listening",
                        checked = auto,
                        onCheckedChange = { auto = it; preferences.autoDownloadFavorites = it }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                    DownloadSettingSwitchRow(
                        icon = Icons.Rounded.Lyrics,
                        title = "Offline Synced Lyrics",
                        subtitle = "Cache synced lyrics alongside downloaded tracks",
                        checked = lyrics,
                        onCheckedChange = { lyrics = it; appSettings.edit().putBoolean("offline_lyrics", it).apply() }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onFolder)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Download Location", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Choose where offline songs are stored",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Audio Container Format card
        item(key = "format-card") {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Audio Container Format", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    DownloadFormatPicker(format) { format = it; preferences.downloadFormat = it }
                }
            }
        }

        // Audio Bitrate Quality pill card (High | Medium | Data Saver)
        item(key = "quality-card") {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Audio Bitrate Quality", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("High" to "High", "Medium" to "Medium", "Low" to "Data Saver").forEach { (prefVal, label) ->
                            val selected = quality.equals(prefVal, ignoreCase = true)
                            Surface(
                                onClick = { quality = prefVal; preferences.downloadAudioQuality = prefVal },
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadSettingSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
