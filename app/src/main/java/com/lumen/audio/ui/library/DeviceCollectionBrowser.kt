package com.lumen.audio.ui.library

import com.lumen.audio.model.ArtistCredit
import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.lumen.audio.R
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal enum class GroupOrder(val title: String) {
    TITLE("Title"), ARTIST("Artist name"), COUNT("Song count"), PATH("Folder path")
}

internal fun orderedGroups(groups: Map<String, List<SongItem>>, order: GroupOrder, reverse: Boolean): List<String> {
    val comparator = when (order) {
        GroupOrder.COUNT -> compareBy<String> { groups.getValue(it).size }
        GroupOrder.ARTIST -> compareBy { groups.getValue(it).firstOrNull()?.artist.orEmpty().lowercase() }
        GroupOrder.PATH -> compareBy { it.lowercase() }
        GroupOrder.TITLE -> compareBy { it.substringAfterLast('/').lowercase() }
    }.thenBy { it.lowercase() }
    return groups.keys.sortedWith(if (reverse) comparator.reversed() else comparator)
}

private enum class DeviceGroup(val label: String) { SONGS("SONGS"), ALBUMS("ALBUMS"), ARTISTS("ARTISTS"), FOLDERS("FOLDERS") }
private enum class DeviceStorage(val label: String) { ALL("All Storage"), PHONE("Internal Phone Storage"), REMOVABLE("SD Card") }
private data class DeviceGroups(val tracks: List<SongItem>, val groups: Map<String, List<SongItem>>, val titles: List<String>)

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceCollectionBrowser(
    snapshot: LibrarySnapshot?,
    actions: LibrarySongActions,
    onPlay: (List<SongItem>, Int) -> Unit,
    selectedSortOrder: SortOrder? = null,
    onSortOrderChange: ((SortOrder) -> Unit)? = null,
    indexedSongList: @Composable () -> Unit
) {
    val context = LocalContext.current
    var group by rememberSaveable { mutableStateOf(DeviceGroup.SONGS) }
    var storage by rememberSaveable { mutableStateOf(DeviceStorage.ALL) }
    var reverse by rememberSaveable { mutableStateOf(false) }
    var albumOrder by rememberSaveable { mutableStateOf(GroupOrder.TITLE) }
    var artistOrder by rememberSaveable { mutableStateOf(GroupOrder.TITLE) }
    var folderOrder by rememberSaveable { mutableStateOf(GroupOrder.TITLE) }
    val groupOrder = when (group) {
        DeviceGroup.ALBUMS -> albumOrder
        DeviceGroup.ARTISTS -> artistOrder
        DeviceGroup.FOLDERS -> folderOrder
        DeviceGroup.SONGS -> GroupOrder.TITLE
    }
    var grid by rememberSaveable { mutableStateOf(false) }
    var folder by rememberSaveable(group, storage) { mutableStateOf<String?>(null) }
    var showStorageMenu by remember { mutableStateOf(false) }
    var showSortSheet by remember { mutableStateOf(false) }
    BackHandler(enabled = folder != null) { folder = null }

    val browser by produceState<DeviceGroups?>(null, snapshot, group, storage, reverse, groupOrder, grid) {
        value = null
        if (group == DeviceGroup.SONGS && storage == DeviceStorage.ALL && !reverse && !grid) return@produceState
        if (snapshot == null) return@produceState
        value = withContext(Dispatchers.Default) {
            val roots = if (storage == DeviceStorage.ALL) emptyList() else ContextCompat.getExternalFilesDirs(context, null)
                .filterNotNull().filter { Environment.isExternalStorageRemovable(it) }.map { it.path.substringBefore("/Android/") + "/" }
            val songs = snapshot.filteredSongs.let { source ->
                if (storage == DeviceStorage.ALL) source else source.filter { song ->
                    val removable = roots.any { root -> song.path?.startsWith(root) == true }
                    removable == (storage == DeviceStorage.REMOVABLE)
                }
            }.let { if (reverse) it.asReversed() else it }
            val groups = if (group == DeviceGroup.SONGS) emptyMap() else songs.groupBy { song ->
                when (group) {
                    DeviceGroup.ALBUMS -> song.albumName?.takeUnless { it.isBlank() || it == "<unknown>" } ?: "Unknown album"
                    DeviceGroup.ARTISTS -> ArtistCredit.display(song.artist)
                    DeviceGroup.FOLDERS -> song.path?.let { File(it).parent } ?: "Unknown folder"
                    DeviceGroup.SONGS -> error("Songs have no group")
                }
            }
            DeviceGroups(songs, groups, orderedGroups(groups, groupOrder, reverse))
        }
    }
    // 1. Pill Sub-Tabs: SONGS | ALBUMS | ARTISTS | FOLDERS
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (folder != null) {
            Surface(
                onClick = { folder = null },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", modifier = Modifier.size(16.dp))
                    Text(folder ?: "", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        DeviceGroup.entries.forEach { option ->
            val selected = group == option && folder == null
            Surface(
                onClick = { group = option; folder = null },
                shape = CircleShape,
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }

    // 2. Shuffle pill + grouped [Storage | Sort & View Options] controls
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = {
                val allSongs = if (group == DeviceGroup.SONGS && storage == DeviceStorage.ALL)
                    snapshot?.filteredSongs.orEmpty()
                else folder?.let { browser?.groups?.get(it) } ?: browser?.tracks.orEmpty()
                if (allSongs.isNotEmpty()) {
                    onPlay(allSongs.shuffled(), 0)
                }
            },
            enabled = !snapshot?.filteredSongs.isNullOrEmpty(),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
            modifier = Modifier.height(40.dp)
        ) {
            Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Shuffle", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }

        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    IconButton(onClick = { showStorageMenu = true }) {
                        Icon(
                            imageVector = if (storage == DeviceStorage.REMOVABLE) Icons.Rounded.SdStorage else Icons.Rounded.PhoneAndroid,
                            contentDescription = storage.label,
                            tint = if (storage != DeviceStorage.ALL) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(expanded = showStorageMenu, onDismissRequest = { showStorageMenu = false }) {
                        DeviceStorage.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                trailingIcon = if (storage == option) ({ Icon(Icons.Rounded.Check, null, modifier = Modifier.size(18.dp)) }) else null,
                                onClick = { storage = option; folder = null; showStorageMenu = false }
                            )
                        }
                    }
                }
                IconButton(onClick = { showSortSheet = true }) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Sort and View Options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    // 3. Dedicated Sort and View Options Modal Bottom Sheet (matching official 1.8.2)
    if (showSortSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSortSheet = false },
            sheetState = sheetState,
            modifier = Modifier.statusBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Sort by", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

                // Order Ascending / Descending card
                Surface(
                    onClick = { reverse = !reverse },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (reverse) "Order: Descending" else "Order: Ascending",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Icon(
                            imageVector = if (reverse) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                if (group != DeviceGroup.SONGS && folder == null) {
                    val orders = listOf(GroupOrder.TITLE, GroupOrder.COUNT) + when (group) {
                        DeviceGroup.ALBUMS -> listOf(GroupOrder.ARTIST)
                        DeviceGroup.FOLDERS -> listOf(GroupOrder.PATH)
                        else -> emptyList()
                    }
                    orders.forEach { order ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                when (group) {
                                    DeviceGroup.ALBUMS -> albumOrder = order
                                    DeviceGroup.ARTISTS -> artistOrder = order
                                    DeviceGroup.FOLDERS -> folderOrder = order
                                    else -> Unit
                                }
                            }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            RadioButton(selected = groupOrder == order, onClick = null)
                            Text(if (group == DeviceGroup.ARTISTS && order == GroupOrder.TITLE) "Artist name" else order.title)
                        }
                    }
                } else if (selectedSortOrder != null && onSortOrderChange != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SortOrder.entries.forEach { order ->
                            val selected = selectedSortOrder == order
                            Surface(
                                onClick = { onSortOrderChange(order) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    RadioButton(selected = selected, onClick = { onSortOrderChange(order) })
                                    Text(
                                        text = order.name.replace("_", " ").lowercase()
                                            .split(" ")
                                            .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } },
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                // View toggle: Grid | List
                Text("View", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        Triple(true, "Grid", Icons.Rounded.GridView),
                        Triple(false, "List", Icons.AutoMirrored.Rounded.ViewList)
                    ).forEach { (isGridOpt, label, icon) ->
                        val selected = grid == isGridOpt
                        Surface(
                            onClick = { grid = isGridOpt },
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (group == DeviceGroup.SONGS && storage == DeviceStorage.ALL && !reverse && !grid) {
        indexedSongList()
        return
    }
    val current = browser ?: return
    val titles = current.titles
    val browsingGroups = group != DeviceGroup.SONGS && folder == null
    val tracks = folder?.let { current.groups[it].orEmpty() } ?: current.tracks
    val count = if (browsingGroups) titles.size else tracks.size
    if (count == 0) {
        Text("No matching songs", modifier = Modifier.padding(16.dp))
        return
    }
    key(folder, group, storage, grid) {
        LazyVerticalGrid(
            columns = if (grid) GridCells.Adaptive(126.dp) else GridCells.Fixed(1),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 100.dp)
        ) {
            items(count) { index ->
                val groupTitle = if (browsingGroups) titles[index] else null
                val song = groupTitle?.let { current.groups.getValue(it).first() } ?: tracks[index]
                val title = groupTitle ?: song.title
                val subtitle = groupTitle?.let { "${current.groups.getValue(it).size} tracks" } ?: ArtistCredit.display(song.artist)
                val click = Modifier.fillMaxWidth().combinedClickable(
                    onClick = { if (groupTitle != null) folder = groupTitle else onPlay(tracks, index) },
                    onLongClick = if (groupTitle == null) ({ actions.onCollectionLongClick(tracks, index) }) else null
                ).padding(6.dp)
                val art: @Composable () -> Unit = {
                    AsyncImage(
                        song.getArtworkModel(),
                        null,
                        modifier = Modifier.size(if (grid) 104.dp else 48.dp).clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Crop,
                        error = painterResource(R.drawable.ic_music_note)
                    )
                }
                val label: @Composable () -> Unit = {
                    Column(Modifier.padding(6.dp)) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (grid) Column(click) { art(); label() } else Row(click, verticalAlignment = Alignment.CenterVertically) { art(); label() }
            }
        }
    }
}
