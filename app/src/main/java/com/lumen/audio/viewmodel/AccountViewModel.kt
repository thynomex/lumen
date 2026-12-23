package com.lumen.audio.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lumen.audio.data.innertube.AccountManager
import com.lumen.audio.data.innertube.OnlineAlbum
import com.lumen.audio.data.innertube.OnlineArtist
import com.lumen.audio.data.innertube.OnlinePlaylist
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.UserProfile
import com.lumen.audio.data.innertube.YouTubeChannelAccount
import com.lumen.audio.data.innertube.YouTubeMusic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Activity-scoped account state with parallel, shared library requests. */
class AccountViewModel(application: Application) : AndroidViewModel(application) {

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()

    private val _playlists = MutableStateFlow<List<OnlinePlaylist>>(emptyList())
    val playlists = _playlists.asStateFlow()

    private val _artists = MutableStateFlow<List<OnlineArtist>>(emptyList())
    val artists = _artists.asStateFlow()

    private val _albums = MutableStateFlow<List<OnlineAlbum>>(emptyList())
    val albums = _albums.asStateFlow()

    private val _songs = MutableStateFlow<List<OnlineSong>>(emptyList())
    val songs = _songs.asStateFlow()

    private val _podcasts = MutableStateFlow<List<OnlinePlaylist>>(emptyList())
    val podcasts = _podcasts.asStateFlow()

    private val _history = MutableStateFlow<List<OnlineSong>>(emptyList())
    val history = _history.asStateFlow()

    private val _userProfile = MutableStateFlow<UserProfile?>(null)
    val userProfile = _userProfile.asStateFlow()

    private val _availableChannels = MutableStateFlow<List<YouTubeChannelAccount>>(emptyList())
    val availableChannels = _availableChannels.asStateFlow()

    private val _isLoadingChannels = MutableStateFlow(false)
    val isLoadingChannels = _isLoadingChannels.asStateFlow()

    private val libraryLoader = AccountLibraryLoader(viewModelScope, object : AccountLibrarySource {
        override suspend fun playlists() = YouTubeMusic.libraryPlaylists()
        override suspend fun podcasts() = YouTubeMusic.libraryPodcasts()
        override suspend fun albums() = YouTubeMusic.libraryAlbums()
        override suspend fun songs() = YouTubeMusic.playlist("LM").map { it.songs }
        override suspend fun history() = YouTubeMusic.history()
        override suspend fun artists() = YouTubeMusic.libraryArtists()
    })
    private val profileRequest = SharedTtlRequest<UserProfile>(viewModelScope)
    private var sessionRevision = AccountManager.sessionRevision.value

    init {
        viewModelScope.launch {
            AccountManager.sessionRevision.collect { revision ->
                if (revision != sessionRevision) {
                    syncSession()
                    refreshAll()
                }
            }
        }
        refreshAll()
    }

    fun refreshAll(force: Boolean = false) {
        loadProfile(force)
        loadLibrary(force)
    }

    private fun syncSession(): Long {
        val revision = AccountManager.sessionRevision.value
        if (revision != sessionRevision) {
            sessionRevision = revision
            libraryLoader.invalidate()
            profileRequest.invalidate()
            clearLibrary()
            _userProfile.value = null
        }
        return revision
    }

    fun loadProfile(force: Boolean = false) {
        val revision = syncSession()
        if (!AccountManager.isLoggedIn(getApplication())) {
            _userProfile.value = null
            return
        }
        viewModelScope.launch {
            try {
                val profile = profileRequest.load(force) { YouTubeMusic.accountProfile().getOrThrow() }
                if (revision == AccountManager.sessionRevision.value) _userProfile.value = profile
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("AccountViewModel", "Failed to load profile", error)
            }
        }
    }

    fun loadLibrary(force: Boolean = false) {
        val revision = syncSession()
        if (!AccountManager.isLoggedIn(getApplication())) {
            clearLibrary()
            return
        }
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val result = libraryLoader.load(force)
                if (revision != AccountManager.sessionRevision.value) return@launch
                val library = result.library
                _playlists.value = library.playlists
                _podcasts.value = library.podcasts
                _albums.value = library.albums
                _songs.value = library.songs
                _history.value = library.history
                _artists.value = library.artists
                result.failures.forEach { android.util.Log.w("AccountViewModel", "Failed to load library section", it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.e("AccountViewModel", "Error fetching library", error)
            } finally {
                if (revision == sessionRevision) _isLoading.value = false
            }
        }
    }

    private fun clearLibrary() {
        _isLoading.value = false
        _playlists.value = emptyList()
        _artists.value = emptyList()
        _albums.value = emptyList()
        _songs.value = emptyList()
        _podcasts.value = emptyList()
        _history.value = emptyList()
    }

    fun onLoggedIn(cookies: String) {
        val context = getApplication<Application>()
        AccountManager.saveLoginState(context, cookies)
        YouTubeMusic.setCookie(cookies)
        refreshAll()
    }

    fun loginWithManualCookie(rawCookie: String, onResult: (Result<UserProfile>) -> Unit) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val result = withContext(Dispatchers.IO) { AccountManager.testAndSaveCookie(context, rawCookie) }
            result.onSuccess { profile ->
                YouTubeMusic.setCookie(AccountManager.getAuthCookie(context))
                _userProfile.value = profile
                loadLibrary(force = true)
                onResult(Result.success(profile))
            }.onFailure { error -> onResult(Result.failure(error)) }
        }
    }

    fun toggleSync(enabled: Boolean) {
        AccountManager.setSyncEnabled(getApplication(), enabled)
    }
    
    fun loadAvailableChannels() {
        val context = getApplication<Application>()
        if (!AccountManager.isLoggedIn(context)) {
            _availableChannels.value = emptyList()
            return
        }
        viewModelScope.launch {
            _isLoadingChannels.value = true
            try {
                _availableChannels.value = YouTubeMusic.accountsList().getOrDefault(emptyList())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("AccountViewModel", "Failed to load channels", error)
            } finally {
                _isLoadingChannels.value = false
            }
        }
    }

    fun switchChannel(channel: YouTubeChannelAccount) {
        val context = getApplication<Application>()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                AccountManager.switchChannel(context, channel.pageId, channel.name, channel.avatarUrl)
            }
            refreshAll(force = true)
            loadAvailableChannels()
        }
    }

    fun switchAccount(accountId: String) {
        val context = getApplication<Application>()
        viewModelScope.launch {
            val switched = withContext(Dispatchers.IO) {
                AccountManager.switchAccount(context, accountId)
            }
            if (switched) {
                YouTubeMusic.setCookie(AccountManager.getAuthCookie(context))
                refreshAll(force = true)
                loadAvailableChannels()
            }
        }
    }

    fun logout() {
        AccountManager.logout(getApplication())
        _availableChannels.value = emptyList()
        syncSession()
    }
}
