@file:Suppress("NULLABILITY_MISMATCH_BASED_ON_JAVA_ANNOTATIONS",
    "TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS"
)

package com.lumen.audio.ui.library

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import coil.ImageLoader
import coil.imageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.lumen.audio.data.personalization.ContentFilterStore
import com.lumen.audio.MainActivity
import com.lumen.audio.R
import com.lumen.audio.data.db.PlaylistEntity
import com.lumen.audio.data.innertube.OnlineAlbum
import com.lumen.audio.data.innertube.OnlineArtist
import com.lumen.audio.data.innertube.OnlinePlaylist
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.model.SongItem
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.util.LocalSongResolver
import com.lumen.audio.model.toSongItem
import com.lumen.audio.ui.CreateLocalPlaylistDialog
import com.lumen.audio.ui.LocalPlaylistPickerDialog
import com.lumen.audio.ui.SongActionsBottomSheet
import com.lumen.audio.ui.explore.AccountScreen
import com.lumen.audio.ui.explore.OnlineSongBottomSheet
import com.lumen.audio.ui.explore.SongCreditsScreen
import com.lumen.audio.viewmodel.AccountViewModel
import com.lumen.audio.viewmodel.ExploreViewModel
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class SortOrder {
    A_Z,
    DATE_ADDED,
    ARTIST,
    DURATION
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: PlayerSharedViewModel,
    onEditSong: (SongItem) -> Unit = {},
    onOpenSpotifyPlaylist: (String) -> Unit = {},
    onSpotifySignIn: () -> Unit = {},
    onNavigateToExplore: () -> Unit = {}
) {
    val context = LocalContext.current
    val mainActivity = remember(context) { getActivityFromContext(context) as? MainActivity }
    val fragmentActivity = remember(context) { getActivityFromContext(context) as? androidx.fragment.app.FragmentActivity }
    val fragmentManager = remember(fragmentActivity) { fragmentActivity?.supportFragmentManager }

    val isPlayerExpanded by viewModel.isPlayerExpanded.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val filterStore = remember(context) { ContentFilterStore.getInstance(context) }
    val filterState by filterStore.state.collectAsStateWithLifecycle()
    var activeTab by rememberSaveable { mutableStateOf(filterState.defaultLibraryTab) }
    val deviceFilesState = remember { DeviceFilesState() }

    var showAccountScreen by remember { mutableStateOf(false) }
    var showHistoryScreen by remember { mutableStateOf(false) }

    val accountViewModel = remember(fragmentActivity) {
        fragmentActivity?.let { ViewModelProvider(it)[AccountViewModel::class.java] }
    }
    val exploreViewModel = remember(fragmentActivity) {
        fragmentActivity?.let { ViewModelProvider(it)[ExploreViewModel::class.java] }
    }

    val history by accountViewModel?.history?.collectAsStateWithLifecycle(emptyList()) ?: remember { mutableStateOf(emptyList()) }
    val currentOnlineSong by exploreViewModel?.currentOnlineSong?.collectAsStateWithLifecycle(null) ?: remember { mutableStateOf(null) }
    val isLoadingStream by exploreViewModel?.isLoadingStream?.collectAsStateWithLifecycle(false) ?: remember { mutableStateOf(false) }

    val localSource by viewModel.librarySourceSnapshot.collectAsStateWithLifecycle()
    val localSongs = localSource.songs

    var selectedSongForMenu by remember { mutableStateOf<OnlineSong?>(null) }
    var songToAddPlaylist by remember { mutableStateOf<SongItem?>(null) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var showCreditsForSong by remember { mutableStateOf<OnlineSong?>(null) }
    val localPlaylists by viewModel.localPlaylistsFlow.collectAsStateWithLifecycle(emptyList())

    // Trigger local files scan on first composition
    LaunchedEffect(Unit) {
        if (localSongs.isEmpty()) {
            scanLocalFiles(context, viewModel)
        }
    }

    // Observe online playback trigger from ExploreViewModel for History/Account pages
    LaunchedEffect(exploreViewModel) {
        exploreViewModel?.playbackTriggerEvent?.collect {
            val playbackState = exploreViewModel.uiState.value
            val song = playbackState.currentOnlineSong
            if (song != null) {
                val videoId = song.videoId
                val durationMs = song.durationMs
                val onlineQueue = playbackState.onlineQueue
                if (onlineQueue.isNotEmpty()) {
                    val songItems = onlineQueue.map { os ->
                        SongItem.createOnlineSong(
                            os.videoId,
                            os.title,
                            os.artist,
                            "", // Empty streamUrl permits automatic resolving pipeline promotion
                            os.durationMs,
                            os.thumbnailUrl,
                            os.artistId,
                            os.isExplicit
                        )
                    }
                    viewModel.playQueue(songItems, playbackState.currentOnlineIndex)
                } else {
                    val songItem = SongItem.createOnlineSong(
                        videoId, song.title, song.artist, "", durationMs, song.thumbnailUrl, song.artistId
                    )
                    viewModel.playSong(songItem)
                }
            }
        }
    }

    val subscriptionChanged by exploreViewModel?.subscriptionChanged?.collectAsStateWithLifecycle(false) ?: remember { mutableStateOf(false) }
    LaunchedEffect(subscriptionChanged) {
        if (subscriptionChanged) {
            accountViewModel?.loadLibrary(force = true)
            exploreViewModel?.consumeSubscriptionChanged()
        }
    }

    val nestedScrollConnection = remember(mainActivity) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPostScroll(
                consumed: androidx.compose.ui.geometry.Offset,
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                if (mainActivity != null) {
                    if (consumed.y < -10f) {
                        mainActivity.hideBottomNavWithAnimation()
                    } else if (consumed.y > 10f) {
                        mainActivity.showBottomNavWithAnimation()
                    }
                }
                return super.onPostScroll(consumed, available, source)
            }
        }
    }

    Scaffold(
        // snackbarHost = { SnackbarHost(hostState = snackbarHostState) }, // Replaced by global SnackbarController
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            Column(
                modifier = Modifier.fillMaxSize()
            ) {
                // Header Row (Hides in Device Files)
                AnimatedVisibility(
                    visible = activeTab != "Device Files",
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Library",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IconButton(onClick = { showHistoryScreen = true }) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_history),
                                    contentDescription = "Listening History",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            val userProfile by accountViewModel?.userProfile?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
                            if (userProfile?.avatarUrl != null) {
                                AsyncImage(
                                    model = com.lumen.audio.ui.rememberArtworkRequest(userProfile?.avatarUrl, 128),
                                    contentDescription = "Account Settings",
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .clickable { showAccountScreen = true },
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                IconButton(onClick = { showAccountScreen = true }) {
                                    Icon(
                                        imageVector = Icons.Default.AccountCircle,
                                        contentDescription = "Account Settings",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (filterState.offlineOnlyMode) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    ) {
                        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Offline Only Mode", style = MaterialTheme.typography.labelLarge)
                            TextButton(onClick = { filterStore.setOfflineOnlyMode(false) }) { Text("Go Online") }
                        }
                    }
                }
                // Horizontal scroll chips row
            val spotifyChipVm: com.lumen.audio.viewmodel.SpotifyViewModel =
                androidx.lifecycle.viewmodel.compose.viewModel()
            val spotifyAvatarUrl by spotifyChipVm.accountAvatarUrl.collectAsStateWithLifecycle()
            val tabs = listOf(
                "Playlists",
                "Spotify",
                "Recap",
                "Podcasts",
                "Songs",
                "Albums",
                "Artists",
                "Device Files"
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tabName ->
                    val isSelected = activeTab == tabName
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            activeTab = if (isSelected) "" else tabName
                        },
                        leadingIcon = if (tabName == "Spotify" && !spotifyAvatarUrl.isNullOrBlank()) {
                            {
                                AsyncImage(
                                    model = spotifyAvatarUrl,
                                    contentDescription = "Spotify Profile",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(18.dp).clip(CircleShape)
                                )
                            }
                        } else null,
                        label = { Text(tabName, fontWeight = FontWeight.SemiBold) },
                        shape = RoundedCornerShape(8.dp),
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(nestedScrollConnection)
            ) {
                when (activeTab) {
                    "Spotify" -> if (filterState.offlineOnlyMode) {
                        Text("Go online to browse Spotify", Modifier.padding(16.dp))
                    } else com.lumen.audio.ui.spotify.SpotifyExploreScreen(
                        onPlaySong = { viewModel.playQueue(listOf(it), 0) }, onPlayQueue = viewModel::playQueue,
                        queueRevision = { viewModel.queueRevision },
                        onAppend = { rev, songs -> viewModel.appendToQueueIfCurrent(rev, songs) },
                        onOpenPlaylist = onOpenSpotifyPlaylist, onSignIn = onSpotifySignIn, libraryOnly = true
                    )
                    "Playlists" -> PlaylistsTabContent(nestedScrollConnection, viewModel)
                    "Podcasts" -> PodcastsTabContent(nestedScrollConnection)
                    "Songs" -> SongsTabContent(nestedScrollConnection, viewModel)
                    "Albums" -> AlbumsTabContent(nestedScrollConnection)
                    "Artists" -> ArtistsTabContent(nestedScrollConnection)
                    "Recap" -> RecapTabContent(nestedScrollConnection, viewModel, onNavigateToExplore)
                    "Device Files" -> DeviceFilesContent(viewModel, fragmentManager, onEditSong, deviceFilesState, scope)
                    "" -> UnifiedLibraryContent(nestedScrollConnection)
                }
            }
        }

        // Overlay AccountScreen
        AnimatedVisibility(
            visible = showAccountScreen && accountViewModel != null,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            if (accountViewModel != null) {
                AccountScreen(
                    viewModel = accountViewModel,
                    onBack = { showAccountScreen = false },
                    onSongClick = { song, queue, index ->
                        exploreViewModel?.playOnlineSongWithQueue(song, queue, index)
                    },
                    onNavigateToSignIn = {
                        showAccountScreen = false
                        mainActivity?.navigateToGoogleSignIn()
                    }
                )
            }
        }

        // Overlay HistoryScreen
        AnimatedVisibility(
            visible = showHistoryScreen,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            HistoryScreen(
                history = history,
                currentOnlineSong = currentOnlineSong,
                isLoadingStream = isLoadingStream,
                isRefreshing = accountViewModel?.isLoading?.collectAsStateWithLifecycle()?.value == true,
                onRefresh = { accountViewModel?.refreshAll(force = true) },
                onBack = { showHistoryScreen = false },
                onSongClick = { song, queue, index ->
                    exploreViewModel?.playOnlineSongWithQueue(song, queue, index)
                },
                onSongMenuClick = { song ->
                    selectedSongForMenu = song
                }
            )
        }

        // Song 3-Dot Menu Bottom Sheet
        selectedSongForMenu?.let { song ->
            val isPinned = exploreViewModel?.uiState?.collectAsState()?.value?.pinnedSpeedDialIds?.contains(song.videoId) == true
            if (exploreViewModel != null) {
                OnlineSongBottomSheet(
                    song = song,
                    isPinned = isPinned,
                    onDismissRequest = { selectedSongForMenu = null },
                    playerSharedViewModel = viewModel,
                    exploreViewModel = exploreViewModel,
                    onPlaylistAddClick = { onlineSongItem ->
                        songToAddPlaylist = onlineSongItem
                        showAddToPlaylistDialog = true
                    },
                    onViewCreditsClick = { s ->
                        showCreditsForSong = s
                    }
                )
            }
        }

        if (showAddToPlaylistDialog && songToAddPlaylist != null) {
            LocalPlaylistPickerDialog(
                playlists = localPlaylists,
                selectedSong = songToAddPlaylist,
                onCreateNew = {
                    showCreatePlaylistDialog = true
                    showAddToPlaylistDialog = false
                },
                onPlaylistSelected = { playlist ->
                    viewModel.addSongToLocalPlaylist(playlist.id, songToAddPlaylist!!)
                    showAddToPlaylistDialog = false
                    songToAddPlaylist = null
                    com.lumen.audio.ui.SnackbarController.showMessage("Added to playlist: ${playlist.title}")
                },
                onDismiss = {
                    showAddToPlaylistDialog = false
                    songToAddPlaylist = null
                }
            )
        }

        if (showCreatePlaylistDialog) {
            CreateLocalPlaylistDialog(
                onConfirm = { name ->
                    viewModel.createLocalPlaylist(name)
                    showCreatePlaylistDialog = false
                    showAddToPlaylistDialog = true
                },
                onDismiss = {
                    showCreatePlaylistDialog = false
                    showAddToPlaylistDialog = true
                }
            )
        }

        // Overlay SongCreditsScreen
        AnimatedVisibility(
            visible = showCreditsForSong != null,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            showCreditsForSong?.let { song ->
                SongCreditsScreen(
                    song = song,
                    onArtistClick = { name ->
                        showCreditsForSong = null
                        mainActivity?.showArtistPage(null, name)
                    },
                    onBack = { showCreditsForSong = null }
                )
            }
        }
    }
}
}

@Composable
private fun DeviceFilesSearch(
    input: androidx.compose.runtime.MutableState<String>,
    onQueryChange: (String) -> Unit
) {
    OutlinedTextField(
        value = input.value,
        onValueChange = { input.value = it; onQueryChange(it) },
        placeholder = { Text("Search local songs...") },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = {
            if (input.value.isNotEmpty()) {
                IconButton(onClick = { input.value = ""; onQueryChange("") }) {
                    Icon(Icons.Default.Clear, null)
                }
            }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = CircleShape,
        singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
        )
    )
}

private class DeviceFilesState {
    val searchInput = mutableStateOf("")
    val sortOrder = mutableStateOf(SortOrder.A_Z)
    val isRefreshing = mutableStateOf(false)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceFilesContent(
    viewModel: PlayerSharedViewModel,
    fragmentManager: androidx.fragment.app.FragmentManager?,
    onEditSong: (SongItem) -> Unit,
    uiState: DeviceFilesState,
    scanScope: kotlinx.coroutines.CoroutineScope
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sharingTrack by remember { mutableStateOf<SongItem?>(null) }
    sharingTrack?.let { com.lumen.audio.ui.player.SongShareBottomSheet(it) { sharingTrack = null } }
    val searchInput = uiState.searchInput
    var isRefreshing by uiState.isRefreshing
    val localSource by viewModel.librarySourceSnapshot.collectAsStateWithLifecycle()
    val filterStore = remember(context) { ContentFilterStore.getInstance(context) }
    val filterState by filterStore.state.collectAsStateWithLifecycle()
    val filteredSource by produceState(
        PersonalizedSongs(localSource.songs), LibrarySourceKey(localSource.songs),
        filterState.blockedArtists, filterState.notInterestedIds
    ) {
        value = PersonalizedSongs(withContext(Dispatchers.Default) {
            ContentFilterStore.filterSongs(localSource.songs, filterState, { it.artist }, { it.videoId ?: it.id.toString() })
        })
    }
    val localSongs = filteredSource.songs
    // Track the wrapper by identity. A raw List can compare equal after ID-preserving metadata edits.
    val currentSource by rememberUpdatedState(filteredSource)

    // Only the text field observes keystrokes. The list observes committed snapshots.
    // Most indexed filters finish before the next frame; obsolete requests are cancelled.
    val libraryIndex by produceState<LibraryIndex?>(null, LibrarySourceKey(localSongs)) {
        value = withContext(Dispatchers.Default) { prepareLibraryIndex(localSongs) }
    }
    val activeIndex = libraryIndex?.takeIf { it.sourceSongs === localSongs }
    var prepared by remember { mutableStateOf<LibrarySnapshot?>(null) }
    val listState = rememberLazyListState()
    val requests = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    val requestSnapshot: (LibraryIndex?, SortOrder, String) -> Unit = remember(viewModel, uiState, scope, listState) {
        { index, order, query ->
            requests[0]?.cancel()
            requests[0] = null
            if (index != null) {
                fun commit(snapshot: LibrarySnapshot) {
                    if (snapshot.matches(currentSource.songs, uiState.sortOrder.value, searchInput.value)) {
                        if (prepared === snapshot) return
                        if (prepared?.searchQuery != query || prepared?.sortOrder != order) {
                            // Override key anchoring even when a filtered list starts at index zero.
                            listState.requestScrollToItem(0)
                        }
                        prepared = snapshot
                    }
                }
                val cached = index.filterCachedSnapshot(order, query, budgetNanos = 3_000_000L)
                if (cached != null) commit(cached) else {
                    requests[0] = scope.launch {
                        val snapshot = withContext(Dispatchers.Default) { index.prepare(order, query) }
                        commit(snapshot)
                    }
                }
            }
        }
    }
    val requestSearch: (String) -> Unit = remember(activeIndex, requestSnapshot) {
        { query -> requestSnapshot(activeIndex, uiState.sortOrder.value, query) }
    }
    val requestSort: (SortOrder) -> Unit = remember(activeIndex, requestSnapshot) {
        { order ->
            if (uiState.sortOrder.value != order) {
                uiState.sortOrder.value = order
                requestSnapshot(activeIndex, order, searchInput.value)
            }
        }
    }
    DisposableEffect(Unit) { onDispose { requests[0]?.cancel() } }
    // Sort and query events submit directly. Only a new source index needs an effect.
    LaunchedEffect(activeIndex) { requestSnapshot(activeIndex, uiState.sortOrder.value, searchInput.value) }
    LaunchedEffect(activeIndex) {
        val index = activeIndex ?: return@LaunchedEffect
        snapshotFlow { uiState.sortOrder.value }.collectLatest { order ->
            if (order == SortOrder.DATE_ADDED) {
                while (true) {
                    // Lazy date plans must exist before scheduling their first bucket expiry.
                    withContext(Dispatchers.Default) { index.prepare(order, "") }
                    val untilChange = index.nextDateChangeSeconds - System.currentTimeMillis() / 1000
                    delay(untilChange.coerceIn(1L, 60L) * 1000L)
                    requestSnapshot(index, order, searchInput.value)
                }
            }
        }
    }
    val displayedSnapshot = prepared
    val remove = rememberMediaDeletion { scanScope.launch { scanLocalFiles(context, viewModel, force = true) } }
    val deleteMedia by rememberUpdatedState(remove)
    val actions = remember(displayedSnapshot, viewModel, context, fragmentManager, onEditSong, scope) {
        object : LibrarySongActions {
            private fun readySnapshot() = displayedSnapshot?.takeIf {
                it.matches(currentSource.songs, uiState.sortOrder.value, searchInput.value)
            }
            override fun onClick(rowIndex: Int) {
                val snapshot = readySnapshot() ?: return
                viewModel.playQueue(snapshot.filteredSongs, snapshot.rows.songIndexAt(rowIndex))
            }
            override fun onQueueNext(song: SongItem) {
                if (readySnapshot() != null) {
                    viewModel.addToQueueNext(song)
                    scope.launch {
                        com.lumen.audio.ui.SnackbarController.showMessage("Playing next: ${song.title}")
                    }
                }
            }
            override fun onQueue(song: SongItem) {
                if (readySnapshot() != null) {
                    viewModel.addToQueue(song)
                    scope.launch {
                        com.lumen.audio.ui.SnackbarController.showMessage("Added to queue: ${song.title}")
                    }
                }
            }
            override fun onLongClick(rowIndex: Int) {
                val snapshot = readySnapshot() ?: return
                onCollectionLongClick(snapshot.filteredSongs, snapshot.rows.songIndexAt(rowIndex))
            }
            override fun onCollectionLongClick(songs: List<SongItem>, index: Int) {
                if (readySnapshot() == null) return
                val song = songs.getOrNull(index) ?: return
                val bs = SongActionsBottomSheet.newInstance(song)
                bs.setActionListener(object : SongActionsBottomSheet.ActionListener {
                    override fun onPlay(song: SongItem) {
                        viewModel.playQueue(songs, index)
                    }
                    override fun onPlayNext(song: SongItem) {
                        viewModel.addToQueueNext(song)
                        scope.launch {
                            com.lumen.audio.ui.SnackbarController.showMessage("Playing next: ${song.title}")
                        }
                    }
                    override fun onAddToQueue(song: SongItem) {
                        viewModel.addToQueue(song)
                        scope.launch {
                            com.lumen.audio.ui.SnackbarController.showMessage("Added to queue: ${song.title}")
                        }
                    }
                    override fun onDelete(song: SongItem) { deleteMedia(listOf(song.contentUri)) }
                    override fun onEdit(song: SongItem) {
                        onEditSong(song)
                    }
                    override fun onFavorite(song: SongItem, isFav: Boolean) {
                        viewModel.toggleFavorite(song.id)
                    }
                    override fun onShare(song: SongItem) {
                        if (song.contentUri.scheme == "innertube" || song.contentUri.scheme == "https") {
                            sharingTrack = song
                            return
                        }
                        try {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "audio/*"
                                putExtra(Intent.EXTRA_STREAM, song.contentUri)
                                putExtra(Intent.EXTRA_TEXT, "Listen to ${song.title}")
                            }
                            context.startActivity(Intent.createChooser(intent, "Share Song"))
                        } catch (_: Exception) {}
                    }
                })
                fragmentManager?.let { bs.show(it, "SongActionsBottomSheet") }
            }
        }
    }

    val pullToRefreshState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            if (!isRefreshing) scanScope.launch {
                isRefreshing = true
                try {
                    scanLocalFiles(context, viewModel, verifyMediaStore = true)
                } finally {
                    isRefreshing = false
                }
            }
        },
        state = pullToRefreshState,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(Modifier.fillMaxSize()) {
            DeviceFilesSearch(searchInput, requestSearch)
            DeviceCollectionBrowser(
                snapshot = displayedSnapshot,
                actions = actions,
                onPlay = { queue, index ->
                    if (displayedSnapshot?.matches(currentSource.songs, uiState.sortOrder.value, searchInput.value) == true) viewModel.playQueue(queue, index)
                },
                selectedSortOrder = uiState.sortOrder.value,
                onSortOrderChange = requestSort
            ) {
                DeviceFilesSongs(displayedSnapshot, listState, viewModel, actions, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun DeviceFilesSortControls(
    selectedOrder: androidx.compose.runtime.State<SortOrder>,
    onSort: (SortOrder) -> Unit
) {
    val sortOrder = selectedOrder.value
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SortOrder.entries.forEach { order ->
            val selected = sortOrder == order
            Box(
                Modifier.height(48.dp).selectable(
                    selected = selected,
                    role = Role.RadioButton,
                    interactionSource = null,
                    indication = null,
                    onClick = { onSort(order) }
                ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = remember(order) { order.name.replace("_", " ") },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = .12f))
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun DeviceFilesSongs(
    snapshot: LibrarySnapshot?,
    listState: LazyListState,
    viewModel: PlayerSharedViewModel,
    actions: LibrarySongActions,
    modifier: Modifier = Modifier
) {
    val favoriteIds by viewModel.favoriteSongIds.collectAsStateWithLifecycle()
    val currentSong by viewModel.currentSong.collectAsStateWithLifecycle()
    val rows = snapshot?.rows ?: LibraryRows.Empty
    val artworkPlaceholder = painterResource(R.drawable.ic_music_note)
    Box(modifier) {
        if (rows.isEmpty() && snapshot != null) {
            Text(
                text = if (snapshot.searchQuery.isNotEmpty()) "No matching songs found"
                    else "Scan device files to load songs",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center)
            )
        } else if (rows.isNotEmpty()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 160.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(
                    count = rows.size,
                    key = { rows.keyAt(it) },
                    contentType = { rows.contentTypeAt(it) }
                ) { index ->
                    when (val row = rows[index].row) {
                        is LibraryRow.Header -> Text(
                            text = row.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
                        )
                        is LibraryRow.Song -> {
                            val metadata = LibrarySongRowMetadata(
                                title = row.song.title,
                                artist = row.song.artist,
                                isExplicit = row.song.isExplicit,
                                artworkKey = row.song.getArtworkCacheKey()
                            )
                            // Keep the stable LazyColumn key but replace retained row state when
                            // ID-equal SongItem metadata changes.
                            key(metadata) {
                                LibrarySongRow(
                                    song = row.song,
                                    metadata = metadata,
                                    rowIndex = index,
                                    isPlaying = currentSong?.id == row.song.id,
                                    isFavorite = row.song.id in favoriteIds,
                                    localIndex = row.localIndex,
                                    localCount = row.groupSize,
                                    actions = actions,
                                    artworkPlaceholder = artworkPlaceholder
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UnifiedLibraryContent(
    nestedScrollConnection: androidx.compose.ui.input.nestedscroll.NestedScrollConnection
) {
    val context = LocalContext.current
    val activity = remember { getActivityFromContext(context) as? androidx.fragment.app.FragmentActivity }
    val accountViewModel = remember(activity) {
        activity?.let { ViewModelProvider(it)[AccountViewModel::class.java] }
    }
    val exploreViewModel = remember(activity) {
        activity?.let { ViewModelProvider(it)[ExploreViewModel::class.java] }
    }

    val onlinePlaylists by accountViewModel?.playlists?.collectAsStateWithLifecycle(emptyList()) ?: remember { mutableStateOf(emptyList()) }
    val onlineAlbums by accountViewModel?.albums?.collectAsStateWithLifecycle(emptyList()) ?: remember { mutableStateOf(emptyList()) }
    val onlineArtists by accountViewModel?.artists?.collectAsStateWithLifecycle(emptyList()) ?: remember { mutableStateOf(emptyList()) }
    val onlinePodcasts by accountViewModel?.podcasts?.collectAsStateWithLifecycle(emptyList()) ?: remember { mutableStateOf(emptyList()) }
    val onlineSongs by accountViewModel?.songs?.collectAsStateWithLifecycle(emptyList()) ?: remember { mutableStateOf(emptyList()) }

    LaunchedEffect(Unit) {
        accountViewModel?.refreshAll()
    }

    val unifiedItems = remember(onlinePlaylists, onlineAlbums, onlineArtists, onlinePodcasts, onlineSongs) {
        val list = mutableListOf<UnifiedLibraryItem>()

        if (onlineSongs.isNotEmpty()) {
            list.add(object : UnifiedLibraryItem {
                override val title = "Liked Songs"
                override val thumbnailUrl = onlineSongs.firstOrNull()?.thumbnailUrl
                override val subtitle = "Auto playlist • ${onlineSongs.size} songs"
                override val onClick = {
                    exploreViewModel?.cameFromLibrary = true
                    exploreViewModel?.loadPlaylist("LM")
                    navigateToExplore(activity)
                }
                override val isCircle = false
            })
        }

        onlinePlaylists.forEach { playlist ->
            list.add(object : UnifiedLibraryItem {
                override val title = playlist.title
                override val thumbnailUrl = playlist.thumbnailUrl
                override val subtitle = "Playlist" + (if (playlist.songCount?.isNotEmpty() == true) " • ${playlist.songCount}" else "")
                override val onClick = {
                    exploreViewModel?.cameFromLibrary = true
                    exploreViewModel?.loadPlaylist(playlist.playlistId)
                    navigateToExplore(activity)
                }
                override val isCircle = false
            })
        }

        onlineAlbums.forEach { album ->
            list.add(object : UnifiedLibraryItem {
                override val title = album.title
                override val thumbnailUrl = album.thumbnailUrl
                override val subtitle = "Album" + (if (album.artists.isNotEmpty()) " • ${album.artists.firstOrNull()?.name}" else "")
                override val onClick = {
                    exploreViewModel?.cameFromLibrary = true
                    exploreViewModel?.loadAlbum(album.browseId)
                    navigateToExplore(activity)
                }
                override val isCircle = false
            })
        }

        onlineArtists.forEach { artist ->
            list.add(object : UnifiedLibraryItem {
                override val title = artist.title
                override val thumbnailUrl = artist.thumbnailUrl
                override val subtitle = "Artist"
                override val onClick = {
                    exploreViewModel?.cameFromLibrary = true
                    exploreViewModel?.loadArtist(artist.browseId, artist.thumbnailUrl)
                    navigateToExplore(activity)
                }
                override val isCircle = true
            })
        }

        onlinePodcasts.forEach { podcast ->
            list.add(object : UnifiedLibraryItem {
                override val title = podcast.title
                override val thumbnailUrl = podcast.thumbnailUrl
                override val subtitle = "Podcast"
                override val onClick = {
                    exploreViewModel?.cameFromLibrary = true
                    exploreViewModel?.loadPlaylist(podcast.playlistId)
                    navigateToExplore(activity)
                }
                override val isCircle = false
            })
        }

        list.sortBy { it.title.lowercase() }
        list
    }

    if (unifiedItems.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No items found in your library", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 160.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(nestedScrollConnection)
        ) {
            itemsIndexed(
                items = unifiedItems,
                key = { index, item -> "${index}-${item.isCircle}-${item.title}-${item.subtitle}" },
                contentType = { _, item -> if (item.isCircle) "unified_artist" else "unified_card" }
            ) { _, item ->
                UnifiedLibraryCard(item)
            }
        }
    }
}

private object RecapHeroColorCache {
    private val cache = android.util.LruCache<String, Int>(64)
    fun get(key: String): Int? = cache.get(key)
    fun put(key: String, color: Int) { cache.put(key, color) }
}

private interface UnifiedLibraryItem {
    val title: String
    val thumbnailUrl: String?
    val subtitle: String
    val onClick: () -> Unit
    val isCircle: Boolean
}

@Composable
private fun UnifiedLibraryCard(item: UnifiedLibraryItem) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { item.onClick() }
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(1f)
                .fillMaxWidth()
                .clip(if (item.isCircle) CircleShape else RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            if (item.thumbnailUrl?.isNotEmpty() == true) {
                val cardRequest = com.lumen.audio.ui.rememberArtworkRequest(item.thumbnailUrl, 384)
                AsyncImage(
                    model = cardRequest,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (item.isCircle) Icons.Default.Person else Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            item.title,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            item.subtitle,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistsTabContent(
    nestedScrollConnection: androidx.compose.ui.input.nestedscroll.NestedScrollConnection,
    viewModel: PlayerSharedViewModel
) {
    val context = LocalContext.current
    val activity = remember { getActivityFromContext(context) as? androidx.fragment.app.FragmentActivity }

    val accountViewModel = remember(activity) {
        activity?.let { ViewModelProvider(it)[AccountViewModel::class.java] }
    }
    val exploreViewModel = remember(activity) {
        activity?.let { ViewModelProvider(it)[ExploreViewModel::class.java] }
    }

    val onlinePlaylists by accountViewModel?.playlists?.collectAsStateWithLifecycle(emptyList()) ?: remember { mutableStateOf(emptyList()) }
    val localPlaylists by viewModel.localPlaylistsFlow.collectAsStateWithLifecycle(emptyList())

    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var selectedLocalPlaylist by remember { mutableStateOf<PlaylistEntity?>(null) }
    var optionsFor by remember { mutableStateOf<PlaylistEntity?>(null) }
    optionsFor?.let { playlist ->
        LocalPlaylistOptions(playlist, viewModel) { optionsFor = null }
    }

    LaunchedEffect(Unit) {
        accountViewModel?.refreshAll()
    }

    if (showCreatePlaylistDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreatePlaylistDialog = false },
            title = { Text("Create New Playlist", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            viewModel.createLocalPlaylist(name)
                            showCreatePlaylistDialog = false
                        }
                    },
                    enabled = name.isNotBlank()
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylistDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    selectedLocalPlaylist?.let { playlist ->
        LocalPlaylistDetailsBottomSheet(
            playlist = playlist,
            viewModel = viewModel,
            onDismiss = { selectedLocalPlaylist = null }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // My Playlists Section Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "My Playlists",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            IconButton(onClick = { showCreatePlaylistDialog = true }) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Create Playlist",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        AddToYouTubePlaylist(emptyList(), onSaved = { accountViewModel?.loadLibrary(force = true) })

        // Local Playlists horizontal list
        if (localPlaylists.isEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp)
                    .clickable { showCreatePlaylistDialog = true },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "+ Create a playlist to get started",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(localPlaylists, key = { it.id }, contentType = { "local_playlist" }) { playlist ->
                    Column(
                        modifier = Modifier
                            .width(120.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .combinedClickable(onClick = { selectedLocalPlaylist = playlist }, onLongClick = { optionsFor = playlist })
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(96.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.PlaylistPlay,
                                null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(36.dp)
                            )
                            playlist.thumbnailUrl?.let { cover ->
                                AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            playlist.title,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            "YT Music Playlists",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(12.dp))

        if (onlinePlaylists.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text("No online playlists found", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(bottom = 160.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .nestedScroll(nestedScrollConnection)
            ) {
                items(onlinePlaylists, key = { it.playlistId }, contentType = { "online_playlist" }) { playlist ->
                    OnlinePlaylistCard(playlist, onClick = {
                        exploreViewModel?.cameFromLibrary = true
                        exploreViewModel?.loadPlaylist(playlist.playlistId)
                        navigateToExplore(activity)
                    })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocalPlaylistDetailsBottomSheet(
    playlist: PlaylistEntity,
    viewModel: PlayerSharedViewModel,
    onDismiss: () -> Unit
) {
    val songsEntity by viewModel.getSongsForLocalPlaylist(playlist.id).collectAsStateWithLifecycle(emptyList())
    val songs = remember(songsEntity) { songsEntity.map { it.toSongItem() } }
    val artworkPlaceholder = painterResource(R.drawable.ic_music_note)
    val artContext = LocalContext.current
    val artSizePx = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.roundToPx().coerceAtLeast(1) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.statusBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        playlist.title,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "${songs.size} songs",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                LocalPlaylistMenuButton(playlist, viewModel, onDismiss)
                // Delete entire playlist button
                IconButton(
                    onClick = {
                        viewModel.deleteLocalPlaylist(playlist.id)
                        onDismiss()
                    }
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Delete Playlist",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (songs.any { !it.videoId.isNullOrBlank() }) PlaylistDownloadAction(playlist.title) { songs }
            if (songs.isNotEmpty()) AddToYouTubePlaylist(songs, initialName = playlist.title)

            // Action Buttons (Play & Shuffle)
            if (songs.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.playQueue(songs, 0)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Play All")
                    }

                    OutlinedButton(
                        onClick = {
                            viewModel.playQueue(songs.shuffled(), 0)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Shuffle, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Shuffle")
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }

            // Songs List
            if (songs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "This playlist is empty",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 400.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    itemsIndexed(
                        items = songs,
                        key = { index, song -> "pl-song-${song.id}-$index" },
                        contentType = { _, _ -> "playlist_song" }
                    ) { index, song ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        viewModel.playQueue(songs, index)
                                        onDismiss()
                                    }
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Mini Thumbnail
                                val artwork = song.getArtworkModel(artSizePx)
                                val artRequest = com.lumen.audio.ui.rememberArtworkRequest(
                                    model = artwork,
                                    sizePx = artSizePx,
                                    cacheKey = song.getArtworkCacheKey()
                                )
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    AsyncImage(
                                        model = artRequest,
                                        contentDescription = null,
                                        placeholder = artworkPlaceholder,
                                        error = artworkPlaceholder,
                                        fallback = artworkPlaceholder,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                }

                                Spacer(Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        song.title,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        ArtistCredit.display(song.artist),
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                // Delete single song from playlist button
                                IconButton(
                                    onClick = {
                                        viewModel.removeSongFromLocalPlaylist(playlist.id, song.videoId ?: song.id.toString())
                                    }
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Remove song",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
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
private fun OnlinePlaylistCard(
    playlist: OnlinePlaylist,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (playlist.thumbnailUrl?.isNotEmpty() == true) {
                    AsyncImage(
                        model = com.lumen.audio.ui.rememberArtworkRequest(playlist.thumbnailUrl, 384),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.MusicNote,
                            null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(48.dp)
                        )
                    }
                }
            }
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    playlist.title,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    playlist.songCount ?: "Playlist",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun PodcastsTabContent(nestedScrollConnection: androidx.compose.ui.input.nestedscroll.NestedScrollConnection) {
    val context = LocalContext.current
    val activity = remember { getActivityFromContext(context) as? androidx.fragment.app.FragmentActivity }

    val accountViewModel = remember(activity) {
        activity?.let { ViewModelProvider(it)[AccountViewModel::class.java] }
    }
    val exploreViewModel = remember(activity) {
        activity?.let { ViewModelProvider(it)[ExploreViewModel::class.java] }
    }

    val onlinePodcasts by accountViewModel?.podcasts?.collectAsStateWithLifecycle(emptyList()) ?: remember { mutableStateOf(emptyList()) }

    LaunchedEffect(Unit) {
        accountViewModel?.refreshAll()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            "Your Subscribed Podcasts",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(12.dp))

        if (onlinePodcasts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Podcasts,
                        contentDescription = null,
                        modifier = Modifier
                            .size(80.dp)
                            .alpha(0.6f),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        "No podcasts found",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(bottom = 160.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .nestedScroll(nestedScrollConnection)
            ) {
                items(
                    items = onlinePodcasts,
                    key = { it.playlistId },
                    contentType = { "online_podcast" }
                ) { podcast ->
                    OnlinePlaylistCard(podcast, onClick = {
                        exploreViewModel?.cameFromLibrary = true
                        exploreViewModel?.loadPlaylist(podcast.playlistId)
                        navigateToExplore(activity)
                    })
                }
            }
        }
    }
}

@Composable
private fun SongsTabContent(nestedScrollConnection: androidx.compose.ui.input.nestedscroll.NestedScrollConnection, viewModel: PlayerSharedViewModel) {
    val context = LocalContext.current
    val activity = remember { getActivityFromContext(context) as? androidx.fragment.app.FragmentActivity }

    val accountViewModel = remember(activity) {
        activity?.let { ViewModelProvider(it)[AccountViewModel::class.java] }
    }

    val onlineSongs by accountViewModel?.songs?.collectAsStateWithLifecycle(emptyList()) ?: remember { mutableStateOf(emptyList()) }
    val localSource by viewModel.librarySourceSnapshot.collectAsStateWithLifecycle()
    val filterStore = remember(context) { ContentFilterStore.getInstance(context) }
    val filterState by filterStore.state.collectAsStateWithLifecycle()
    val downloads by rememberDownloadedTracks()
    var downloadedOnly by rememberSaveable { mutableStateOf(false) }
    val visibleSource by produceState(PersonalizedSongs(emptyList()), onlineSongs, LibrarySourceKey(localSource.songs), downloads, downloadedOnly, filterState) {
        value = PersonalizedSongs(withContext(Dispatchers.Default) {
            val localVideoIds = localSource.songs.mapNotNull { it.videoId }.toHashSet()
            val online = onlineSongs.asSequence()
                .filter { it.videoId !in localVideoIds }
                .filter { !downloadedOnly && !filterState.offlineOnlyMode || it.videoId in downloads }
                .map { song ->
                    SongItem.createOnlineSong(song.videoId, song.title, song.artist, downloads[song.videoId].orEmpty(),
                        song.durationMs, song.thumbnailUrl, song.artistId, song.isExplicit)
                }.toList()
            ContentFilterStore.filterSongs(localSource.songs + online, filterState,
                { it.artist }, { it.videoId ?: it.id.toString() })
        })
    }
    val visibleSongs = visibleSource.songs

    LaunchedEffect(filterState.offlineOnlyMode) {
        if (!filterState.offlineOnlyMode) accountViewModel?.refreshAll()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            "Your Songs",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        FilterChip(
            selected = downloadedOnly || filterState.offlineOnlyMode,
            onClick = { downloadedOnly = !downloadedOnly },
            enabled = !filterState.offlineOnlyMode,
            label = { Text("Downloaded") }
        )
        Spacer(modifier = Modifier.height(12.dp))

        if (visibleSongs.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text("No songs found", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            val artworkPlaceholder = painterResource(R.drawable.ic_music_note)
            val artSizePx = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.roundToPx().coerceAtLeast(1) }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .nestedScroll(nestedScrollConnection),
                contentPadding = PaddingValues(bottom = 160.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(visibleSongs, key = { index, song -> "${song.id}-$index" }, contentType = { _, _ -> "song" }) { index, song ->
                    val artwork = song.getArtworkModel(artSizePx)
                    val artRequest = com.lumen.audio.ui.rememberArtworkRequest(
                        model = artwork,
                        sizePx = artSizePx,
                        cacheKey = song.getArtworkCacheKey()
                    )
                    ListItem(
                        headlineContent = { Text(song.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(ArtistCredit.display(song.artist), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                AsyncImage(
                                    model = artRequest,
                                    contentDescription = null,
                                    placeholder = artworkPlaceholder,
                                    error = artworkPlaceholder,
                                    fallback = artworkPlaceholder,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                viewModel.playQueue(visibleSongs, index)
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun AlbumsTabContent(nestedScrollConnection: androidx.compose.ui.input.nestedscroll.NestedScrollConnection) {
    val context = LocalContext.current
    val activity = remember { getActivityFromContext(context) as? androidx.fragment.app.FragmentActivity }

    val accountViewModel = remember(activity) {
        activity?.let { ViewModelProvider(it)[AccountViewModel::class.java] }
    }
    val exploreViewModel = remember(activity) {
        activity?.let { ViewModelProvider(it)[ExploreViewModel::class.java] }
    }

    val onlineAlbums by accountViewModel?.albums?.collectAsStateWithLifecycle(emptyList()) ?: remember { mutableStateOf(emptyList()) }

    LaunchedEffect(Unit) {
        accountViewModel?.refreshAll()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            "YT Music Albums",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(12.dp))

        if (onlineAlbums.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text("No online albums found", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(bottom = 160.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .nestedScroll(nestedScrollConnection)
            ) {
                items(onlineAlbums, key = { it.browseId }, contentType = { "online_album" }) { album ->
                    OnlineAlbumCard(album, onClick = {
                        exploreViewModel?.cameFromLibrary = true
                        exploreViewModel?.loadAlbum(album.browseId)
                        navigateToExplore(activity)
                    })
                }
            }
        }
    }
}

@Composable
private fun OnlineAlbumCard(
    album: OnlineAlbum,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (album.thumbnailUrl?.isNotEmpty() == true) {
                    val albumArtRequest = com.lumen.audio.ui.rememberArtworkRequest(album.thumbnailUrl, 384)
                    AsyncImage(
                        model = albumArtRequest,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Album,
                            null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(48.dp)
                        )
                    }
                }
            }
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    album.title,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    ArtistCredit.display(album.artists.firstOrNull()?.name),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ArtistsTabContent(nestedScrollConnection: androidx.compose.ui.input.nestedscroll.NestedScrollConnection) {
    val context = LocalContext.current
    val activity = remember { getActivityFromContext(context) as? androidx.fragment.app.FragmentActivity }

    val accountViewModel = remember(activity) {
        activity?.let { ViewModelProvider(it)[AccountViewModel::class.java] }
    }
    val exploreViewModel = remember(activity) {
        activity?.let { ViewModelProvider(it)[ExploreViewModel::class.java] }
    }

    val onlineArtists by accountViewModel?.artists?.collectAsStateWithLifecycle(emptyList()) ?: remember { mutableStateOf(emptyList()) }

    LaunchedEffect(Unit) {
        accountViewModel?.refreshAll()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            "Followed Artists (YT Music)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(12.dp))

        if (onlineArtists.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text("No online artists found", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(bottom = 160.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .nestedScroll(nestedScrollConnection)
            ) {
                items(onlineArtists, key = { it.browseId }, contentType = { "online_artist" }) { artist ->
                    OnlineArtistCard(artist, onClick = {
                        exploreViewModel?.cameFromLibrary = true
                        exploreViewModel?.loadArtist(artist.browseId, artist.thumbnailUrl)
                        navigateToExplore(activity)
                    })
                }
            }
        }
    }
}

@Composable
private fun OnlineArtistCard(
    artist: OnlineArtist,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(1f)
                .fillMaxWidth()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            if (artist.thumbnailUrl?.isNotEmpty() == true) {
                val artistArtRequest = com.lumen.audio.ui.rememberArtworkRequest(artist.thumbnailUrl, 320)
                AsyncImage(
                    model = artistArtRequest,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(48.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            artist.title,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            "Artist",
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

private fun PlayerSharedViewModel.TopSongStat.toSongItem(): SongItem {
    val localId = songId.toLongOrNull()
    return if (localId != null && !thumbnailUrl.isNullOrEmpty() && !thumbnailUrl.startsWith("http")) {
        SongItem(localId, title, artist, -1L, thumbnailUrl, 0L, System.currentTimeMillis())
    } else {
        SongItem.createOnlineSong(songId, title, artist, null, 0L, thumbnailUrl)
    }
}

@Composable
private fun RecapTabContent(
    nestedScrollConnection: androidx.compose.ui.input.nestedscroll.NestedScrollConnection,
    viewModel: PlayerSharedViewModel,
    onNavigateToExplore: () -> Unit
) {
    val context = LocalContext.current
    val recap by viewModel.listeningRecapFlow.collectAsStateWithLifecycle(null)

    if (recap == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.BarChart,
                    contentDescription = "No Stats",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(64.dp)
                )
                Text(
                    text = "Your Flow is warming up",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Start playing your favorite tracks, and your listening flow highlights will appear here!",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
                androidx.compose.material3.FilledTonalButton(
                    onClick = { (context as? MainActivity)?.navigateToRecapStories() }
                ) {
                    Text("Open Recap Stories")
                }
            }
        }
    } else {
        val data = recap!!
        val rankedSongs = remember(data.topSongs) { data.topSongs.map { it.toSongItem() } }

        val heroSong = remember(data.topSongs) { data.topSongs.firstOrNull() }
        val heroArtworkModel = rankedSongs.firstOrNull()?.getArtworkModel(256)
        val heroCacheKey = remember(heroArtworkModel) { heroArtworkModel?.toString() }
        var topSongColor by remember(heroCacheKey) {
            mutableStateOf(heroCacheKey?.let(RecapHeroColorCache::get)?.let(::Color))
        }
        LaunchedEffect(heroCacheKey) {
            if (heroArtworkModel != null && heroCacheKey != null && topSongColor == null) {
                try {
                    val bitmap = withContext(Dispatchers.IO) {
                        val request = ImageRequest.Builder(context.applicationContext)
                            .data(heroArtworkModel)
                            .size(112)
                            .allowHardware(false)
                            .allowRgb565(false)
                            .build()
                        val result = context.imageLoader.execute(request)
                        ((result as? SuccessResult)?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                    }
                    if (bitmap != null) {
                        val extractedInt = withContext(Dispatchers.Default) {
                            val palette = Palette.from(bitmap).generate()
                            val vibrantColor = palette.getVibrantColor(0)
                            val dominantColor = palette.getDominantColor(0)
                            val darkVibrantColor = palette.getDarkVibrantColor(0)
                            val mutedColor = palette.getMutedColor(0)
                            val lightVibrantColor = palette.getLightVibrantColor(0)
                            when {
                                vibrantColor != 0 -> vibrantColor
                                dominantColor != 0 -> dominantColor
                                darkVibrantColor != 0 -> darkVibrantColor
                                mutedColor != 0 -> mutedColor
                                lightVibrantColor != 0 -> lightVibrantColor
                                else -> 0
                            }
                        }
                        if (extractedInt != 0) {
                            RecapHeroColorCache.put(heroCacheKey, extractedInt)
                            topSongColor = Color(extractedInt)
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.e("RecapColor", "Failed to extract color: ${e.message}")
                }
            }
        }

        LaunchedEffect(data.topArtists) {
            data.topArtists.forEach { item ->
                viewModel.resolveArtistProfileImage(item.artist)
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(nestedScrollConnection),
            contentPadding = PaddingValues(bottom = 160.dp)
        ) {
            // This Week | This Month | All Time segmented selector + hero banner (matching official 1.8.2)
            item(key = "recap-period-selector") {
                val storySource = remember(context) {
                    com.lumen.audio.ui.recap.RecapStorySource(com.lumen.audio.data.db.MusicDatabase.getDatabase(context))
                }
                var selectedPeriod by remember { mutableStateOf(com.lumen.audio.ui.recap.RecapPeriod.ALL_TIME) }
                var periodSlide by remember { mutableStateOf<com.lumen.audio.ui.recap.RecapStorySlide?>(null) }
                LaunchedEffect(storySource, selectedPeriod) {
                    storySource.observe(selectedPeriod).collect { slides ->
                        periodSlide = slides.firstOrNull { it.kind == com.lumen.audio.ui.recap.RecapSlideKind.SUMMARY }
                            ?: slides.firstOrNull()
                    }
                }
                val totalMins = periodSlide?.totalMinutes ?: data.totalMinutes.toLong()
                val hours = totalMins / 60
                val mins = totalMins % 60
                val streamTimeLabel = if (hours > 0) "${hours}h ${mins}m" else "${mins}m"
                val streakDays = periodSlide?.listeningStreakDays ?: 0
                val topArtistName = periodSlide?.topArtists?.firstOrNull()?.name ?: data.topArtists.firstOrNull()?.artist ?: "Your Top Artist"

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            com.lumen.audio.ui.recap.RecapPeriod.WEEK to "This Week",
                            com.lumen.audio.ui.recap.RecapPeriod.MONTH to "This Month",
                            com.lumen.audio.ui.recap.RecapPeriod.ALL_TIME to "All Time"
                        ).forEach { (periodOption, label) ->
                            val active = selectedPeriod == periodOption
                            Surface(
                                onClick = { selectedPeriod = periodOption },
                                shape = CircleShape,
                                color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(modifier = Modifier.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(24.dp),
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
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                                    Text(
                                        text = "${selectedPeriod.label.uppercase()} RECAP",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                                if (streakDays > 0) {
                                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                                        Text(
                                            text = "${streakDays}D STREAK",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "Your Lumen Recap is Ready",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(streamTimeLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text("Stream Time", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(topArtistName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("Top Artist", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            Button(
                                onClick = { (context as? MainActivity)?.navigateToRecapStories() },
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth().height(46.dp)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Show Recap", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Glassmorphic Summary Metrics
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Total Listening Card
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Headset,
                                contentDescription = "Minutes Played",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = "${data.totalMinutes} min",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = "Total listen time",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                            )
                        }
                    }

                    // Peak Habit Mood Card
                    val moodIconRes = when (data.peakMood) {
                        "Morning Spark" -> R.drawable.ic_morning
                        "Afternoon Groove" -> R.drawable.ic_afternoon
                        "Evening Harmony" -> R.drawable.ic_evening
                        else -> R.drawable.ic_evening
                    }
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                painter = painterResource(id = moodIconRes),
                                contentDescription = "Peak Vibe",
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = data.peakMood,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Text(
                                text = data.peakMoodDescription,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
                            )
                        }
                    }
                }
            }

            // Top Songs Ranked Shelf
            item {
                Text(
                    text = "Top Played Songs",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 24.dp, top = 28.dp, bottom = 12.dp)
                )
            }

            // Hero #1 Song Card
            if (data.topSongs.isNotEmpty()) {
                val heroSong = data.topSongs.first()
                item {
                    val cardBgColor = topSongColor ?: MaterialTheme.colorScheme.primaryContainer
                    val isDark = topSongColor?.let { 
                        (0.2126f * it.red + 0.7152f * it.green + 0.0722f * it.blue) < 0.5f 
                    } ?: true

                    val effectsSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
                    val animatedCardBgColor by animateColorAsState(
                        targetValue = cardBgColor,
                        animationSpec = effectsSpec,
                        label = "TopSongCardBgAnimation"
                    )

                    val titleColor = if (topSongColor != null) {
                        if (isDark) Color.White else Color(0xFF1C1B1F)
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }

                    val artistColor = if (topSongColor != null) {
                        if (isDark) Color.White.copy(alpha = 0.75f) else Color(0xFF1C1B1F).copy(alpha = 0.75f)
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    }

                    val playedCountColor = if (topSongColor != null) {
                        if (isDark) Color.White else Color(0xFF1C1B1F)
                    } else {
                        MaterialTheme.colorScheme.primary
                    }

                    val badgeBgColor = if (topSongColor != null) {
                        if (isDark) Color.White.copy(alpha = 0.2f) else Color.Black.copy(alpha = 0.2f)
                    } else {
                        MaterialTheme.colorScheme.primary
                    }

                    val badgeTextColor = if (topSongColor != null) {
                        if (isDark) Color.White else Color.Black
                    } else {
                        MaterialTheme.colorScheme.onPrimary
                    }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                            .clickable { viewModel.playQueue(rankedSongs, 0) },
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = animatedCardBgColor
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val heroPlaceholder = painterResource(R.drawable.ic_music_note)
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.size(110.dp),
                                elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = Alignment.Center
                                ) {
                                    AsyncImage(
                                        model = heroArtworkModel ?: heroSong.thumbnailUrl,
                                        contentDescription = "Cover Art",
                                        placeholder = heroPlaceholder,
                                        error = heroPlaceholder,
                                        fallback = heroPlaceholder,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(16.dp))

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = badgeBgColor,
                                    modifier = Modifier.wrapContentSize()
                                ) {
                                    Text(
                                        text = "YOUR #1 TRACK",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = badgeTextColor,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Text(
                                    text = heroSong.title,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = titleColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = ArtistCredit.display(heroSong.artist),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = artistColor
                                )
                                Text(
                                    text = "Played ${heroSong.count} times",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = playedCountColor
                                )
                            }
                        }
                    }
                }
            }

            // Remaining Top Songs (Ranked List)
            if (data.topSongs.size > 1) {
                itemsIndexed(
                    items = data.topSongs.drop(1),
                    key = { index, song -> "recap-top-song-${song.songId}-$index" },
                    contentType = { _, _ -> "recap_top_song" }
                ) { index, song ->
                    val rankedSong = rankedSongs.getOrNull(index + 1)
                    val rankedArtworkRequest = com.lumen.audio.ui.rememberArtworkRequest(
                        model = rankedSong?.getArtworkModel(162) ?: song.thumbnailUrl,
                        sizePx = 162,
                        cacheKey = rankedSong?.getArtworkCacheKey() ?: song.thumbnailUrl
                    )
                    val rankedPlaceholder = painterResource(R.drawable.ic_music_note)
                    ListItem(
                        headlineContent = { Text(song.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(ArtistCredit.display(song.artist), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                AsyncImage(
                                    model = rankedArtworkRequest,
                                    contentDescription = "Cover",
                                    placeholder = rankedPlaceholder,
                                    error = rankedPlaceholder,
                                    fallback = rankedPlaceholder,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        },
                        trailingContent = {
                            Text(
                                text = "${song.count} plays",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                            .clickable { viewModel.playQueue(rankedSongs, index + 1) }
                    )
                }
            }

            // Top Artists Shelf
            if (data.topArtists.isNotEmpty()) {
                item {
                    Text(
                        text = "Your Top Artists",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 24.dp, top = 24.dp, bottom = 12.dp)
                    )
                }

                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        items(
                            items = data.topArtists,
                            key = { "recap-top-artist-${it.artist}" },
                            contentType = { "recap_top_artist" }
                        ) { item ->
                            val imageUrl = viewModel.artistProfileMap[item.artist]
                            Column(
                                modifier = Modifier
                                    .width(96.dp)
                                    .clickable {
                                        onNavigateToExplore()
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(80.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (!imageUrl.isNullOrEmpty()) {
                                        AsyncImage(
                                            model = imageUrl,
                                            contentDescription = "Artist picture",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(Icons.Default.Person, null, modifier = Modifier.size(36.dp))
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = ArtistCredit.display(item.artist),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = "${item.count} songs played",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// Background scanner helper backed by incremental Room index (local_songs)
internal suspend fun scanLocalFiles(
    context: Context,
    viewModel: PlayerSharedViewModel,
    force: Boolean = false,
    verifyMediaStore: Boolean = false
): Boolean = localScanLock.withLock {
    withContext(Dispatchers.IO) {
        try {
            val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
            val hiddenFoldersSetting = prefs.getString("hidden_folders", "") ?: ""
            val hiddenFolders = hiddenFoldersSetting.split("||").filter { it.isNotEmpty() }
            val ignoreShort = prefs.getBoolean("ignore_short_audio", false)
            val minDurationMs = if (ignoreShort) prefs.getFloat("ignore_short_audio_duration", 30f).toLong() * 1000L else 0L
            val stamp = mediaScanStamp(context, hiddenFoldersSetting, minDurationMs)
            val previous = localScanCache[viewModel]
            if (!force && !verifyMediaStore && stamp != null && previous?.stamp == stamp &&
                previous.songs === viewModel.librarySourceSnapshot.value.songs
            ) return@withContext true

            val localSongDao = com.lumen.audio.data.db.MusicDatabase.getDatabase(context).localSongDao()
            val cachedEntities = localSongDao.getAll()
            val cachedById = if (cachedEntities.isEmpty()) {
                emptyMap()
            } else {
                HashMap<Long, com.lumen.audio.data.db.LocalSongEntity>(cachedEntities.size * 2).apply {
                    for (entity in cachedEntities) put(entity.mediaStoreId, entity)
                }
            }

            // Instant cold render from Room before touching MediaStore.
            var publishedCached: List<SongItem>? = null
            if (cachedEntities.isNotEmpty() && hasAudioReadPermission(context)) {
                val filteredCached = com.lumen.audio.data.library.LocalLibraryIndex.filterCached(
                    cachedEntities, hiddenFolders, minDurationMs
                )
                if (viewModel.librarySourceSnapshot.value.songs.isEmpty() && filteredCached.isNotEmpty()) {
                    withContext(Dispatchers.Main) { viewModel.setLocalSongs(filteredCached) }
                    publishedCached = filteredCached
                }
                if (!force && !verifyMediaStore && stamp != null &&
                    prefs.getString(PREF_LOCAL_SCAN_STAMP, null) == stamp.toPersistenceKey()
                ) {
                    val activeSongs = publishedCached ?: if (
                        com.lumen.audio.data.library.LocalLibraryIndex.matchesDisplayed(
                            viewModel.librarySourceSnapshot.value.songs, filteredCached
                        )
                    ) {
                        viewModel.librarySourceSnapshot.value.songs
                    } else {
                        withContext(Dispatchers.Main) { viewModel.setLocalSongs(filteredCached) }
                        filteredCached
                    }
                    localScanCache[viewModel] = LocalScanCacheEntry(stamp, activeSongs)
                    return@withContext true
                }
            }

            val proj = arrayOf(
                android.provider.MediaStore.Audio.Media._ID,
                android.provider.MediaStore.Audio.Media.TITLE,
                android.provider.MediaStore.Audio.Media.DISPLAY_NAME,
                android.provider.MediaStore.Audio.Media.ARTIST,
                android.provider.MediaStore.Audio.Media.ALBUM_ID,
                android.provider.MediaStore.Audio.Media.ALBUM,
                android.provider.MediaStore.Audio.Media.DATA,
                android.provider.MediaStore.Audio.Media.DURATION,
                android.provider.MediaStore.Audio.Media.DATE_ADDED,
                android.provider.MediaStore.Audio.Media.DATE_MODIFIED,
                android.provider.MediaStore.Audio.Media.SIZE
            ) + if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                arrayOf(android.provider.MediaStore.MediaColumns.RELATIVE_PATH) else emptyArray()

            val currentRows = ArrayList<com.lumen.audio.data.library.MediaStoreAudioRow>(cachedEntities.size.coerceAtLeast(64))
            context.contentResolver.query(
                android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                proj,
                "${android.provider.MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${android.provider.MediaStore.Audio.Media.DURATION} >= ?",
                arrayOf(minDurationMs.toString()),
                "${android.provider.MediaStore.Audio.Media.TITLE} ASC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media.TITLE)
                val nameCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media.DISPLAY_NAME)
                val relativeCol = c.getColumnIndex(android.provider.MediaStore.MediaColumns.RELATIVE_PATH)
                val artistCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media.ARTIST)
                val albumCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media.ALBUM_ID)
                val albumNameCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media.ALBUM)
                val dataCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media.DATA)
                val durCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media.DURATION)
                val dateCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media.DATE_ADDED)
                val modifiedCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media.DATE_MODIFIED)
                val sizeCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media.SIZE)
                while (c.moveToNext()) {
                    if (c.position % 128 == 0) currentCoroutineContext().ensureActive()
                    val path = c.getString(dataCol)
                    if (path != null && hiddenFolders.any { path.startsWith(it) }) {
                        continue
                    }
                    currentRows.add(
                        com.lumen.audio.data.library.MediaStoreAudioRow(
                            id = c.getLong(idCol),
                            rawTitle = c.getString(titleCol),
                            displayName = c.getString(nameCol),
                            relativePath = relativeCol.takeIf { it >= 0 }?.let(c::getString),
                            rawArtist = c.getString(artistCol),
                            albumId = c.getLong(albumCol),
                            albumName = c.getString(albumNameCol),
                            path = path,
                            duration = c.getLong(durCol),
                            dateAdded = c.getLong(dateCol),
                            dateModified = c.getLong(modifiedCol),
                            fileSize = c.getLong(sizeCol)
                        )
                    )
                }
            } ?: return@withContext false

            currentCoroutineContext().ensureActive()
            var resolvedCount = 0
            val delta = com.lumen.audio.data.library.LocalLibraryIndex.computeDelta(
                cachedById = cachedById,
                currentRows = currentRows,
                forceResolve = force
            ) { row ->
                if ((resolvedCount++ and 31) == 0) {
                    // Check thread interruption between expensive metadata reads.
                    if (Thread.currentThread().isInterrupted) throw CancellationException("Local scan interrupted")
                }
                val uri = android.content.ContentUris.withAppendedId(
                    android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    row.id
                )
                LocalSongResolver.libraryMetadata(
                    context,
                    uri,
                    row.rawTitle,
                    row.rawArtist,
                    row.path ?: row.relativePath,
                    row.displayName
                )
            }
            currentCoroutineContext().ensureActive()
            if (delta.hasChanges) {
                localSongDao.applyDelta(delta.upserts, delta.removedIds)
            }
            val displayed = viewModel.librarySourceSnapshot.value.songs
            val finalSongs = if (force || !com.lumen.audio.data.library.LocalLibraryIndex.matchesDisplayed(displayed, delta.songs)) {
                withContext(Dispatchers.Main) { viewModel.setLocalSongs(delta.songs) }
                delta.songs
            } else {
                displayed
            }
            if (stamp != null && stamp == mediaScanStamp(context, hiddenFoldersSetting, minDurationMs)) {
                localScanCache[viewModel] = LocalScanCacheEntry(stamp, finalSongs)
                prefs.edit().putString(PREF_LOCAL_SCAN_STAMP, stamp.toPersistenceKey()).apply()
            } else {
                localScanCache.remove(viewModel)
                prefs.edit().remove(PREF_LOCAL_SCAN_STAMP).apply()
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A denied or interrupted scan must not replace the current library with an empty list.
            false
        }
    }
}

private const val PREF_LOCAL_SCAN_STAMP = "local_library_scan_stamp_v1"

private fun hasAudioReadPermission(context: Context): Boolean {
    val permission = if (Build.VERSION.SDK_INT >= 33) {
        android.Manifest.permission.READ_MEDIA_AUDIO
    } else {
        android.Manifest.permission.READ_EXTERNAL_STORAGE
    }
    return androidx.core.content.ContextCompat.checkSelfPermission(context, permission) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
}

private val localScanLock = Mutex()
private val localScanCache = java.util.WeakHashMap<PlayerSharedViewModel, LocalScanCacheEntry>()
private data class LocalScanStamp(
    val version: String,
    val volumes: Map<String, Pair<String, Long>>,
    val hiddenFolders: String,
    val minDurationMs: Long
) {
    fun toPersistenceKey(): String {
        val volPart = volumes.entries.sortedBy { it.key }
            .joinToString(",") { "${it.key}=${it.value.first}:${it.value.second}" }
        return "$version|$volPart|$hiddenFolders|$minDurationMs"
    }
}
private data class LocalScanCacheEntry(val stamp: LocalScanStamp, val songs: List<SongItem>)

private fun mediaScanStamp(context: Context, hiddenFolders: String, minDurationMs: Long): LocalScanStamp? {
    // Version detects database resets; generation also detects ordinary inserts/edits/deletes.
    // Android Q lacks generation counters, so it still performs a real scan.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    return try {
        val versions = android.provider.MediaStore.getExternalVolumeNames(context).associateWith { volume ->
            android.provider.MediaStore.getVersion(context, volume) to android.provider.MediaStore.getGeneration(context, volume)
        }
        LocalScanStamp(android.provider.MediaStore.getVersion(context), versions, hiddenFolders, minDurationMs)
    } catch (_: Exception) { null }
}

private fun getActivityFromContext(context: Context): Activity? {
    var ctx = context
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

private fun navigateToExplore(activity: Activity?) {
    (activity as? MainActivity)?.showExplore()
}

/** SongItem equality compares IDs, so list publication must retain snapshot identity. */
private class PersonalizedSongs(val songs: List<SongItem>)

/** Refresh the hash map once per download preference change, never during row composition. */
@Composable
private fun rememberDownloadedTracks(): androidx.compose.runtime.State<Map<String, String>> {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("downloaded_songs", Context.MODE_PRIVATE) }
    return produceState<Map<String, String>>(emptyMap(), prefs) {
        val producer = this
        var refresh: kotlinx.coroutines.Job? = null
        fun load() {
            refresh?.cancel()
            refresh = launch {
                producer.value = withContext(Dispatchers.Default) {
                    prefs.all.entries.mapNotNull { (id, uri) ->
                        if (!id.startsWith("__") && uri is String && uri.isNotBlank()) id to uri else null
                    }.toMap(HashMap())
                }
            }
        }
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> load() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        load()
        awaitDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener); refresh?.cancel() }
    }
}
