package com.lumen.audio.viewmodel

import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.data.innertube.communityRadio
import com.lumen.audio.data.innertube.loadPlaylistPages
import com.lumen.audio.data.innertube.toPlayableSong
import com.lumen.audio.data.innertube.resolveArtist
import com.lumen.audio.data.innertube.resolveAlbum
import com.lumen.audio.data.innertube.saveCommunityItem
import com.lumen.audio.ui.SnackbarController
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import android.app.Application
import android.util.Log
import androidx.compose.runtime.Stable
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lumen.audio.data.innertube.AccountManager
import com.lumen.audio.data.innertube.AlbumPage
import com.lumen.audio.data.innertube.ArtistPage
import com.lumen.audio.data.innertube.GenrePages
import com.lumen.audio.data.innertube.HomeSection
import com.lumen.audio.data.innertube.InnerTubeClient
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.PlaylistPage
import com.lumen.audio.data.innertube.SearchFilter
import com.lumen.audio.data.innertube.SearchItem
import com.lumen.audio.data.innertube.SearchResult
import com.lumen.audio.data.innertube.YouTubeMusic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DetailType {
    ALBUM, PLAYLIST, ARTIST, SECTION
}

/**
 * ViewModel for the Explore (Online Music) tab.
 * Manages search, home feed, and online playback state.
 */
class ExploreViewModel(application: Application) : AndroidViewModel(application) {

    var cameFromLibrary: Boolean = false

    private val TAG = "ExploreViewModel"

    // ========== Unified MVI State ==========

    private val _uiState = MutableStateFlow(ExploreUiState())
    val uiState: StateFlow<ExploreUiState> = _uiState.asStateFlow()

    private val _subscriptionChanged = MutableStateFlow(false)
    val subscriptionChanged = _subscriptionChanged.asStateFlow()

    fun consumeSubscriptionChanged() {
        _subscriptionChanged.value = false
    }

    // Focused Compose state slices prevent typing/suggestion or detail updates from recomposing Home.
    val homeState: StateFlow<ExploreHomeUiState> = uiState
        .map {
            ExploreHomeUiState(
                homeSections = it.homeSections,
                homeMoods = it.homeMoods,
                currentMood = it.currentMood,
                isLoadingHome = it.isLoadingHome,
                isLoadingMoreHome = it.isLoadingMoreHome,
                isRefreshing = it.isRefreshing,
                error = it.error
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, ExploreHomeUiState())

    val searchState: StateFlow<ExploreSearchUiState> = uiState
        .map {
            ExploreSearchUiState(
                searchQuery = it.searchQuery,
                searchResults = it.searchResults,
                searchFilter = it.searchFilter,
                isSearching = it.isSearching,
                isLoadingMoreSearch = it.isLoadingMoreSearch,
                isSearchSlow = it.isSearchSlow,
                hasSearched = it.hasSearched,
                hasMoreSearchResults = it.hasMoreSearchResults,
                searchError = it.searchError,
                loadMoreSearchError = it.loadMoreSearchError,
                showingCachedSearchResults = it.showingCachedSearchResults
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, ExploreSearchUiState())

    val suggestionsState: StateFlow<ExploreSuggestionsUiState> = uiState
        .map { ExploreSuggestionsUiState(suggestions = it.suggestions, searchHistory = it.searchHistory) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, ExploreSuggestionsUiState())

    val detailState: StateFlow<ExploreDetailUiState> = uiState
        .map {
            ExploreDetailUiState(
                detailStack = it.detailStack,
                albumDetail = it.albumDetail,
                artistDetail = it.artistDetail,
                playlistDetail = it.playlistDetail,
                sectionDetail = it.sectionDetail,
                isLoadingDetail = it.isLoadingDetail,
                isPagingPlaylist = it.isPagingPlaylist
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, ExploreDetailUiState())

    val pinnedSpeedDialIds: StateFlow<Set<String>> = uiState
        .map { it.pinnedSpeedDialIds }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    // Public delegated StateFlows for external backward compatibility
    val currentOnlineSong: StateFlow<OnlineSong?> = uiState
        .map { it.currentOnlineSong }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val onlineQueue: StateFlow<List<OnlineSong>> = uiState
        .map { it.onlineQueue }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val currentOnlineIndex: StateFlow<Int> = uiState
        .map { it.currentOnlineIndex }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, -1)

    val searchFilter: StateFlow<SearchFilter?> = uiState
        .map { it.searchFilter }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val isLoadingMoreHome: StateFlow<Boolean> = uiState
        .map { it.isLoadingMoreHome }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val error: StateFlow<String?> = uiState
        .map { it.error }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val streamUrl: StateFlow<String?> = uiState
        .map { it.streamUrl }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val isLoadingStream: StateFlow<Boolean> = uiState
        .map { it.isLoadingStream }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private var homeContinuationToken: String? = null
    private var homeLoaded = false

    fun setMood(mood: String?) {
        if (_uiState.value.currentMood == mood) return
        _uiState.update { it.copy(currentMood = mood) }
        homeLoaded = false // Force reload
        loadHomeFeed()
    }

    // ========== Search History ==========

    private val prefs by lazy { application.getSharedPreferences("explore_prefs", 0) }
    private val settings by lazy { application.getSharedPreferences("AppSettings", 0) }
    private val historyPaused get() = settings.getBoolean("pause_history", false)
    private val SEARCH_HISTORY_KEY = "search_history"
    private val MAX_HISTORY = 20

    private var searchSessionRevision = AccountManager.sessionRevision.value
    private var searchController = createSearchController()
    internal val genrePages = GenrePages(viewModelScope)

    private fun createSearchController() = SearchController(
        scope = viewModelScope,
        source = object : SearchSource {
            override suspend fun search(query: String, filter: SearchFilter?): Result<SearchResult> =
                YouTubeMusic.search(query, filter)
            override suspend fun continuation(token: String): Result<SearchResult> =
                YouTubeMusic.searchContinuation(token)
            override suspend fun suggestions(query: String): Result<List<String>> =
                YouTubeMusic.searchSuggestions(query)
        },
        account = { InnerTubeClient.cookie },
        store = object : SearchResultStore {
            private val cache = FileSearchResultStore(java.io.File(getApplication<Application>().cacheDir, FileSearchResultStore.DIRECTORY_NAME))
            override suspend fun read(key: SearchCacheKey) = cache.read(key)
            override suspend fun write(key: SearchCacheKey, entry: StoredSearchResult) {
                if (!historyPaused) cache.write(key, entry)
            }
        },
        excludedSongIds = { _uiState.value.notInterestedIds },
        onStateChanged = { search ->
            _uiState.update {
                it.copy(
                    searchQuery = search.query,
                    searchFilter = search.filter,
                    searchResults = search.results,
                    suggestions = search.suggestions,
                    isSearching = search.isSearching,
                    isLoadingMoreSearch = search.isLoadingMore,
                    isSearchSlow = search.isSlow,
                    hasSearched = search.hasSearched,
                    hasMoreSearchResults = search.hasMore,
                    searchError = search.error,
                    loadMoreSearchError = search.loadMoreError,
                    showingCachedSearchResults = search.showingCachedResults
                )
            }
        }
    )

    init {
        viewModelScope.launch {
            AccountManager.sessionRevision.collect { revision ->
                if (revision != searchSessionRevision) {
                    searchSessionRevision = revision
                    // Drop results, suggestions and the controller's memory caches even when
                    // logout/login returns to the same cookie before this collector resumes.
                    searchController.clearSession()
                    searchController = createSearchController()
                    genrePages.clear()
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            loadSearchHistory()
            val speedDialSongs = getPinnedSpeedDialSongs()
            val notInterested = prefs.getStringSet("not_interested_ids", null)?.toSet() ?: emptySet()
            _uiState.update {
                it.copy(
                    pinnedSpeedDialIds = speedDialSongs.map { s -> s.videoId }.toSet(),
                    notInterestedIds = notInterested
                )
            }
        }
    }

    private fun loadSearchHistory() {
        val historyString = prefs.getString("search_history_list", null)
        if (historyString != null) {
            val list = historyString.split("\n").filter { it.isNotBlank() }
            _uiState.update { it.copy(searchHistory = list) }
        } else {
            // Fallback & migration from old set-based format
            val oldSet = prefs.getStringSet(SEARCH_HISTORY_KEY, null)
            if (oldSet != null) {
                val list = oldSet.toList()
                _uiState.update { it.copy(searchHistory = list) }
                prefs.edit {
                        putString("search_history_list", list.joinToString("\n"))
                        .remove(SEARCH_HISTORY_KEY)
                }
            } else {
                _uiState.update { it.copy(searchHistory = emptyList()) }
            }
        }
    }

    private fun addToSearchHistory(query: String) {
        if (historyPaused || query.isBlank()) return
        val current = _uiState.value.searchHistory.toMutableList()
        current.remove(query) // Remove duplicate
        current.add(0, query) // Add to top
        val trimmed = current.take(MAX_HISTORY)
        _uiState.update { it.copy(searchHistory = trimmed) }
        prefs.edit {
                putString("search_history_list", trimmed.joinToString("\n"))
            }
    }

    fun removeFromSearchHistory(query: String) {
        val current = _uiState.value.searchHistory.toMutableList()
        current.remove(query)
        _uiState.update { it.copy(searchHistory = current) }
        prefs.edit {
            putString("search_history_list", current.joinToString("\n"))
        }
    }

    fun clearSearchHistory() {
        _uiState.update { it.copy(searchHistory = emptyList()) }
        prefs.edit {
            remove("search_history_list")
                .remove(SEARCH_HISTORY_KEY)
        }
    }

    // Shared event to signal that the host fragment should propagate current state to Player service INSTANTLY!
    private val _playbackTriggerEvent = MutableSharedFlow<Unit>(replay = 0, extraBufferCapacity = 1)
    val playbackTriggerEvent = _playbackTriggerEvent.asSharedFlow()

    // ========== Search Methods ==========

    private val _searchFocusSignal = MutableStateFlow(0)
    val searchFocusSignal: StateFlow<Int> = _searchFocusSignal.asStateFlow()

    private val scrolledDown = MutableStateFlow(false)
    val isExploreScrolledDown = scrolledDown.asStateFlow()
    private val scrollRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val scrollToTop = scrollRequests.asSharedFlow()

    internal fun setScrolledDown(value: Boolean) { scrolledDown.value = value }
    fun requestScrollToTop() { scrollRequests.tryEmit(Unit) }

    fun requestOpenSearch() {
        _searchFocusSignal.value = _searchFocusSignal.value + 1
    }

    fun setSearchQuery(query: String) = searchController.setQuery(query)

    fun setSearchFilter(filter: SearchFilter?) = searchController.setFilter(filter)

    fun search(query: String) {
        if (query.isNotBlank()) addToSearchHistory(query.trim())
        searchController.search(query)
    }

    fun retrySearch() = searchController.retrySearch()

    fun loadMoreResults() = searchController.loadMore()

    fun retryLoadMoreResults() = searchController.loadMore(retry = true)

    fun clearSearch() = searchController.clear()

    // ========== Home Feed ==========

    private suspend fun getPersonalizedSections(): List<HomeSection> {
        val historyString = prefs.getString("recent_artists_list", "") ?: ""
        if (historyString.isBlank()) return emptyList()
        val artists = historyString.split("|").mapNotNull(ArtistCredit::known)
        
        val sections = mutableListOf<HomeSection>()
        val allMixedSongs = mutableListOf<SearchItem>()
        
        val results = coroutineScope {
            artists.map { artist ->
                async {
                    try {
                        YouTubeMusic.search(artist, SearchFilter.SONGS).getOrNull()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.e(TAG, "Failed to load personalized section for $artist", error)
                        null
                    }
                }
            }.awaitAll()
        }
        results.forEachIndexed { index, searchResult ->
            if (searchResult != null && searchResult.items.isNotEmpty()) {
                val artist = artists[index]
                val title = when (index) {
                    0 -> "More from $artist"
                    1 -> "Because you listened to $artist"
                    else -> "Vibes like $artist"
                }
                val shuffledItems = searchResult.items.shuffled()
                sections.add(HomeSection(title, shuffledItems.take(10)))
                allMixedSongs.addAll(shuffledItems)
            }
        }

        // Generate a combined "Your Personalized Mix" that dynamically shuffles on every refresh
        if (allMixedSongs.isNotEmpty()) {
            val shuffledMix = allMixedSongs.distinctBy { item ->
                when (item) {
                    is SearchItem.Song -> item.song.videoId
                    is SearchItem.Album -> item.album.browseId
                    is SearchItem.Artist -> item.artist.browseId
                    is SearchItem.Playlist -> item.playlist.playlistId
                }
            }.shuffled().take(12)
            
            if (shuffledMix.isNotEmpty()) {
                sections.add(0, HomeSection("Your Personalized Mix", shuffledMix))
            }
        }
        
        return sections
    }

    private fun syncCookieFromDisk() {
        val ctx = getApplication<Application>()
        val cookie = ctx.getSharedPreferences("AppSettings", 0).getString("yt_cookies", null)
        InnerTubeClient.cookie = cookie
        searchController.accountChanged()
    }

    fun forceReloadHomeFeed() {
        syncCookieFromDisk()
        homeLoaded = false
        loadHomeFeed()
    }

    private suspend fun fetchMergedHomeFeed(): List<HomeSection> = coroutineScope {
        val sections = mutableListOf<HomeSection>()
        val mood = _uiState.value.currentMood

        if (mood != null) {
            // Parallel Synthesis: Mood specific feed creation
            try {
                val playTask = async { YouTubeMusic.search(mood, SearchFilter.PLAYLISTS) }
                val songTask = async { YouTubeMusic.search("$mood music", SearchFilter.SONGS) }
                val albumTask = async { YouTubeMusic.search("$mood releases", SearchFilter.ALBUMS) }

                // Wait for all simultaneously
                val responses = awaitAll(playTask, songTask, albumTask)
                
                responses[0].onSuccess { res ->
                    if (res.items.isNotEmpty()) sections.add(HomeSection("$mood Curations", res.items.shuffled().take(12)))
                }
                responses[1].onSuccess { res ->
                    if (res.items.isNotEmpty()) sections.add(HomeSection("Top $mood Tracks", res.items.take(20)))
                }
                responses[2].onSuccess { res ->
                    if (res.items.isNotEmpty()) sections.add(HomeSection("$mood Spotlight", res.items.shuffled().take(12)))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to synthesize mood feed", e)
            }
            return@coroutineScope updateHomeSections(sections, emptyList(), _uiState.value.notInterestedIds)
        }

        // Standard Feed Scenario: Launch Parallel background queries
        val homeTask = if (InnerTubeClient.cookie != null) {
            async { YouTubeMusic.home().getOrNull() }
        } else null
        
        val exploreTask = async { YouTubeMusic.explore().getOrNull() }

        // 1. While network is running, start compiling local personalized stats (Instant CPU task)
        val localStats = getPersonalizedSections()

        // 2. Await Network streams
        val homePage = homeTask?.await()
        homeContinuationToken = homePage?.continuation
        val explorePage = exploreTask.await()

        // Extract Moods
        val allMoods = mutableListOf<String>()
        homePage?.moods?.let { allMoods.addAll(it) }
        if (allMoods.isEmpty()) {
            explorePage?.moods?.let { allMoods.addAll(it) }
        }
        if (allMoods.isNotEmpty()) {
            _uiState.update { it.copy(homeMoods = allMoods.distinct()) }
        }

        // 3. Merge Results safely in explicit priority order
        // Priority A: Personalized Home Content from YT
        homePage?.sections?.let { sections.addAll(it) }

        // Priority B: In-App Local playback analytics (Don't duplicate labels)
        localStats.forEach { sec ->
            if (sections.none { it.title.equals(sec.title, ignoreCase = true) }) {
                sections.add(sec)
            }
        }

        // Priority C: Generic trending explore feeds
        explorePage?.sections?.forEach { sec ->
            if (sections.none { it.title.equals(sec.title, ignoreCase = true) }) {
                sections.add(sec)
            }
        }

        updateHomeSections(sections, getPinnedSpeedDialSongs(), _uiState.value.notInterestedIds)
    }

    fun loadHomeFeed() {
        if (homeLoaded || _uiState.value.isLoadingHome) return

        syncCookieFromDisk() // Critical defensive hydration step
        _uiState.update { it.copy(isLoadingHome = true) }
        viewModelScope.launch {
            try {
                val mergedSections = fetchMergedHomeFeed()
                _uiState.update { it.copy(homeSections = mergedSections) }
                homeLoaded = true
            } catch (e: Exception) {
                Log.e(TAG, "Home feed error", e)
                _uiState.update { it.copy(error = e.message) }
            } finally {
                _uiState.update { it.copy(isLoadingHome = false) }
            }
        }
    }

    fun refreshHomeFeed() {
        syncCookieFromDisk()
        homeLoaded = false
        _uiState.update { it.copy(isRefreshing = true) }
        viewModelScope.launch {
            try {
                val mergedSections = fetchMergedHomeFeed()
                _uiState.update { it.copy(homeSections = mergedSections) }
                homeLoaded = true
            } catch (e: Exception) {
                Log.e(TAG, "Refresh error", e)
                _uiState.update { it.copy(error = e.message) }
            } finally {
                _uiState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    fun loadMoreHomeSections() {
        val token = homeContinuationToken ?: return
        if (_uiState.value.isLoadingHome || _uiState.value.isLoadingMoreHome) return

        _uiState.update { it.copy(isLoadingMoreHome = true) }
        viewModelScope.launch {
            try {
                val result = YouTubeMusic.homeContinuation(token)
                result.onSuccess { page ->
                    val current = _uiState.value.homeSections.toMutableList()
                    page.sections.forEach { newSec ->
                        if (current.none { it.title.equals(newSec.title, ignoreCase = true) }) {
                            current.add(newSec)
                        }
                    }
                    _uiState.update { state -> state.copy(
                        homeSections = updateHomeSections(current, getPinnedSpeedDialSongs(), state.notInterestedIds)
                    ) }
                    homeContinuationToken = page.continuation
                }
            } catch (e: Exception) {
                Log.e(TAG, "Load more home sections failed", e)
            } finally {
                _uiState.update { it.copy(isLoadingMoreHome = false) }
            }
        }
    }

    // ========== Online Playback ==========

    fun playOnlineSong(song: OnlineSong) {
        _uiState.update { 
            it.copy(
                currentOnlineSong = song,
                isLoadingStream = false,
                streamError = null
            )
        }

        // Track played artist for home feed personalization
        if (!historyPaused) ArtistCredit.known(song.artist)?.let { artist ->
            val historyString = prefs.getString("recent_artists_list", "") ?: ""
            val currentList = if (historyString.isBlank()) {
                mutableListOf()
            } else {
                historyString.split("|").mapNotNull(ArtistCredit::known).toMutableList()
            }
            currentList.remove(artist)
            currentList.add(0, artist)
            val trimmedList = currentList.take(3)
            prefs.edit {
                putString("recent_artists_list", trimmedList.joinToString("|"))
                    .putString("last_played_artist", artist) // Backwards compatibility
            }
        }

        // EXTREME LATENCY REMOVAL: Deleted explicit blocking network call! 
        // ExoPlayer uses ResolvingDataSource to resolve URIs asynchronously in the background AFTER opening the player instantly!
    }

    /**
     * Play an online song and set queue context.
     */
    fun playOnlineSongWithQueue(song: OnlineSong, queue: List<OnlineSong>, index: Int) {
        _uiState.update { 
            it.copy(
                onlineQueue = queue,
                currentOnlineIndex = index
            )
        }
        playOnlineSong(song)

        // Fire-and-forget trigger informing ExploreFragment to hand over data to main player IMMEDIATELY without waiting.
        _playbackTriggerEvent.tryEmit(Unit)

        // The playback service owns next-track preparation after current audio starts.

    }

    fun addToQueueNext(song: OnlineSong) {
        val currentQueue = _uiState.value.onlineQueue.toMutableList()
        val currentIndex = _uiState.value.currentOnlineIndex
        currentQueue.add(currentIndex + 1, song)
        _uiState.update { it.copy(onlineQueue = currentQueue) }
    }

    fun addToQueueLast(song: OnlineSong) {
        val currentQueue = _uiState.value.onlineQueue.toMutableList()
        currentQueue.add(song)
        _uiState.update { it.copy(onlineQueue = currentQueue) }
    }

    fun updateActiveSongAndIndex(index: Int, song: OnlineSong?) {
        _uiState.update { 
            it.copy(
                currentOnlineIndex = index,
                currentOnlineSong = song
            )
        }
    }

    // ========== Detail Pages ==========

    private var lookup: Job? = null

    fun loadArtistByName(artistName: String) {
        val name = ArtistCredit.known(artistName) ?: return
        resolveDetail("artist") {
            val artist = resolveArtist(name)
            return@resolveDetail { loadArtist(artist.browseId, artist.thumbnailUrl) }
        }
    }

    fun loadAlbumForSong(songTitle: String, artistName: String?, albumName: String? = null, videoId: String? = null) {
        resolveDetail("album") {
            val id = resolveAlbum(songTitle, artistName, albumName, videoId)
            return@resolveDetail { loadAlbum(id) }
        }
    }

    private fun resolveDetail(type: String, resolve: suspend () -> (() -> Unit)) {
        if (settings.getBoolean("offline_only_mode", false)) return
        lookup?.cancel()
        lookup = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingDetail = true) }
            val open = try {
                resolve()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                SnackbarController.showMessage("Couldn’t find this $type")
                return@launch
            } finally {
                _uiState.update { it.copy(isLoadingDetail = false) }
            }
            ensureActive()
            open()
        }
    }

    fun loadAlbum(browseId: String) {
        _uiState.update { it.copy(isLoadingDetail = true) }
        viewModelScope.launch {
            try {
                val result = YouTubeMusic.album(browseId)
                result.onSuccess { res ->
                    _uiState.update {
                        it.copy(
                            albumDetail = res,
                            detailStack = it.detailStack + DetailType.ALBUM
                        )
                    }
                }
                result.onFailure { _uiState.update { it.copy(error = "Failed to load album") } }
            } finally {
                _uiState.update { it.copy(isLoadingDetail = false) }
            }
        }
    }

    fun loadArtist(browseId: String, fallbackThumbnailUrl: String? = null) {
        _uiState.update { it.copy(isLoadingDetail = true) }
        viewModelScope.launch {
            try {
                val result = YouTubeMusic.artist(browseId)
                result.onSuccess { res ->
                    _uiState.update { state ->
                        val correctedThumbnailUrl = res.artist.thumbnailUrl.takeIf { !it.isNullOrBlank() } ?: fallbackThumbnailUrl
                        val updatedArtist = res.artist.copy(thumbnailUrl = correctedThumbnailUrl)
                        state.copy(
                            artistDetail = res.copy(artist = updatedArtist),
                            detailStack = state.detailStack + DetailType.ARTIST
                        )
                    }
                }
                result.onFailure { _uiState.update { it.copy(error = "Failed to load artist") } }
            } finally {
                _uiState.update { it.copy(isLoadingDetail = false) }
            }
        }
    }

    private var playlistRequest: Job? = null
    private var playlistPager: Job? = null

    fun loadPlaylist(playlistId: String, replaceCurrent: Boolean = false) {
        playlistRequest?.cancel()
        playlistPager?.cancel()
        _uiState.update { it.copy(isLoadingDetail = true) }
        playlistRequest = viewModelScope.launch {
            try {
                val result = YouTubeMusic.playlist(playlistId)
                ensureActive()
                result.onSuccess { res ->
                    _uiState.update {
                        it.copy(
                            playlistDetail = res,
                            detailStack = if (replaceCurrent && it.detailStack.lastOrNull() == DetailType.PLAYLIST) it.detailStack else it.detailStack + DetailType.PLAYLIST
                        )
                    }
                    if (res.continuation != null) loadMorePlaylist()
                }
                result.onFailure { _uiState.update { it.copy(error = "Failed to load playlist") } }
            } finally {
                _uiState.update { it.copy(isLoadingDetail = false) }
            }
        }
    }

    fun loadMorePlaylist() {
        val page = _uiState.value.playlistDetail ?: return
        if (page.continuation == null || playlistPager?.isActive == true) return
        playlistPager = viewModelScope.launch {
            _uiState.update { it.copy(isPagingPlaylist = true) }
            try {
                loadPlaylistPages(page, { token ->
                    if (settings.getBoolean("offline_only_mode", false)) throw CancellationException("Offline")
                    YouTubeMusic.playlistContinuation(token)
                }) { updated ->
                    ensureActive()
                    _uiState.update { state ->
                        if (state.playlistDetail?.playlist?.playlistId != page.playlist.playlistId) state
                        else state.copy(playlistDetail = updated)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                SnackbarController.showMessage("Couldn’t load all tracks. Retry at the end of the playlist.")
            } finally {
                _uiState.update { it.copy(isPagingPlaylist = false) }
            }
        }
    }

    /** Start immediately. A later page must never append to a replacement queue. */
    fun playPlaylist(page: PlaylistPage, index: Int, shuffle: Boolean, player: PlayerSharedViewModel) {
        val queue = if (shuffle) page.songs.shuffled() else page.songs
        val selected = queue.getOrNull(index) ?: return
        _uiState.update { it.copy(onlineQueue = queue, currentOnlineIndex = index) }
        playOnlineSong(selected)
        player.playQueue(queue.map { it.toPlayableSong() }, index)
        if (page.continuation == null) return
        val revision = player.queueRevision
        if (playlistPager?.isActive != true) loadMorePlaylist()
        viewModelScope.launch {
            var count = page.songs.size
            _uiState.map { it.playlistDetail to it.isPagingPlaylist }
                .distinctUntilChanged()
                .first { (loaded, paging) ->
                    if (loaded?.playlist?.playlistId != page.playlist.playlistId || revision != player.queueRevision) return@first true
                    val more = loaded.songs.drop(count).let { if (shuffle) it.shuffled() else it }
                    if (more.isNotEmpty()) {
                        if (!player.appendToQueueIfCurrent(revision, more.map { it.toPlayableSong() })) return@first true
                        count = loaded.songs.size
                        _uiState.update { it.copy(onlineQueue = it.onlineQueue + more) }
                    }
                    !paging
                }
        }
    }

    fun loadSectionDetails(browseId: String, params: String?, fallbackTitle: String = "Section") {
        _uiState.update { it.copy(isLoadingDetail = true) }
        viewModelScope.launch {
            try {
                val result = YouTubeMusic.section(browseId, params)
                result.onSuccess { res ->
                    _uiState.update {
                        val correctedTitle = if (res.title == "Section") fallbackTitle else res.title
                        it.copy(
                            sectionDetail = res.copy(title = correctedTitle),
                            detailStack = it.detailStack + DetailType.SECTION
                        )
                    }
                }
                result.onFailure { _uiState.update { it.copy(error = "Failed to load section") } }
            } finally {
                _uiState.update { it.copy(isLoadingDetail = false) }
            }
        }
    }
    fun popDetailStack() {
        if (playlistRequest?.isActive == true) {
            playlistRequest?.cancel()
            return
        }
        if (lookup?.isActive == true) {
            lookup?.cancel()
            return
        }
        if (_uiState.value.detailStack.lastOrNull() == DetailType.PLAYLIST) playlistPager?.cancel()
        _uiState.update { state ->
            if (state.detailStack.isEmpty()) return@update state
            val nextStack = state.detailStack.dropLast(1)
            val popped = state.detailStack.last()
            when (popped) {
                DetailType.ALBUM -> state.copy(albumDetail = null, detailStack = nextStack)
                DetailType.PLAYLIST -> state.copy(playlistDetail = null, detailStack = nextStack)
                DetailType.ARTIST -> state.copy(artistDetail = null, detailStack = nextStack)
                DetailType.SECTION -> state.copy(sectionDetail = null, detailStack = nextStack)
            }
        }
    }

    fun resetToHome() {
        lookup?.cancel()
        playlistRequest?.cancel()
        playlistPager?.cancel()
        clearSearch()
        _uiState.update { state ->
            state.copy(
                albumDetail = null,
                artistDetail = null,
                playlistDetail = null,
                sectionDetail = null,
                detailStack = emptyList(),
                searchQuery = "",
                searchResults = emptyList(),
                isSearching = false
            )
        }
        cameFromLibrary = false
    }
    // ========== Start Radio ==========

    fun saveItemToLibrary(item: SearchItem) {
        viewModelScope.launch {
            try {
                val message = saveCommunityItem(getApplication(), item)
                _subscriptionChanged.value = true
                SnackbarController.showMessage(message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                SnackbarController.showMessage("Couldn’t save this item")
            }
        }
    }

    fun startRadioForItem(item: SearchItem) {
        val seed = communityRadio(item)
        startRadio(seed.first, seed.second)
    }

    fun startRadio(videoId: String) = startRadio(videoId, "RDAMVM$videoId")

    private fun startRadio(videoId: String?, playlistId: String) {
        _uiState.update { it.copy(isLoadingStream = true) }
        viewModelScope.launch {
            try {
                val result = YouTubeMusic.startRadio(videoId, playlistId)
                result.onSuccess { radioSongs ->
                    if (radioSongs.isNotEmpty()) {
                        playOnlineSongWithQueue(radioSongs.first(), radioSongs, 0)
                    } else SnackbarController.showMessage("No station available for this item")
                }
                result.onFailure { 
                    _uiState.update { it.copy(error = "Failed to start radio") }
                }
            } finally {
                _uiState.update { it.copy(isLoadingStream = false) }
            }
        }
    }

    // ========== YouTube Playlist Management ==========

    fun subscribeToArtist(channelId: String) {
        // Optimistically update UI state
        _uiState.update { state ->
            if (state.artistDetail?.artist?.browseId == channelId) {
                state.copy(
                    artistDetail = state.artistDetail.copy(
                        artist = state.artistDetail.artist.copy(isSubscribed = true)
                    )
                )
            } else {
                state
            }
        }
        viewModelScope.launch {
            try {
                val result = YouTubeMusic.subscribeArtist(channelId)
                result.onSuccess {
                    Log.d(TAG, "Subscribed to artist $channelId")
                    _subscriptionChanged.value = true
                    _uiState.update { state ->
                        if (state.artistDetail?.artist?.browseId == channelId) {
                            state.copy(
                                artistDetail = state.artistDetail.copy(
                                    artist = state.artistDetail.artist.copy(isSubscribed = true)
                                )
                            )
                        } else {
                            state
                        }
                    }
                }
                result.onFailure { e ->
                    Log.e(TAG, "Subscribe failed, reverting", e)
                    _uiState.update { state ->
                        if (state.artistDetail?.artist?.browseId == channelId) {
                            state.copy(
                                artistDetail = state.artistDetail.copy(
                                    artist = state.artistDetail.artist.copy(isSubscribed = false)
                                )
                            )
                        } else {
                            state
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Subscribe error", e)
            }
        }
    }

    fun unsubscribeFromArtist(channelId: String) {
        // Optimistically update UI state
        _uiState.update { state ->
            if (state.artistDetail?.artist?.browseId == channelId) {
                state.copy(
                    artistDetail = state.artistDetail.copy(
                        artist = state.artistDetail.artist.copy(isSubscribed = false)
                    )
                )
            } else {
                state
            }
        }
        viewModelScope.launch {
            try {
                val result = YouTubeMusic.unsubscribeArtist(channelId)
                result.onSuccess {
                    Log.d(TAG, "Unsubscribed from artist $channelId")
                    _subscriptionChanged.value = true
                    _uiState.update { state ->
                        if (state.artistDetail?.artist?.browseId == channelId) {
                            state.copy(
                                artistDetail = state.artistDetail.copy(
                                    artist = state.artistDetail.artist.copy(isSubscribed = false)
                                )
                            )
                        } else {
                            state
                        }
                    }
                }
                result.onFailure { e ->
                    Log.e(TAG, "Unsubscribe failed, reverting", e)
                    _uiState.update { state ->
                        if (state.artistDetail?.artist?.browseId == channelId) {
                            state.copy(
                                artistDetail = state.artistDetail.copy(
                                    artist = state.artistDetail.artist.copy(isSubscribed = true)
                                )
                            )
                        } else {
                            state
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unsubscribe error", e)
            }
        }
    }



    fun clearError() {
        _uiState.update { 
            it.copy(
                error = null,
                streamError = null
            )
        }
    }

    // ========== Speed Dial & Not Interested ==========

    private val gson by lazy { com.google.gson.Gson() }
    @Volatile private var cachedSpeedDialSongs: List<OnlineSong>? = null

    fun getPinnedSpeedDialSongs(): List<OnlineSong> {
        cachedSpeedDialSongs?.let { return it }
        val json = prefs.getString("speed_dial_songs_json", null) ?: run {
            cachedSpeedDialSongs = emptyList()
            return emptyList()
        }
        val parsed = try {
            val type = object : com.google.gson.reflect.TypeToken<List<OnlineSong>>() {}.type
            gson.fromJson<List<OnlineSong>>(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        cachedSpeedDialSongs = parsed
        return parsed
    }

    private fun savePinnedSpeedDialSongs(songs: List<OnlineSong>) {
        val snapshot = songs.toList()
        cachedSpeedDialSongs = snapshot
        _uiState.update { state ->
            state.copy(
                pinnedSpeedDialIds = snapshot.map { it.videoId }.toSet(),
                homeSections = updateHomeSections(state.homeSections, snapshot, state.notInterestedIds, state.pinnedSpeedDialIds)
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.edit { putString("speed_dial_songs_json", gson.toJson(snapshot)) }
        }
    }

    fun pinToSpeedDial(song: OnlineSong) {
        val current = getPinnedSpeedDialSongs().toMutableList()
        val exists = current.any { it.videoId == song.videoId }
        if (exists) {
            current.removeAll { it.videoId == song.videoId }
            viewModelScope.launch {
                try {
                    YouTubeMusic.updateLikeStatus(song.videoId, YouTubeMusic.LikeStatus.INDIFFERENT)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to send indifferent status to YT", e)
                }
            }
        } else {
            current.add(0, song)
            viewModelScope.launch {
                try {
                    YouTubeMusic.updateLikeStatus(song.videoId, YouTubeMusic.LikeStatus.LIKE)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to send like status to YT", e)
                }
            }
        }
        savePinnedSpeedDialSongs(current)
    }

    fun setNotInterested(song: OnlineSong) {
        val current = _uiState.value.notInterestedIds.toMutableSet()
        current.add(song.videoId)
        val pinned = getPinnedSpeedDialSongs()
        _uiState.update { state -> state.copy(
            notInterestedIds = current,
            homeSections = updateHomeSections(state.homeSections, pinned, current)
        ) }
        
        prefs.edit { putStringSet("not_interested_ids", current) }

        viewModelScope.launch {
            try {
                YouTubeMusic.updateLikeStatus(song.videoId, YouTubeMusic.LikeStatus.DISLIKE)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to send not interested/dislike feedback to YouTube Music", e)
            }
        }

        searchController.removeExcludedSongs()
        
        val updatedAlbumDetail = _uiState.value.albumDetail?.let { album ->
            album.copy(songs = album.songs.filterNot { it.videoId == song.videoId })
        }
        val updatedPlaylistDetail = _uiState.value.playlistDetail?.let { playlist ->
            playlist.copy(songs = playlist.songs.filterNot { it.videoId == song.videoId })
        }

        _uiState.update { state ->
            state.copy(
                albumDetail = updatedAlbumDetail,
                playlistDetail = updatedPlaylistDetail
            )
        }
    }


}

@androidx.compose.runtime.Immutable
data class ExploreHomeUiState(
    val homeSections: List<HomeSection> = emptyList(),
    val homeMoods: List<String> = emptyList(),
    val currentMood: String? = null,
    val isLoadingHome: Boolean = false,
    val isLoadingMoreHome: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: String? = null
)

@androidx.compose.runtime.Immutable
data class ExploreSearchUiState(
    val searchQuery: String = "",
    val searchResults: List<SearchItem> = emptyList(),
    val searchFilter: SearchFilter? = null,
    val isSearching: Boolean = false,
    val isLoadingMoreSearch: Boolean = false,
    val isSearchSlow: Boolean = false,
    val hasSearched: Boolean = false,
    val hasMoreSearchResults: Boolean = false,
    val searchError: String? = null,
    val loadMoreSearchError: String? = null,
    val showingCachedSearchResults: Boolean = false
)

@androidx.compose.runtime.Immutable
data class ExploreSuggestionsUiState(
    val suggestions: List<String> = emptyList(),
    val searchHistory: List<String> = emptyList()
)

@androidx.compose.runtime.Immutable
data class ExploreDetailUiState(
    val detailStack: List<DetailType> = emptyList(),
    val albumDetail: AlbumPage? = null,
    val artistDetail: ArtistPage? = null,
    val playlistDetail: PlaylistPage? = null,
    val sectionDetail: HomeSection? = null,
    val isLoadingDetail: Boolean = false,
    val isPagingPlaylist: Boolean = false
)

@Stable
data class ExploreUiState(
    val searchQuery: String = "",
    val searchResults: List<SearchItem> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val isSearching: Boolean = false,
    val isLoadingMoreSearch: Boolean = false,
    val isSearchSlow: Boolean = false,
    val hasSearched: Boolean = false,
    val hasMoreSearchResults: Boolean = false,
    val searchError: String? = null,
    val loadMoreSearchError: String? = null,
    val showingCachedSearchResults: Boolean = false,
    val homeSections: List<HomeSection> = emptyList(),
    val isLoadingHome: Boolean = false,
    val isLoadingStream: Boolean = false,
    val currentMood: String? = null,
    val currentOnlineSong: OnlineSong? = null,
    val error: String? = null,
    val albumDetail: AlbumPage? = null,
    val artistDetail: ArtistPage? = null,
    val playlistDetail: PlaylistPage? = null,
    val sectionDetail: HomeSection? = null,
    val isLoadingDetail: Boolean = false,
    val isPagingPlaylist: Boolean = false,
    val isRefreshing: Boolean = false,
    val searchHistory: List<String> = emptyList(),
    val homeMoods: List<String> = emptyList(),
    val searchFilter: SearchFilter? = null,
    val streamUrl: String? = null,
    val streamError: String? = null,
    val onlineQueue: List<OnlineSong> = emptyList(),
    val currentOnlineIndex: Int = -1,
    val isLoadingMoreHome: Boolean = false,
    val pinnedSpeedDialIds: Set<String> = emptySet(),
    val notInterestedIds: Set<String> = emptySet(),
    val detailStack: List<DetailType> = emptyList()
)
