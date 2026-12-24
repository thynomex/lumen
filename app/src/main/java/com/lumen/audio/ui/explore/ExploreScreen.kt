package com.lumen.audio.ui.explore

import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.data.innertube.toPlayableSong
import android.R.attr.translationY
import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color.alpha
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.width
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import com.lumen.audio.ui.LocalPlaylistPickerDialog
import com.lumen.audio.ui.CreateLocalPlaylistDialog
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.SearchBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumen.audio.data.personalization.ContentFilterStore
import com.lumen.audio.MainActivity
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.SearchFilter
import com.lumen.audio.data.innertube.SearchItem
import com.lumen.audio.data.innertube.UserProfile
import com.lumen.audio.model.SongItem
import com.lumen.audio.viewmodel.AccountViewModel
import com.lumen.audio.ui.theme.findActivity
import com.lumen.audio.viewmodel.ExploreViewModel
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import com.lumen.audio.viewmodel.DetailType
import kotlin.time.Duration.Companion.milliseconds

// ===== Shared Transition Locals =====

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedElementIfAvailable(key: String): Modifier {
    val sharedScope = LocalSharedTransitionScope.current
    val animatedScope = LocalAnimatedVisibilityScope.current
    return if (sharedScope != null && animatedScope != null) {
        with(sharedScope) {
            this@sharedElementIfAvailable.sharedElement(
                rememberSharedContentState(key = key),
                animatedVisibilityScope = animatedScope
            )
        }
    } else this
}

// ===== Explore Screen =====

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class,
    ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExploreScreen(
    viewModel: ExploreViewModel,
    playerSharedViewModel: PlayerSharedViewModel,
    onOpenSpotify: () -> Unit = {},
    onOpenSpotifyPlaylist: (String) -> Unit = { onOpenSpotify() },
    onNavigateToLibrary: () -> Unit = {}
) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val mainActivity = remember(context) { context.findActivity() as? MainActivity }
    val scope = rememberCoroutineScope()

    val accountVM: AccountViewModel = if (mainActivity != null) viewModel(viewModelStoreOwner = mainActivity) else viewModel()
    val userProfile by accountVM.userProfile.collectAsStateWithLifecycle()
    val accountHistory by accountVM.history.collectAsStateWithLifecycle()

    val homeState by viewModel.homeState.collectAsStateWithLifecycle()
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    val suggestionsState by viewModel.suggestionsState.collectAsStateWithLifecycle()
    val detailState by viewModel.detailState.collectAsStateWithLifecycle()
    val currentOnlineSong by viewModel.currentOnlineSong.collectAsStateWithLifecycle()
    val isLoadingStream by viewModel.isLoadingStream.collectAsStateWithLifecycle()
    val pinnedSpeedDialIds by viewModel.pinnedSpeedDialIds.collectAsStateWithLifecycle()

    val searchQuery = searchState.searchQuery
    val searchResults = searchState.searchResults
    val suggestions = suggestionsState.suggestions
    val isSearching = searchState.isSearching
    val isLoadingMoreSearch = searchState.isLoadingMoreSearch
    val loadMoreSearchError = searchState.loadMoreSearchError
    val filterStore = remember(context) { ContentFilterStore.getInstance(context) }
    val filterState by filterStore.state.collectAsStateWithLifecycle()
    val homeSections by androidx.compose.runtime.produceState(
        initialValue = homeState.homeSections,
        key1 = homeState.homeSections,
        key2 = filterState
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ContentFilterStore.filterHomeSections(homeState.homeSections, filterState)
        }
    }
    val isLoadingHome = homeState.isLoadingHome
    val currentMood = homeState.currentMood
    val error = homeState.error
    val albumDetail = detailState.albumDetail
    val artistDetail = detailState.artistDetail
    val playlistDetail = detailState.playlistDetail
    val sectionDetail = detailState.sectionDetail
    val isLoadingDetail = detailState.isLoadingDetail
    val isRefreshing = homeState.isRefreshing
    val searchHistory = suggestionsState.searchHistory
    val homeMoods = homeState.homeMoods
    val detailStack = detailState.detailStack

    var isSearchActive by remember { mutableStateOf(false) }
    var selectedSongForMenu by remember { mutableStateOf<OnlineSong?>(null) }
    var showCreditsForSong by remember { mutableStateOf<OnlineSong?>(null) }

    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var songToAddPlaylist by remember { mutableStateOf<SongItem?>(null) }
    val localPlaylists by playerSharedViewModel.localPlaylistsFlow.collectAsStateWithLifecycle(
        emptyList()
    )

    LaunchedEffect(Unit) {
        viewModel.playbackTriggerEvent.collect {
            val playbackState = viewModel.uiState.value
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
                    playerSharedViewModel.playQueue(songItems, playbackState.currentOnlineIndex)
                } else {
                    val songItem = SongItem.createOnlineSong(
                        videoId,
                        song.title,
                        song.artist,
                        "",
                        durationMs,
                        song.thumbnailUrl,
                        song.artistId,
                        song.isExplicit
                    )
                    playerSharedViewModel.playSong(songItem)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        playerSharedViewModel.currentSongIndex.collect { idx ->
            if (idx >= 0) {
                val queue = viewModel.onlineQueue.value
                if (idx < queue.size) {
                    viewModel.updateActiveSongAndIndex(idx, queue[idx])
                }
            }
        }
    }

    val homeListState = rememberLazyListState()
    val searchListState = rememberLazyListState()
    LaunchedEffect(searchQuery, searchState.searchFilter) { searchListState.scrollToItem(0) }

    val isPlayerExpanded by playerSharedViewModel.isPlayerExpanded.collectAsStateWithLifecycle()

    androidx.activity.compose.BackHandler(enabled = showCreditsForSong != null && !isPlayerExpanded) {
        showCreditsForSong = null
    }

    val prefs = remember { context.getSharedPreferences("explore_prefs", 0) }
    var lastPlayedArtist by remember { mutableStateOf(ArtistCredit.known(prefs.getString("last_played_artist", null))) }

    DisposableEffect(context) {
        val listener =
            android.content.SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
                if (key == "last_played_artist") lastPlayedArtist =
                    ArtistCredit.known(p.getString("last_played_artist", null))
            }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val appPrefs = remember { context.getSharedPreferences("AppSettings", 0) }
    fun providerPreference() = appPrefs.getString("explore_provider_priority", null)
        ?: appPrefs.getString("explore_section_priority", "yt")
    var preferredProvider by remember { mutableStateOf(providerPreference()) }
    DisposableEffect(context) {
        val listener =
            android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == "yt_cookies") viewModel.forceReloadHomeFeed()
                if (key == "explore_provider_priority" || key == "explore_section_priority") preferredProvider = providerPreference()
            }
        appPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { appPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var isAccountVisible by rememberSaveable { mutableStateOf(false) }
    var showGenres by rememberSaveable { mutableStateOf(false) }
    var activeBrowseId by rememberSaveable { mutableStateOf<String?>(null) }
    var activeBrowseTitle by rememberSaveable { mutableStateOf<String?>(null) }

    val searchFocusSignal by viewModel.searchFocusSignal.collectAsStateWithLifecycle()
    var lastHandledFocusSignal by remember { mutableIntStateOf(searchFocusSignal) }
    LaunchedEffect(searchFocusSignal) {
        if (searchFocusSignal != lastHandledFocusSignal) {
            lastHandledFocusSignal = searchFocusSignal
            showGenres = false
            isAccountVisible = false
            isSearchActive = true
        }
    }

    val detailScreenActive = detailStack.isNotEmpty() || isLoadingDetail

    val handleDetailBack = remember(viewModel, mainActivity) {
        {
            val currentStackSize = viewModel.uiState.value.detailStack.size
            val isLastDetail = currentStackSize <= 1
            val wasFromLibrary = viewModel.cameFromLibrary && isLastDetail

            viewModel.popDetailStack()

            if (isLastDetail) {
                viewModel.cameFromLibrary = false
            }

            if (wasFromLibrary) {
                onNavigateToLibrary()
            }
        }
    }

    androidx.activity.compose.BackHandler(enabled = detailScreenActive && !isPlayerExpanded) {
        handleDetailBack()
    }

    androidx.activity.compose.BackHandler(enabled = isSearchActive && !isPlayerExpanded) {
        isSearchActive = false
    }

    androidx.activity.compose.BackHandler(enabled = searchQuery.isNotBlank() && !isPlayerExpanded) {
        viewModel.clearSearch()
    }

    androidx.activity.compose.BackHandler(enabled = isAccountVisible && !isPlayerExpanded) {
        isAccountVisible = false
    }

    LaunchedEffect(Unit) { viewModel.loadHomeFeed() }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (!isLandscape && mainActivity != null) {
                    if (consumed.y < -10f) mainActivity.hideBottomNavWithAnimation()
                    else if (consumed.y > 10f) mainActivity.showBottomNavWithAnimation()
                }
                return super.onPostScroll(consumed, available, source)
            }
        }
    }


    val screenPriority = remember {
        mapOf(
            "home" to 0,
            "genres" to 1,
            "account" to 1,
            "loading" to 2,
            "album" to 3,
            "playlist" to 3,
            "artist" to 3,
            "section" to 3,
            "credits" to 3
        )
    }

    val currentScreen =
        remember(detailStack, isLoadingDetail, isAccountVisible, showCreditsForSong, showGenres) {
            when {
                isLoadingDetail -> "loading"
                showCreditsForSong != null -> "credits"
                isAccountVisible -> "account"
                detailStack.isNotEmpty() -> {
                    when (detailStack.last()) {
                        DetailType.ALBUM -> "album"
                        DetailType.PLAYLIST -> "playlist"
                        DetailType.ARTIST -> "artist"
                        DetailType.SECTION -> "section"
                    }
                }

                showGenres -> "genres"
                else -> "home"
            }
        }

    val currentFilter by viewModel.searchFilter.collectAsStateWithLifecycle()

    val activeList = if (isSearchActive || searchQuery.isNotBlank() || searchResults.isNotEmpty()) searchListState else homeListState
    LaunchedEffect(activeList, currentScreen) {
        if (currentScreen == "home") {
            snapshotFlow { activeList.firstVisibleItemIndex > 0 || activeList.firstVisibleItemScrollOffset > 50 }
                .collect { viewModel.setScrolledDown(it) }
        } else viewModel.setScrolledDown(false)
    }
    LaunchedEffect(activeList) {
        viewModel.scrollToTop.collect { activeList.animateScrollToItem(0) }
    }
    DisposableEffect(viewModel) { onDispose { viewModel.setScrolledDown(false) } }

    val onSearchHeaderQueryChange = remember(viewModel) {
        { query: String -> viewModel.setSearchQuery(query) }
    }
    val onSearchHeaderSearch = remember(viewModel, focusManager) {
        { query: String ->
            viewModel.search(query)
            isSearchActive = false
            focusManager.clearFocus()
        }
    }
    val onSearchHeaderActiveChange = remember {
        { active: Boolean -> isSearchActive = active }
    }
    val onSearchHeaderClearHistory = remember(viewModel) {
        { viewModel.clearSearchHistory() }
    }
    val onSearchHeaderRemoveHistoryItem = remember(viewModel) {
        { item: String -> viewModel.removeFromSearchHistory(item) }
    }
    val onSearchHeaderAccountVisibleChange = remember {
        { visible: Boolean -> isAccountVisible = visible }
    }
    val onSearchHeaderMoodClick = remember(viewModel) {
        { mood: String? -> viewModel.setMood(mood) }
    }
    val onSearchHeaderFilterClick = remember(viewModel) {
        { filter: SearchFilter? -> viewModel.setSearchFilter(filter) }
    }
    val onSearchHeaderClearSearch = remember(viewModel) {
        { viewModel.clearSearch() }
    }

    val color1 = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
    val color2 = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.15f)
    val color3 = MaterialTheme.colorScheme.secondary.copy(alpha = 0.05f)
    val backgroundColor = MaterialTheme.colorScheme.background

    val gradientAlpha = androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isLoadingHome || homeSections.isEmpty()) 0f else 1f,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 1200, easing = androidx.compose.animation.core.LinearOutSlowInEasing),
        label = "GradientFadeIn"
    )

    Box(modifier = Modifier.fillMaxSize().background(backgroundColor)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(500.dp)
                .graphicsLayer {
                    val scrollY = when {
                        isSearchActive || searchQuery.isNotBlank() || searchResults.isNotEmpty() -> {
                            if (searchListState.firstVisibleItemIndex == 0) searchListState.firstVisibleItemScrollOffset else 2000
                        }
                        else -> {
                            if (homeListState.firstVisibleItemIndex == 0) homeListState.firstVisibleItemScrollOffset else 2000
                        }
                    }
                    // Smoothly fade out as you scroll down
                    val scrollAlpha = (1f - (scrollY / 600f)).coerceIn(0f, 1f)
                    alpha = scrollAlpha * gradientAlpha.value
                    // Slight parallax scroll effect
                    translationY = -scrollY * 0.1f
                }
                .background(
                    brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                        colors = listOf(
                            color1,
                            color2,
                            color3,
                            backgroundColor
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isLandscape) Modifier.padding(start = 88.dp) else Modifier)
        ) {
            if (filterState.offlineOnlyMode) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(16.dp)
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Offline Mode Active", style = MaterialTheme.typography.headlineSmall)
                        Text("Your downloaded music is ready in Library.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onNavigateToLibrary) { Text("Go to Library") }
                            TextButton(onClick = { filterStore.setOfflineOnlyMode(false) }) { Text("Go Online") }
                        }
                    }
                }
                return@Column
            }
            val spotifyVm: com.lumen.audio.viewmodel.SpotifyViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
            val spotifyAuth by spotifyVm.authState.collectAsStateWithLifecycle()
            val sessionRevision by com.lumen.audio.data.innertube.AccountManager.sessionRevision.collectAsStateWithLifecycle()
            val youtubeSignedIn = remember(context, sessionRevision) {
                com.lumen.audio.data.innertube.AccountManager.isLoggedIn(context)
            }
            val spotifyConnected = spotifyAuth == com.lumen.audio.data.spotify.SpotifyAuthState.Connected
            val spotifyFirst = prioritizeSpotify(preferredProvider, youtubeSignedIn, spotifyConnected)
            val spotifyHome by spotifyVm.homeFeed.collectAsStateWithLifecycle()
            // ===== Main Content (Now encapsulates scrolling headers) =====
            Box(modifier = Modifier.fillMaxSize().nestedScroll(nestedScrollConnection)) {
                SharedTransitionLayout {
                    CompositionLocalProvider(LocalSharedTransitionScope provides this,
                        com.lumen.audio.ui.components.LocalEnqueueSongs provides playerSharedViewModel::enqueueTracks
                    ) {
                        val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
                        val effectsSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()

                        AnimatedContent(
                            targetState = currentScreen,
                            transitionSpec = {
                                val initialWeight = screenPriority[initialState] ?: 0
                                val targetWeight = screenPriority[targetState] ?: 0

                                if (targetWeight > initialWeight) {
                                    // SLIDE PUSH: Entering from right, existing sliding out to left
                                    (slideInHorizontally(animationSpec = spatialSpec) { it } + fadeIn(
                                        effectsSpec
                                    ))
                                        .togetherWith(slideOutHorizontally(animationSpec = spatialSpec) { -it / 3 } + fadeOut(
                                            effectsSpec
                                        ))
                                } else {
                                    // SLIDE POP: Entering from left, existing sliding out to right
                                    (slideInHorizontally(animationSpec = spatialSpec) { -it / 3 } + fadeIn(
                                        effectsSpec
                                    ))
                                        .togetherWith(slideOutHorizontally(animationSpec = spatialSpec) { it } + fadeOut(
                                            effectsSpec
                                        ))
                                }
                            },
                            label = "Explore Slide Transitions"
                        ) { screen ->
                            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                when (screen) {
                                    "account" -> {
                                        AccountScreen(
                                            viewModel = accountVM,
                                            onBack = { isAccountVisible = false },
                                            onSongClick = { song, queue, index ->
                                                viewModel.playOnlineSongWithQueue(
                                                    song,
                                                    queue,
                                                    index
                                                )
                                            },
                                            onNavigateToSignIn = {
                                                mainActivity?.navigateToGoogleSignIn()
                                            }
                                        )
                                    }

                                    "loading" -> DetailScreenSkeleton()

                                    "album" -> albumDetail?.let { detail ->
                                        AlbumDetailView(
                                            albumPage = detail,
                                            onArtist = { artist ->
                                                val id = artist.id
                                                if (!id.isNullOrBlank()) viewModel.loadArtist(id)
                                                else viewModel.loadArtistByName(artist.name)
                                            },
                                            currentOnlineSong = currentOnlineSong,
                                            isLoadingStream = isLoadingStream,
                                            onBack = { handleDetailBack() },
                                            onSongClick = { song, queue, index ->
                                                viewModel.playOnlineSongWithQueue(
                                                    song,
                                                    queue,
                                                    index
                                                )
                                            },
                                            onSongMenuClick = { selectedSongForMenu = it },
                                            onStartRadioClick = { videoId ->
                                                viewModel.startRadio(
                                                    videoId
                                                )
                                            }
                                        )
                                    }

                                    "playlist" -> playlistDetail?.let { detail ->
                                        PlaylistDetailView(
                                            playlistPage = detail,
                                            onRefresh = { viewModel.loadPlaylist(detail.playlist.playlistId, replaceCurrent = true) },
                                            onMore = viewModel::loadMorePlaylist,
                                            currentOnlineSong = currentOnlineSong,
                                            isLoadingStream = isLoadingStream,
                                            onBack = { handleDetailBack() },
                                            isPaging = detailState.isPagingPlaylist,
                                            onPlay = { index, shuffle -> viewModel.playPlaylist(detail, index, shuffle, playerSharedViewModel) },
                                            onSongMenuClick = { selectedSongForMenu = it },
                                            onStartRadioClick = { videoId ->
                                                viewModel.startRadio(
                                                    videoId
                                                )
                                            }
                                        )
                                    }

                                    "artist" -> artistDetail?.let { detail ->
                                        ArtistDetailView(
                                            artistPage = detail,
                                            onCommunityRadio = viewModel::startRadioForItem,
                                            onCommunitySave = viewModel::saveItemToLibrary,
                                            currentOnlineSong = currentOnlineSong,
                                            isSubscribed = detail.artist.isSubscribed,
                                            onBack = { handleDetailBack() },
                                            onSongClick = { song, queue, index ->
                                                viewModel.playOnlineSongWithQueue(
                                                    song,
                                                    queue,
                                                    index
                                                )
                                            },
                                            onAlbumClick = { viewModel.loadAlbum(it.browseId) },
                                            onPlaylistClick = { viewModel.loadPlaylist(it.playlistId) },
                                            onArtistClick = {
                                                viewModel.loadArtist(
                                                    it.browseId,
                                                    it.thumbnailUrl
                                                )
                                            },
                                            onSongMenuClick = { selectedSongForMenu = it },
                                            onSubscribeClick = { channelId ->
                                                if (detail.artist.isSubscribed) {
                                                    viewModel.unsubscribeFromArtist(channelId)
                                                } else {
                                                    viewModel.subscribeToArtist(channelId)
                                                }
                                            },
                                            onStartRadioClick = { videoId ->
                                                viewModel.startRadio(
                                                    videoId
                                                )
                                            },
                                            onSectionClick = { browseId, params, title ->
                                                viewModel.loadSectionDetails(
                                                    browseId,
                                                    params,
                                                    title
                                                )
                                            }
                                        )
                                    }

                                    "section" -> sectionDetail?.let { detail ->
                                        SectionDetailView(
                                            section = detail,
                                            currentOnlineSong = currentOnlineSong,
                                            isLoadingStream = isLoadingStream,
                                            onBack = { handleDetailBack() },
                                            onSongClick = { song, queue, index ->
                                                viewModel.playOnlineSongWithQueue(
                                                    song,
                                                    queue,
                                                    index
                                                )
                                            },
                                            onAlbumClick = { viewModel.loadAlbum(it.browseId) },
                                            onPlaylistClick = { viewModel.loadPlaylist(it.playlistId) },
                                            onArtistClick = {
                                                viewModel.loadArtist(
                                                    it.browseId,
                                                    it.thumbnailUrl
                                                )
                                            },
                                            onSongMenuClick = { selectedSongForMenu = it },
                                            onStartRadioClick = { videoId ->
                                                viewModel.startRadio(
                                                    videoId
                                                )
                                            }
                                        )
                                    }

                                    "credits" -> showCreditsForSong?.let { s ->
                                        SongCreditsScreen(
                                            song = s,
                                            onBack = { showCreditsForSong = null },
                                            onArtistClick = { name ->
                                                showCreditsForSong = null
                                                viewModel.loadArtistByName(name)
                                            }
                                        )
                                    }

                                    "genres" -> GenresScreen(
                                        pages = viewModel.genrePages,
                                        filter = filterState,
                                        playingVideoId = currentOnlineSong?.videoId,
                                        onClose = {
                                            showGenres = false
                                            activeBrowseId = null
                                            activeBrowseTitle = null
                                        },
                                        onItem = { entry, queue ->
                                            when (entry) {
                                                is SearchItem.Album -> viewModel.loadAlbum(entry.album.browseId)
                                                is SearchItem.Artist -> viewModel.loadArtist(entry.artist.browseId, entry.artist.thumbnailUrl)
                                                is SearchItem.Playlist -> viewModel.loadPlaylist(entry.playlist.playlistId)
                                                is SearchItem.Song -> viewModel.playOnlineSongWithQueue(entry.song, queue, queue.indexOf(entry.song))
                                            }
                                        },
                                        onSongMenu = { selectedSongForMenu = it },
                                        initialBrowseId = activeBrowseId,
                                        initialTitle = activeBrowseTitle,
                                        onStartRadio = { videoId -> viewModel.startRadio(videoId) }
                                    )
                                    "home" -> Column(modifier = Modifier.fillMaxSize()) {
                                        SearchHeader(
                                            searchQuery = searchQuery,
                                            onQueryChange = onSearchHeaderQueryChange,
                                            onSearch = onSearchHeaderSearch,
                                            isSearchActive = isSearchActive,
                                            accountHistory = accountHistory,
                                            onAccountHistorySongClick = { song, queue, index ->
                                                viewModel.playOnlineSongWithQueue(
                                                    song,
                                                    queue,
                                                    index
                                                )
                                            },
                                            onSearchActiveChange = onSearchHeaderActiveChange,
                                            searchResults = searchResults,
                                            searchHistory = searchHistory,
                                            onClearSearchHistory = onSearchHeaderClearHistory,
                                            onRemoveFromSearchHistory = onSearchHeaderRemoveHistoryItem,
                                            onHistoryItemClick = onSearchHeaderSearch,
                                            suggestions = suggestions,
                                            onSuggestionClick = onSearchHeaderSearch,
                                            onAccountVisibleChange = onSearchHeaderAccountVisibleChange,
                                            userProfile = userProfile,
                                            homeMoods = homeMoods,
                                            currentMood = currentMood,
                                            onMoodClick = onSearchHeaderMoodClick,
                                            currentFilter = currentFilter,
                                            onFilterClick = onSearchHeaderFilterClick,
                                            isLandscape = isLandscape,
                                            onClearSearch = onSearchHeaderClearSearch,
                                            onOpenCategory = { browseId, categoryTitle ->
                                                isSearchActive = false
                                                activeBrowseId = browseId
                                                activeBrowseTitle = categoryTitle
                                                showGenres = true
                                            }
                                        )

                                        Box(modifier = Modifier.weight(1f)) {
                                            when {
                                                isSearching && searchResults.isEmpty() -> {
                                                    Box(
                                                        modifier = Modifier.fillMaxSize(),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Column(
                                                            horizontalAlignment = Alignment.CenterHorizontally,
                                                            verticalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            LoadingIndicator()
                                                            Text(
                                                                if (searchState.isSearchSlow) "Connection is slow. Still searching..." else "Searching...",
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                            TextButton(onClick = { viewModel.clearSearch() }) { Text("Cancel") }
                                                        }
                                                    }
                                                }

                                                searchResults.isNotEmpty() -> {
                                                    val columns = if (isLandscape) 2 else 1
                                                    val featuredTopResult = remember(searchResults, currentFilter) {
                                                        if (currentFilter == null) {
                                                            searchResults.firstOrNull { it.topResult }
                                                                ?: searchResults.firstOrNull()?.takeIf { it is SearchItem.Artist }
                                                        } else null
                                                    }
                                                    val remainingResults = remember(searchResults, featuredTopResult) {
                                                        if (featuredTopResult != null) searchResults.filterNot { it === featuredTopResult }
                                                        else searchResults
                                                    }
                                                    val searchChunks =
                                                        remember(remainingResults, columns) {
                                                            remainingResults.chunked(columns)
                                                        }

                                                    LazyColumn(
                                                        state = searchListState,
                                                        modifier = Modifier.fillMaxSize()
                                                            .background(Color.Transparent),
                                                        contentPadding = PaddingValues(bottom = 120.dp)
                                                    ) {
                                                        if (isSearching || searchState.searchError != null || searchState.showingCachedSearchResults) {
                                                            item(key = "search_status") {
                                                                Column(
                                                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                                ) {
                                                                    Text(
                                                                        text = searchState.searchError ?: when {
                                                                            searchState.isSearchSlow -> "Connection is slow. Keeping your results while searching..."
                                                                            isSearching -> "Updating results..."
                                                                            else -> "Saved results"
                                                                        },
                                                                        style = MaterialTheme.typography.bodyMedium,
                                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                    )
                                                                    if (searchState.searchError != null) {
                                                                        TextButton(onClick = { viewModel.retrySearch() }) { Text("Retry") }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        if (featuredTopResult != null) {
                                                            item(key = "featured_top_result") {
                                                                TopResultHeroCard(
                                                                    item = featuredTopResult,
                                                                    onPrimaryClick = {
                                                                        when (featuredTopResult) {
                                                                            is SearchItem.Song -> {
                                                                                val songQueue = searchResults.filterIsInstance<SearchItem.Song>().map { it.song }
                                                                                val songIndex = songQueue.indexOfFirst { it.videoId == featuredTopResult.song.videoId }.coerceAtLeast(0)
                                                                                viewModel.playOnlineSongWithQueue(featuredTopResult.song, songQueue, songIndex)
                                                                            }
                                                                            is SearchItem.Album -> viewModel.loadAlbum(featuredTopResult.album.browseId)
                                                                            is SearchItem.Artist -> viewModel.loadArtist(featuredTopResult.artist.browseId, featuredTopResult.artist.thumbnailUrl)
                                                                            is SearchItem.Playlist -> viewModel.loadPlaylist(featuredTopResult.playlist.playlistId)
                                                                        }
                                                                    },
                                                                    onMoreClick = {
                                                                        if (featuredTopResult is SearchItem.Song) {
                                                                            selectedSongForMenu = featuredTopResult.song
                                                                        }
                                                                    }
                                                                )
                                                            }
                                                            if (remainingResults.isNotEmpty()) {
                                                                item(key = "more_from_youtube_header") {
                                                                    Text(
                                                                        text = "MORE RESULTS",
                                                                        style = MaterialTheme.typography.labelMedium,
                                                                        fontWeight = FontWeight.Bold,
                                                                        letterSpacing = 1.sp,
                                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                                                    )
                                                                }
                                                            }
                                                        }
                                                        itemsIndexed(
                                                            items = searchChunks,
                                                            key = { idx, chunk ->
                                                                val baseKey =
                                                                    chunk.joinToString("-") { item ->
                                                                        when (item) {
                                                                            is SearchItem.Song -> "song-${item.song.videoId}"
                                                                            is SearchItem.Album -> "album-${item.album.browseId}"
                                                                            is SearchItem.Artist -> "artist-${item.artist.browseId}"
                                                                            is SearchItem.Playlist -> "playlist-${item.playlist.playlistId}"
                                                                        }
                                                                    }
                                                                "$idx-$baseKey"
                                                            },
                                                            contentType = { _, _ -> "search_row" }
                                                        ) { _, chunk ->
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth()
                                                                    .padding(horizontal = 8.dp),
                                                                horizontalArrangement = Arrangement.spacedBy(
                                                                    8.dp
                                                                )
                                                            ) {
                                                                chunk.forEach { item ->
                                                                    Box(
                                                                        modifier = Modifier.weight(
                                                                            1f
                                                                        )
                                                                    ) {
                                                                        SearchResultItem(
                                                                            item = item,
                                                                            isCurrentlyPlaying = when (item) {
                                                                                is SearchItem.Song -> item.song.videoId == currentOnlineSong?.videoId
                                                                                else -> false
                                                                            },
                                                                            isLoading = isLoadingStream && when (item) {
                                                                                is SearchItem.Song -> item.song.videoId == currentOnlineSong?.videoId
                                                                                else -> false
                                                                            },
                                                                            onSongMenuClick = {
                                                                                selectedSongForMenu =
                                                                                    it
                                                                            },
                                                                            onSongTouchDown = {
                                                                                playerSharedViewModel.specPrefetch(it.toPlayableSong())
                                                                            },
                                                                            onClick = {
                                                                                when (item) {
                                                                                    is SearchItem.Song -> {
                                                                                        val songQueue =
                                                                                            searchResults.filterIsInstance<SearchItem.Song>()
                                                                                                .map { it.song }
                                                                                        val songIndex =
                                                                                            songQueue.indexOfFirst { it.videoId == item.song.videoId }
                                                                                        viewModel.playOnlineSongWithQueue(
                                                                                            item.song,
                                                                                            songQueue,
                                                                                            songIndex
                                                                                        )
                                                                                    }

                                                                                    is SearchItem.Album -> viewModel.loadAlbum(
                                                                                        item.album.browseId
                                                                                    )

                                                                                    is SearchItem.Artist -> viewModel.loadArtist(
                                                                                        item.artist.browseId,
                                                                                        item.artist.thumbnailUrl
                                                                                    )

                                                                                    is SearchItem.Playlist -> viewModel.loadPlaylist(
                                                                                        item.playlist.playlistId
                                                                                    )
                                                                                }
                                                                            }
                                                                        )
                                                                    }
                                                                }
                                                                if (chunk.size < columns) {
                                                                    Spacer(
                                                                        modifier = Modifier.weight(
                                                                            1f
                                                                        )
                                                                    )
                                                                }
                                                            }
                                                        }
                                                        item {
                                                            if (isLoadingMoreSearch) {
                                                                Box(
                                                                    modifier = Modifier.fillMaxWidth()
                                                                        .padding(16.dp),
                                                                    contentAlignment = Alignment.Center
                                                                ) {
                                                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                                        LoadingIndicator(modifier = Modifier.size(32.dp))
                                                                        if (searchState.isSearchSlow) {
                                                                            Text("Connection is slow. Loading more...", style = MaterialTheme.typography.bodySmall)
                                                                        }
                                                                    }
                                                                }
                                                            } else if (loadMoreSearchError != null) {
                                                                Column(
                                                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                                                    horizontalAlignment = Alignment.CenterHorizontally
                                                                ) {
                                                                    Text(loadMoreSearchError, style = MaterialTheme.typography.bodyMedium)
                                                                    TextButton(onClick = { viewModel.retryLoadMoreResults() }) { Text("Retry") }
                                                                }
                                                            } else if (searchState.hasMoreSearchResults && !isSearching && searchState.searchError == null) {
                                                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                                                    TextButton(onClick = { viewModel.loadMoreResults() }) { Text("Load more") }
                                                                }
                                                            }
                                                        }
                                                    }
                                                    LaunchedEffect(searchListState, searchQuery, searchState.searchFilter, searchResults.size) {
                                                        snapshotFlow {
                                                            searchListState.isScrollInProgress &&
                                                                (searchListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >=
                                                                searchListState.layoutInfo.totalItemsCount - 3
                                                        }.distinctUntilChanged().collect { nearEnd ->
                                                            if (nearEnd) viewModel.loadMoreResults()
                                                        }
                                                    }
                                                }

                                                searchQuery.isNotBlank() -> {
                                                    Box(
                                                        modifier = Modifier.fillMaxSize(),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Column(
                                                            horizontalAlignment = Alignment.CenterHorizontally,
                                                            verticalArrangement = Arrangement.spacedBy(
                                                                8.dp
                                                            )
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Search,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(48.dp),
                                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                            Text(
                                                                text = searchState.searchError ?: if (searchState.hasSearched)
                                                                    "No results found for \"$searchQuery\""
                                                                else "Press Search to find music",
                                                                style = MaterialTheme.typography.bodyLarge,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                            if (searchState.searchError != null) {
                                                                TextButton(onClick = { viewModel.retrySearch() }) { Text("Retry") }
                                                            }
                                                        }
                                                    }
                                                }

                                                else -> {
                                                    val pullToRefreshState =
                                                        rememberPullToRefreshState()
                                                    PullToRefreshBox(
                                                        isRefreshing = isRefreshing,
                                                        onRefresh = { viewModel.refreshHomeFeed(); if (spotifyConnected) spotifyVm.reload() },
                                                        state = pullToRefreshState,
                                                        modifier = Modifier.fillMaxSize(),
                                                        indicator = {
                                                            PullToRefreshDefaults.LoadingIndicator(
                                                                state = pullToRefreshState,
                                                                isRefreshing = isRefreshing,
                                                                modifier = Modifier.align(Alignment.TopCenter)
                                                            )
                                                        }
                                                    ) {
                                                        when {
                                                            homeSections.isNotEmpty() || spotifyConnected -> {
                                                                LazyColumn(
                                                                    state = homeListState,
                                                                    modifier = Modifier.fillMaxSize()
                                                                        .background(Color.Transparent),
                                                                    contentPadding = PaddingValues(
                                                                        bottom = 120.dp
                                                                    )
                                                                ) {

                                                                    item(key = "welcome", contentType = "welcome") {
                                                                        Box(
                                                                            modifier = Modifier.fillMaxWidth(),
                                                                            contentAlignment = Alignment.Center
                                                                        ) {
                                                                            Box(
                                                                                modifier = if (isLandscape) Modifier.widthIn(
                                                                                    max = 600.dp
                                                                                ) else Modifier.fillMaxWidth()
                                                                            ) {
                                                                                WelcomeGreetingBanner(
                                                                                    userName = userProfile?.name
                                                                                )
                                                                            }
                                                                        }
                                                                    }
                                                                    val spotifySections: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
                                                                        if (!spotifyConnected || spotifyHome.isEmpty()) {
                                                                            item(key = "spotify-connect", contentType = "spotify") {
                                                                                com.lumen.audio.ui.spotify.SpotifyExploreBanner(onOpenSpotify)
                                                                            }
                                                                        } else {
                                                                            itemsIndexed(spotifyHome, key = { index, section -> "spotify-$index-${section.id}" },
                                                                                contentType = { _, _ -> "spotify-carousel" }) { _, section ->
                                                                                val matching by spotifyVm.matchingTrackId.collectAsStateWithLifecycle()
                                                                                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                                                                    com.lumen.audio.ui.spotify.SpotifyHomeCarousel(
                                                                                        section = section,
                                                                                        matchingTrackId = matching,
                                                                                        onOpenPlaylist = { playlistId ->
                                                                                            if (playlistId.isNotBlank()) onOpenSpotifyPlaylist(playlistId) else onOpenSpotify()
                                                                                        },
                                                                                        onPlay = { track, queue ->
                                                                                            spotifyVm.resolveAndPlayTrack(track, queue,
                                                                                                queueRevision = { playerSharedViewModel.queueRevision },
                                                                                                onAppend = { revision, songs -> playerSharedViewModel.appendToQueueIfCurrent(revision, songs) }
                                                                                            ) { songs, idx ->
                                                                                                if (songs.isNotEmpty()) playerSharedViewModel.playQueue(songs, idx)
                                                                                            }
                                                                                        },
                                                                                        viewModel = spotifyVm
                                                                                    )
                                                                                }
                                                                            }
                                                                        }
                                                                    }
                                                                    if (spotifyFirst) spotifySections()
                                                                    itemsIndexed(
                                                                        items = homeSections,
                                                                        key = { index, section -> "section-$index-${section.title}" },
                                                                        contentType = { _, section -> homeSectionLayout(section) }
                                                                    ) { _, section ->
                                                                        HomeSectionRow(
                                                                            section = section,
                                                                            onCommunityRadio = viewModel::startRadioForItem,
                                                                            onCommunitySave = viewModel::saveItemToLibrary,
                                                                            onSongTouchDown = {
                                                                                playerSharedViewModel.specPrefetch(it.toPlayableSong())
                                                                            },
                                                                            currentOnlineSong = currentOnlineSong,
                                                                            onSongClick = { song ->
                                                                                val sectionSongs =
                                                                                    section.items.filterIsInstance<SearchItem.Song>()
                                                                                        .map { it.song }
                                                                                val idx =
                                                                                    sectionSongs.indexOfFirst { it.videoId == song.videoId }
                                                                                viewModel.playOnlineSongWithQueue(
                                                                                    song,
                                                                                    sectionSongs,
                                                                                    idx
                                                                                )
                                                                            },
                                                                            onAlbumClick = {
                                                                                viewModel.loadAlbum(
                                                                                    it.browseId
                                                                                )
                                                                            },
                                                                            onArtistClick = {
                                                                                viewModel.loadArtist(
                                                                                    it.browseId,
                                                                                    it.thumbnailUrl
                                                                                )
                                                                            },
                                                                            onPlaylistClick = {
                                                                                viewModel.loadPlaylist(
                                                                                    it.playlistId
                                                                                )
                                                                            },
                                                                            onSongMenuClick = {
                                                                                selectedSongForMenu =
                                                                                    it
                                                                            },
                                                                            onSectionClick = { browseId, params, title ->
                                                                                viewModel.loadSectionDetails(
                                                                                    browseId,
                                                                                    params,
                                                                                    title
                                                                                )
                                                                            }
                                                                        )
                                                                    }
                                                                    if (!spotifyFirst) spotifySections()
                                                                    item {
                                                                        val isLoadingMore by viewModel.isLoadingMoreHome.collectAsStateWithLifecycle()
                                                                        if (isLoadingMore) {
                                                                            Box(
                                                                                modifier = Modifier.fillMaxWidth()
                                                                                    .padding(24.dp),
                                                                                contentAlignment = Alignment.Center
                                                                            ) {
                                                                                LoadingIndicator(
                                                                                    modifier = Modifier.size(
                                                                                        32.dp
                                                                                    )
                                                                                )
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                                LaunchedEffect(homeListState, homeSections.size, viewModel) {
                                                                    snapshotFlow {
                                                                        val last = homeListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
                                                                        last != null && last >= homeListState.layoutInfo.totalItemsCount - 2
                                                                    }.distinctUntilChanged().collect { nearEnd ->
                                                                        if (nearEnd) viewModel.loadMoreHomeSections()
                                                                    }
                                                                }
                                                            }

                                                            isLoadingHome -> HomeFeedSkeleton()

                                                            else -> {
                                                                Box(
                                                                    modifier = Modifier.fillMaxSize()
                                                                        .verticalScroll(
                                                                            rememberScrollState()
                                                                        ),
                                                                    contentAlignment = Alignment.Center
                                                                ) {
                                                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                                        Icon(
                                                                            Icons.Default.MusicNote,
                                                                            null,
                                                                            modifier = Modifier.size(
                                                                                64.dp
                                                                            ),
                                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                                                                alpha = 0.5f
                                                                            )
                                                                        )
                                                                        Spacer(
                                                                            modifier = Modifier.height(
                                                                                16.dp
                                                                            )
                                                                        )
                                                                        Text(
                                                                            "Search for music",
                                                                            style = MaterialTheme.typography.titleMedium,
                                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                        )
                                                                        Spacer(
                                                                            modifier = Modifier.height(
                                                                                8.dp
                                                                            )
                                                                        )
                                                                        OutlinedButton(onClick = { viewModel.refreshHomeFeed() }) {
                                                                            Text("Load Home Feed")
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Error Snackbar
                error?.let { errorMsg ->
                    Snackbar(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        action = { TextButton(onClick = { viewModel.clearError() }) { Text("OK") } }
                    ) { Text(errorMsg) }
                }

                // Song 3-Dot Menu Bottom Sheet (Premium Overhaul like YTM)
                // Song 3-Dot Menu Bottom Sheet (Premium Overhaul like YTM)
                selectedSongForMenu?.let { song ->
                    val isPinned = pinnedSpeedDialIds.contains(song.videoId)
                    OnlineSongBottomSheet(
                        song = song,
                        isPinned = isPinned,
                        onDismissRequest = { selectedSongForMenu = null },
                        playerSharedViewModel = playerSharedViewModel,
                        exploreViewModel = viewModel,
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
                    playerSharedViewModel.addSongToLocalPlaylist(playlist.id, songToAddPlaylist!!)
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
                    playerSharedViewModel.createLocalPlaylist(name)
                    showCreatePlaylistDialog = false
                    showAddToPlaylistDialog = true
                },
                onDismiss = {
                    showCreatePlaylistDialog = false
                    showAddToPlaylistDialog = true
                }
            )
        }
    }
}

    @Composable
    fun SongCreditsScreen(song: OnlineSong, onBack: () -> Unit, onArtistClick: ((String) -> Unit)? = null) {
        val configuration = LocalConfiguration.current
        val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier.fillMaxSize()
            ) {
                // Top Action Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }

                    // Mini Top Header: Circular Avatar + Artist + Info
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AsyncImage(
                                model = com.lumen.audio.ui.rememberArtworkRequest(song.thumbnailUrl, 96),
                                contentDescription = null,
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape),
                                contentScale = ContentScale.Crop
                            )
                            Text(
                                text = ArtistCredit.display(song.artist),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "Song • ${
                                java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
                            }",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Placeholder to center the middle content perfectly
                    Spacer(modifier = Modifier.size(48.dp))
                }

                val credits by androidx.compose.runtime.produceState<com.lumen.audio.data.innertube.SongCreditsData?>(null, song) {
                    value = com.lumen.audio.data.innertube.SongCreditsResolver.resolveCredits(song)
                }

                if (isLandscape) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // LEFT: Sticky Cover Art
                        Box(
                            modifier = Modifier.weight(0.45f).fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(
                                model = com.lumen.audio.ui.rememberArtworkRequest(song.thumbnailUrl, 512),
                                contentDescription = song.title,
                                modifier = Modifier
                                    .size(240.dp)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(16.dp)),
                                contentScale = ContentScale.Crop
                            )
                        }

                        // RIGHT: Scrollable Credits
                        Column(
                            modifier = Modifier
                                .weight(0.55f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 24.dp, horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(24.dp)
                        ) {
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = (-0.5).sp
                                ),
                                color = MaterialTheme.colorScheme.onBackground
                            )

                            SongCreditSections(song, credits, onArtistClick)

                            Spacer(modifier = Modifier.height(32.dp))
                        }
                    }
                } else {
                    // Scrollable Credits Body (PORTRAIT)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Spacer(modifier = Modifier.height(24.dp))

                        // Center Cover Art
                        AsyncImage(
                            model = com.lumen.audio.ui.rememberArtworkRequest(song.thumbnailUrl, 720, allowRgb565 = false),
                            contentDescription = song.title,
                            modifier = Modifier
                                .size(320.dp)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.Crop
                        )

                        Spacer(modifier = Modifier.height(32.dp))

                        // Large Bold Title
                        Text(
                            text = song.title,
                            style = MaterialTheme.typography.headlineLarge.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 34.sp,
                                letterSpacing = (-0.5).sp
                            ),
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onBackground
                        )

                        Spacer(modifier = Modifier.height(40.dp))

                        // Left-aligned dynamic section lists
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(28.dp),
                            horizontalAlignment = Alignment.Start
                        ) {
                            SongCreditSections(song, credits, onArtistClick)
                        }

                        Spacer(modifier = Modifier.height(64.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun SongCreditSections(song: OnlineSong, credits: com.lumen.audio.data.innertube.SongCreditsData?, onArtistClick: ((String) -> Unit)?) {
        CreditsTextSection("Performed by", credits?.performers ?: listOfNotNull(ArtistCredit.known(song.artist)), onArtistClick)
        if (credits == null) {
            androidx.compose.material3.LinearProgressIndicator()
            return
        }
        if (credits.writers.isNotEmpty()) CreditsTextSection("Written by", credits.writers)
        if (credits.producers.isNotEmpty()) CreditsTextSection("Produced by", credits.producers)
        credits.album?.let { CreditsTextSection("Album", listOf(it)) }
        credits.releaseDate?.let { CreditsTextSection("Released", listOf(it)) }
        if (credits.genres.isNotEmpty()) CreditsTextSection("Genres", credits.genres)
        credits.metadataProvider?.let { CreditsTextSection("Music metadata provided by", listOf(it)) }
    }

    @Composable
    fun CreditsTextSection(title: String, content: List<String>, onClick: ((String) -> Unit)? = null) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            content.forEach { item ->
                Text(
                    text = item,
                    modifier = if (onClick == null) Modifier else Modifier.clickable { onClick(item) }.padding(vertical = 6.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (onClick == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
    @Composable
    fun SearchHeader(
        searchQuery: String,
        onQueryChange: (String) -> Unit,
        onSearch: (String) -> Unit,
        isSearchActive: Boolean,
        accountHistory: List<OnlineSong>,
        onAccountHistorySongClick: (OnlineSong, List<OnlineSong>, Int) -> Unit,
        onSearchActiveChange: (Boolean) -> Unit,
        searchResults: List<SearchItem>,
        searchHistory: List<String>,
        onClearSearchHistory: () -> Unit,
        onRemoveFromSearchHistory: (String) -> Unit,
        onHistoryItemClick: (String) -> Unit,
        suggestions: List<String>,
        onSuggestionClick: (String) -> Unit,
        onAccountVisibleChange: (Boolean) -> Unit,
        userProfile: UserProfile?,
        homeMoods: List<String>,
        currentMood: String?,
        onMoodClick: (String?) -> Unit,
        currentFilter: SearchFilter?,
        onFilterClick: (SearchFilter?) -> Unit,
        isLandscape: Boolean,
        onClearSearch: () -> Unit,
        onOpenCategory: (String, String) -> Unit = { _, _ -> }
    ) {
        val voiceSearchLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                if (!spoken.isNullOrBlank()) {
                    onQueryChange(spoken)
                    onSearch(spoken)
                }
            }
        }
        val visibleSuggestions = remember(searchQuery, suggestions, searchHistory) {
            (searchHistory.filter { it.contains(searchQuery.trim(), ignoreCase = true) } + suggestions)
                .distinct().take(8)
        }
        Column(
            modifier = Modifier.then(
                if (isSearchActive) Modifier else Modifier.statusBarsPadding()
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = if (isSearchActive) 0.dp else 16.dp,
                        vertical = if (isSearchActive) 0.dp else 8.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = if (isLandscape) Alignment.Center else Alignment.CenterStart
                ) {
                    SearchBar(
                        inputField = {
                            SearchBarDefaults.InputField(
                                query = searchQuery,
                                onQueryChange = onQueryChange,
                                onSearch = onSearch,
                                expanded = isSearchActive,
                                onExpandedChange = onSearchActiveChange,
                                placeholder = {
                                    Text(
                                        "Search Music",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                leadingIcon = {
                                    when {
                                        isSearchActive -> IconButton(onClick = {
                                            onSearchActiveChange(
                                                false
                                            ); onClearSearch()
                                        }) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.ArrowBack, "Back",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }

                                        searchQuery.isNotBlank() -> IconButton(onClick = { onClearSearch() }) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.ArrowBack, "Back",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }

                                        else -> Icon(
                                            Icons.Default.Search, "Search",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                trailingIcon = {
                                    if (searchQuery.isNotBlank()) {
                                        IconButton(onClick = { onQueryChange("") }) {
                                            Icon(
                                                Icons.Default.Close, "Clear",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    } else if (isSearchActive) {
                                        IconButton(
                                            onClick = {
                                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Search Music")
                                                }
                                                runCatching { voiceSearchLauncher.launch(intent) }
                                                    .onFailure { com.lumen.audio.ui.SnackbarController.showMessage("Voice search is unavailable on this device") }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Mic,
                                                contentDescription = "Voice Search",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    } else {
                                        IconButton(
                                            onClick = { onAccountVisibleChange(true) },
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            if (userProfile?.avatarUrl != null) {
                                                AsyncImage(
                                                    model = com.lumen.audio.ui.rememberArtworkRequest(userProfile.avatarUrl, 128),
                                                    contentDescription = "Account",
                                                    modifier = Modifier
                                                        .size(28.dp)
                                                        .clip(CircleShape),
                                                    contentScale = ContentScale.Crop
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Default.AccountCircle,
                                                    contentDescription = "Account",
                                                    modifier = Modifier.size(28.dp),
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                },
                                colors = TextFieldDefaults.colors(
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                    disabledIndicatorColor = Color.Transparent,
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent
                                )
                            )
                        },
                        expanded = isSearchActive,
                        onExpandedChange = onSearchActiveChange,
                        modifier = if (isLandscape) Modifier.widthIn(max = 600.dp) else Modifier.fillMaxWidth(),
                        colors = SearchBarDefaults.colors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            dividerColor = Color.Transparent
                        )
                    ) {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            if (searchQuery.isBlank()) {
                                item(key = "search_categories_grid") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "Categories",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            SearchCategoryCard(
                                                title = "New Releases",
                                                icon = Icons.Default.MusicNote,
                                                containerColor = Color(0xFF1F2347),
                                                accentColor = Color(0xFF3E4B94),
                                                onClick = { onOpenCategory("FEmusic_new_releases_albums", "New Releases") },
                                                modifier = Modifier.weight(1f)
                                            )
                                            SearchCategoryCard(
                                                title = "Charts",
                                                icon = Icons.Rounded.TrendingUp,
                                                containerColor = Color(0xFF232230),
                                                accentColor = Color(0xFF474463),
                                                onClick = { onOpenCategory("FEmusic_charts", "Charts") },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            SearchCategoryCard(
                                                title = "Moods & Genres",
                                                icon = Icons.Rounded.Favorite,
                                                containerColor = Color(0xFF331B36),
                                                accentColor = Color(0xFF6B3770),
                                                onClick = { onOpenCategory("FEmusic_moods_and_genres", "Moods & Genres") },
                                                modifier = Modifier.weight(1f)
                                            )
                                            SearchCategoryCard(
                                                title = "Podcasts",
                                                icon = Icons.Rounded.Podcasts,
                                                containerColor = Color(0xFF29292E),
                                                accentColor = Color(0xFF494954),
                                                onClick = { onOpenCategory("FEmusic_podcasts", "Podcasts") },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                                if (searchHistory.isNotEmpty()) {
                                    item {
                                        Row(
                                            modifier = Modifier.fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Recent Searches",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            TextButton(onClick = onClearSearchHistory) { Text("Clear all") }
                                        }
                                    }
                                    items(
                                        items = searchHistory,
                                        key = { "hist-$it" },
                                        contentType = { "search_history" }
                                    ) { historyItem ->
                                        ListItem(
                                            headlineContent = { Text(historyItem) },
                                            leadingContent = { Icon(Icons.Default.History, null) },
                                            trailingContent = {
                                                IconButton(onClick = {
                                                    onRemoveFromSearchHistory(
                                                        historyItem
                                                    )
                                                }) {
                                                    Icon(
                                                        Icons.Default.Close,
                                                        "Remove",
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            },
                                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                            modifier = Modifier.clickable {
                                                onHistoryItemClick(historyItem)
                                            }
                                        )
                                    }
                                }

                                if (userProfile != null && accountHistory.isNotEmpty()) {
                                    item {
                                        Spacer(modifier = Modifier.height(16.dp))
                                        Text(
                                            text = "Recently Played (YouTube Music)",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(
                                                horizontal = 16.dp,
                                                vertical = 8.dp
                                            )
                                        )
                                    }
                                    itemsIndexed(
                                        items = accountHistory,
                                        key = { idx, song -> "acct-hist-$idx-${song.videoId}" },
                                        contentType = { _, _ -> "account_history" }
                                    ) { idx, song ->
                                        ListItem(
                                            headlineContent = {
                                                Text(
                                                    song.title,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            supportingContent = {
                                                Text(
                                                    ArtistCredit.display(song.artist),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            leadingContent = {
                                                AsyncImage(
                                                    model = com.lumen.audio.ui.rememberArtworkRequest(song.thumbnailUrl, 160),
                                                    contentDescription = null,
                                                    modifier = Modifier
                                                        .size(40.dp)
                                                        .clip(RoundedCornerShape(6.dp)),
                                                    contentScale = ContentScale.Crop
                                                )
                                            },
                                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                            modifier = Modifier.clickable {
                                                onSearchActiveChange(false)
                                                onAccountHistorySongClick(song, accountHistory, idx)
                                            }
                                        )
                                    }
                                }
                            } else {
                                val trimmedQuery = searchQuery.trim()
                                val hasExactMatch = visibleSuggestions.any { it.equals(trimmedQuery, ignoreCase = true) }
                                if (!hasExactMatch && trimmedQuery.isNotEmpty()) {
                                    item {
                                        ListItem(
                                            headlineContent = { Text("Search for \"$trimmedQuery\"") },
                                            leadingContent = { Icon(Icons.Default.Search, null) },
                                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                            modifier = Modifier.clickable { onSearch(trimmedQuery) }
                                        )
                                    }
                                }
                                items(
                                    items = visibleSuggestions,
                                    key = { "sug-$it" },
                                    contentType = { "suggestion" }
                                ) { suggestion ->
                                    ListItem(
                                        headlineContent = { Text(suggestion) },
                                        leadingContent = { Icon(Icons.Default.Search, null) },
                                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                        modifier = Modifier.clickable {
                                            onSuggestionClick(suggestion)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Category Chips — fetched from YouTube Music (hidden during active search inputs, without animations)
            if (!isSearchActive && searchQuery.isBlank() && searchResults.isEmpty() && homeMoods.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(homeMoods, key = { it }, contentType = { "mood_chip" }) { label ->
                        val selected = currentMood == label
                        FilterChip(
                            selected = selected,
                            onClick = { onMoodClick(if (selected) null else label) },
                            label = { Text(label, fontWeight = FontWeight.SemiBold) },
                            leadingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = Icons.Default.Done,
                                        contentDescription = "Selected",
                                        modifier = Modifier.size(FilterChipDefaults.IconSize)
                                    )
                                }
                            } else {
                                null
                            },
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
            }

            // Search Result Filter Chips (hidden during active search typing inputs, without animations)
            if (!isSearchActive && searchQuery.isNotBlank()) {
                val filters = remember {
                    listOf(
                        null to "All",
                        SearchFilter.SONGS to "Songs",
                        SearchFilter.ALBUMS to "Albums",
                        SearchFilter.ARTISTS to "Artists",
                        SearchFilter.PLAYLISTS to "Playlists"
                    )
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filters, key = { it.second }, contentType = { "filter_chip" }) { (filter, label) ->
                        val selected = currentFilter == filter
                        FilterChip(
                            selected = selected,
                            onClick = { onFilterClick(filter) },
                            label = { Text(label, fontWeight = FontWeight.SemiBold) },
                            leadingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = Icons.Default.Done,
                                        contentDescription = "Selected",
                                        modifier = Modifier.size(FilterChipDefaults.IconSize)
                                    )
                                }
                            } else {
                                null
                            },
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
            }
        }
    }

@Composable
private fun SearchCategoryCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    containerColor: Color,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        modifier = modifier.height(92.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(accentColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart)
            )
        }
    }
}

@Composable
private fun TopResultHeroCard(
    item: SearchItem,
    onPrimaryClick: () -> Unit,
    onMoreClick: () -> Unit
) {
    val typeLabel = when (item) {
        is SearchItem.Artist -> "Artist"
        is SearchItem.Song -> "Song"
        is SearchItem.Album -> "Album"
        is SearchItem.Playlist -> "Playlist"
    }
    val title = when (item) {
        is SearchItem.Artist -> item.artist.title
        is SearchItem.Song -> item.song.title
        is SearchItem.Album -> item.album.title
        is SearchItem.Playlist -> item.playlist.title
    }
    val subtitle = when (item) {
        is SearchItem.Artist -> listOfNotNull("Artist", item.artist.subscriberCount).joinToString(" • ")
        is SearchItem.Song -> listOfNotNull(
            ArtistCredit.known(item.song.artist)?.takeUnless { it == item.song.duration },
            item.song.duration?.takeIf { it.isNotBlank() }
        ).joinToString(" • ").ifBlank { "Song" }
        is SearchItem.Album -> listOfNotNull("Album", item.album.artists.joinToString { it.name }.ifBlank { null }, item.album.year).joinToString(" • ")
        is SearchItem.Playlist -> listOfNotNull("Playlist", item.playlist.author?.name, item.playlist.songCount?.let { "$it songs" }).joinToString(" • ")
    }
    val thumbnailUrl = when (item) {
        is SearchItem.Artist -> item.artist.thumbnailUrl
        is SearchItem.Song -> item.song.thumbnailUrl
        is SearchItem.Album -> item.album.thumbnailUrl
        is SearchItem.Playlist -> item.playlist.thumbnailUrl
    }
    val ctaLabel = when (item) {
        is SearchItem.Artist -> "View Artist"
        is SearchItem.Song -> "Play Song"
        is SearchItem.Album -> "View Album"
        is SearchItem.Playlist -> "Open Playlist"
    }

    Surface(
        onClick = onPrimaryClick,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Text(
                        text = "• TOP RESULT",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                Text(
                    text = typeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AsyncImage(
                    model = com.lumen.audio.ui.rememberArtworkRequest(thumbnailUrl, 256),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(if (item is SearchItem.Artist) CircleShape else RoundedCornerShape(14.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onPrimaryClick,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                        contentColor = MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier.weight(1f).height(46.dp)
                ) {
                    Icon(
                        imageVector = if (item is SearchItem.Artist) Icons.Default.Person else Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(ctaLabel, fontWeight = FontWeight.Bold)
                }
                if (item is SearchItem.Song) {
                    Surface(
                        onClick = onMoreClick,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.size(46.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More Options")
                        }
                    }
                }
            }
        }
    }
}
