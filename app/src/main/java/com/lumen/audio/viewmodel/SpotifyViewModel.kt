package com.lumen.audio.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lumen.audio.data.spotify.SpotifyAuthState
import com.lumen.audio.data.spotify.SpotifyDependencies
import com.lumen.audio.data.spotify.SpotifyHomeSection
import com.lumen.audio.data.spotify.SpotifyPlaylist
import com.lumen.audio.data.spotify.SpotifyRuntime
import com.lumen.audio.data.spotify.SpotifyTrack
import com.lumen.audio.data.spotify.spotifyError
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class SpotifyViewModel @JvmOverloads constructor(
    application: Application,
    private val dependencies: SpotifyDependencies = SpotifyRuntime.get(application),
    scope: CoroutineScope? = null,
    autoRestore: Boolean = true,
) : AndroidViewModel(application) {
    private val workScope = scope ?: viewModelScope
    val authState = dependencies.auth.authState
    private val mutableName = MutableStateFlow<String?>(null)
    private val mutableAvatar = MutableStateFlow<String?>(null)
    private val mutableHome = MutableStateFlow<List<SpotifyHomeSection>>(emptyList())
    private val mutableHomeError = MutableStateFlow<String?>(null)
    private val mutableLoading = MutableStateFlow(false)
    private val mutablePlaylists = MutableStateFlow<List<SpotifyPlaylist>>(emptyList())
    private val mutableLiked = MutableStateFlow<List<SpotifyTrack>>(emptyList())
    private val mutableError = MutableStateFlow<String?>(null)
    private val mutableMatching = MutableStateFlow<String?>(null)
    val accountName = mutableName.asStateFlow()
    val accountAvatarUrl = mutableAvatar.asStateFlow()
    val homeFeed = mutableHome.asStateFlow()
    val homeError = mutableHomeError.asStateFlow()
    val isLoadingHome = mutableLoading.asStateFlow()
    val playlists = mutablePlaylists.asStateFlow()
    val likedTracks = mutableLiked.asStateFlow()
    val errorMessage = mutableError.asStateFlow()
    val matchingTrackId = mutableMatching.asStateFlow()
    val matchCacheRevision = dependencies.matcher.cacheRevision
    private var authJob: Job? = null
    private var homeJob: Job? = null
    private var libraryJob: Job? = null
    private var playJob: Job? = null
    private var profileJob: Job? = null
    private var generation = 0L
    private var playGeneration = 0L

    init {
        workScope.launch {
            dependencies.auth.errorMessage.collect { error -> if (error != null) mutableError.value = error }
        }
        workScope.launch {
            var loadedIdentity: String? = null
            authState.collect { state ->
                val identity = dependencies.auth.cacheIdentity
                if (state == SpotifyAuthState.Connected && identity != null && identity != loadedIdentity) {
                    loadedIdentity = identity
                    reset()
                    profileJob = workScope.launch { loadConnected() }
                } else if (state == SpotifyAuthState.Connected && dependencies.auth.errorMessage.value == null) {
                    mutableError.value = null
                } else if (identity == null && loadedIdentity != null) {
                    loadedIdentity = null
                    val error = dependencies.auth.errorMessage.value ?: mutableError.value
                    reset()
                    mutableError.value = error
                }
            }
        }
        if (autoRestore) restoreSession()
    }

    fun connectWithCookies(cookieHeader: String) = authenticateAndLoad { dependencies.auth.connectWithCookies(cookieHeader) }
    fun connectWithDirectToken(
        bearerToken: String,
        expiresInSec: Long = 3600L,
        cookieHeader: String? = null,
    ) = authenticateAndLoad {
        dependencies.auth.connectWithDirectToken(bearerToken, expiresInSec, cookieHeader)
    }
    fun loginWithManualToken(input: String) = authenticateAndLoad { dependencies.auth.loginWithManualToken(input) }
    fun hasRefreshCookie(): Boolean = dependencies.auth.hasRefreshCookie()
    fun authenticateAndLoad() = restoreSession()

    private fun authenticateAndLoad(authenticate: suspend () -> Any?) {
        authJob?.cancel()
        reset()
        val request = generation
        authJob = workScope.launch {
            try {
                dependencies.repository.clearCache()
                authenticate()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (request == generation) mutableError.value = spotifyError(error) }
        }
    }

    fun restoreSession() {
        authJob?.cancel()
        val request = generation
        authJob = workScope.launch {
            try {
                dependencies.auth.restoreSession()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (request == generation) mutableError.value = spotifyError(error) }
        }
    }

    fun refreshTokenSilently() {
        workScope.launch {
            try { dependencies.auth.refreshTokenSilently() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { mutableError.value = spotifyError(error) }
        }
    }

    private suspend fun loadConnected() {
        val request = generation
        val revision = dependencies.auth.sessionRevision
        reloadHome(false)
        loadLibrary()
        try {
            val profile = dependencies.repository.getProfile()
            if (request == generation && revision == dependencies.auth.sessionRevision) {
                mutableName.value = profile.accountName
                mutableAvatar.value = profile.accountAvatarUrl
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { if (request == generation) mutableError.value = spotifyError(error) }
    }

    fun loadLibrary(forceRefresh: Boolean = false) {
        libraryJob?.cancel()
        val request = generation
        libraryJob = workScope.launch {
            coroutineScope {
                launch {
                    dependencies.repository.observePlaylists(forceRefresh).collect { resource ->
                        if (request == generation) {
                            resource.value?.let { mutablePlaylists.value = it }
                            resource.error?.let { mutableError.value = it }
                        }
                    }
                }
                launch {
                    dependencies.repository.observeLikedTracks(forceRefresh).collect { resource ->
                        if (request == generation) {
                            resource.value?.let { mutableLiked.value = it }
                            resource.error?.let { mutableError.value = it }
                        }
                    }
                }
            }
        }
    }

    fun reload() {
        mutableError.value = null
        reloadHome(true)
        loadLibrary(true)
        if (mutableName.value == null && authState.value == SpotifyAuthState.Connected) {
            val request = generation
            val revision = dependencies.auth.sessionRevision
            profileJob?.cancel()
            profileJob = workScope.launch {
                try {
                    val profile = dependencies.repository.getProfile()
                    if (request == generation && revision == dependencies.auth.sessionRevision) {
                        mutableName.value = profile.accountName
                        mutableAvatar.value = profile.accountAvatarUrl
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { }
            }
        }
    }

    private fun reloadHome(force: Boolean) {
        homeJob?.cancel()
        val request = generation
        homeJob = workScope.launch {
            dependencies.repository.observeHome(force).collect { resource ->
                if (request == generation) {
                    resource.value?.let { mutableHome.value = it }
                    mutableHomeError.value = resource.error
                    mutableLoading.value = resource.isLoading
                }
            }
        }
    }

    fun logout() {
        authJob?.cancel()
        reset()
        authJob = workScope.launch {
            try { dependencies.auth.logout() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { mutableError.value = spotifyError(error) }
            finally {
                try { dependencies.repository.clearCache() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { mutableError.value = spotifyError(error) }
            }
        }
    }

    fun cachedMatch(track: SpotifyTrack): SongItem? = dependencies.matcher.cachedMatch(track)
    fun prefetchMatches(tracks: List<SpotifyTrack>, limit: Int = 8): Job = dependencies.matcher.prefetchMatches(tracks, limit)

    fun resolveAndPlayTrack(track: SpotifyTrack, queue: List<SpotifyTrack>,
        selectedIndex: Int = -1,
        queueRevision: () -> Long = { 0L },
        onAppend: ((Long, List<SongItem>) -> Unit)? = null,
        onResolved: (List<SongItem>, Int) -> Unit
    ) {
        playJob?.cancel()
        val request = generation
        val playRequest = ++playGeneration
        val accountRevision = dependencies.auth.sessionRevision
        mutableMatching.value = if (cachedMatch(track) == null) track.id else null
        playJob = workScope.launch {
            try {
                val selected = dependencies.matcher.resolve(track)
                if (request != generation || playRequest != playGeneration || authState.value == SpotifyAuthState.Disconnected) return@launch
                mutableMatching.value = null
                playSpotifySelection(track, selected, queue, selectedIndex, ::cachedMatch, dependencies.matcher::resolve,
                    queueRevision, { request == generation && playRequest == playGeneration &&
                        accountRevision == dependencies.auth.sessionRevision }, onResolved, onAppend)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (request == generation && playRequest == playGeneration) mutableError.value = spotifyError(error) }
            finally { if (request == generation && playRequest == playGeneration) mutableMatching.value = null }
        }
    }

    private fun reset() {
        generation++
        playGeneration++
        homeJob?.cancel()
        libraryJob?.cancel()
        playJob?.cancel()
        profileJob?.cancel()
        mutableName.value = null
        mutableAvatar.value = null
        mutableHome.value = emptyList()
        mutablePlaylists.value = emptyList()
        mutableLiked.value = emptyList()
        mutableHomeError.value = null
        mutableError.value = null
        mutableLoading.value = false
        mutableMatching.value = null
    }
}
