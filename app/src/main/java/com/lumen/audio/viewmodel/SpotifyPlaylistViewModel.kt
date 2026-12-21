package com.lumen.audio.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lumen.audio.data.spotify.SpotifyDependencies
import com.lumen.audio.data.spotify.SpotifyPlaylist
import com.lumen.audio.data.spotify.SpotifyRuntime
import com.lumen.audio.data.spotify.SpotifyTrack
import com.lumen.audio.data.spotify.spotifyError
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

class SpotifyPlaylistViewModel @JvmOverloads constructor(
    application: Application,
    private val dependencies: SpotifyDependencies = SpotifyRuntime.get(application),
    scope: CoroutineScope? = null,
) : AndroidViewModel(application) {
    private val workScope = scope ?: viewModelScope
    private val mutablePlaylist = MutableStateFlow<SpotifyPlaylist?>(null)
    private val mutableTracks = MutableStateFlow<List<SpotifyTrack>>(emptyList())
    private val mutableLoading = MutableStateFlow(false)
    private val mutableError = MutableStateFlow<String?>(null)
    private val mutableMatching = MutableStateFlow<String?>(null)
    val playlist = mutablePlaylist.asStateFlow()
    val tracks = mutableTracks.asStateFlow()
    val isLoading = mutableLoading.asStateFlow()
    val errorMessage = mutableError.asStateFlow()
    val matchingTrackId = mutableMatching.asStateFlow()
    val matchCacheRevision = dependencies.matcher.cacheRevision
    private var playlistId: String? = null
    private var loadJob: Job? = null
    private var playJob: Job? = null
    private var generation = 0L
    private var playGeneration = 0L
    private val mutableMatchingQueue = MutableStateFlow(false)
    val isMatchingQueue = mutableMatchingQueue.asStateFlow()

    init {
        var revision = dependencies.auth.sessionRevision
        workScope.launch {
            dependencies.auth.sessionChanges.collect { next ->
                if (next != revision) {
                    revision = next
                    generation++
                    playGeneration++
                    loadJob?.cancel()
                    playJob?.cancel()
                    mutablePlaylist.value = null
                    mutableTracks.value = emptyList()
                    mutableLoading.value = false
                    mutableMatching.value = null
                    mutableMatchingQueue.value = false
                    mutableError.value = null
                }
            }
        }
    }

    fun load(playlistId: String) {
        this.playlistId = playlistId
        loadJob?.cancel()
        playJob?.cancel()
        val request = ++generation
        playGeneration++
        mutableMatchingQueue.value = false
        mutableLoading.value = true
        mutableError.value = null
        mutableMatching.value = null
        mutableTracks.value = emptyList()
        mutablePlaylist.value = null
        loadJob = workScope.launch {
            try {
                coroutineScope {
                    if (playlistId == LIKED_SONGS_ID) {
                        mutablePlaylist.value = SpotifyPlaylist(LIKED_SONGS_ID, "Liked songs")
                        dependencies.repository.observeLikedTracks().collect { resource ->
                            if (request == generation) {
                                resource.value?.let { mutableTracks.value = it }
                                mutableError.value = resource.error
                                mutableLoading.value = resource.isLoading
                            }
                        }
                    } else {
                        val info = async { dependencies.repository.getPlaylist(playlistId) }
                        val songs = async { dependencies.repository.getPlaylistTracks(playlistId) }
                        val loadedPlaylist = info.await()
                        val loadedTracks = songs.await()
                        if (request == generation) {
                            mutablePlaylist.value = loadedPlaylist
                            mutableTracks.value = loadedTracks
                        }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (request == generation) mutableError.value = spotifyError(error) }
            finally { if (request == generation) mutableLoading.value = false }
        }
    }

    fun reload() { playlistId?.let(::load) }
    fun clearError() { mutableError.value = null }
    fun cachedMatch(track: SpotifyTrack): SongItem? = dependencies.matcher.cachedMatch(track)
    fun prefetchMatches(tracks: List<SpotifyTrack>, limit: Int = 8): Job = dependencies.matcher.prefetchMatches(tracks, limit)

    private val enqueueLock = Mutex()
    fun resolveForQueue(track: SpotifyTrack, onResolved: (SongItem) -> Unit) {
        val request = generation
        val account = dependencies.auth.sessionRevision
        workScope.launch {
            enqueueLock.withLock {
                try {
                    if (request != generation || account != dependencies.auth.sessionRevision) return@withLock
                    val song = dependencies.matcher.resolve(track)
                    if (request == generation && account == dependencies.auth.sessionRevision) onResolved(song)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { if (request == generation) mutableError.value = spotifyError(error) }
            }
        }
    }

    fun resolveAndPlayTrack(track: SpotifyTrack, queue: List<SpotifyTrack> = tracks.value,
        selectedIndex: Int = -1,
        queueRevision: () -> Long = { 0L },
        onAppend: ((Long, List<SongItem>) -> Unit)? = null,
        onResolved: (List<SongItem>, Int) -> Unit
    ) {
        playJob?.cancel()
        val request = generation
        val playRequest = ++playGeneration
        val accountRevision = dependencies.auth.sessionRevision
        mutableMatchingQueue.value = false
        mutableMatching.value = if (cachedMatch(track) == null) track.id else null
        playJob = workScope.launch {
            try {
                val selected = dependencies.matcher.resolve(track)
                if (request != generation || playRequest != playGeneration || accountRevision != dependencies.auth.sessionRevision) return@launch
                mutableMatching.value = null
                playSpotifySelection(track, selected, queue, selectedIndex, ::cachedMatch, dependencies.matcher::resolve,
                    queueRevision, { request == generation && playRequest == playGeneration &&
                        accountRevision == dependencies.auth.sessionRevision }, onResolved, onAppend)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (request == generation && playRequest == playGeneration) mutableError.value = spotifyError(error) }
            finally { if (request == generation && playRequest == playGeneration) mutableMatching.value = null }
        }
    }

    suspend fun downloadSelection(tracks: List<SpotifyTrack>, enqueue: (SongItem) -> Unit): Int {
        val revision = dependencies.auth.sessionRevision
        val request = generation
        val seen = hashSetOf<String>()
        for (batch in tracks.chunked(6)) {
            if (request != generation || revision != dependencies.auth.sessionRevision) break
            val matches = resolveSpotifyBatch(batch, dependencies.matcher::resolve)
            if (request != generation || revision != dependencies.auth.sessionRevision) break
            for (song in matches) {
                val id = song.videoId?.takeIf { it.isNotBlank() } ?: continue
                if (seen.add(id)) enqueue(song)
            }
        }
        return seen.size
    }

    fun playAll(shuffle: Boolean = false, onResolved: (List<SongItem>, Int) -> Unit) {
        playJob?.cancel()
        val request = generation
        val playRequest = ++playGeneration
        val revision = dependencies.auth.sessionRevision
        val queue = if (shuffle) tracks.value.shuffled() else tracks.value
        if (queue.isEmpty()) return
        mutableMatching.value = null
        mutableMatchingQueue.value = true
        playJob = workScope.launch {
            try {
                val resolved = queue.chunked(8).flatMap { resolveSpotifyBatch(it, dependencies.matcher::resolve) }
                if (request == generation && playRequest == playGeneration && revision == dependencies.auth.sessionRevision) {
                    if (resolved.isEmpty()) mutableError.value = "No playable matches were found."
                    else onResolved(resolved, 0)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (request == generation && playRequest == playGeneration) mutableError.value = spotifyError(error) }
            finally { if (request == generation && playRequest == playGeneration) mutableMatchingQueue.value = false }
        }
    }

    companion object { const val LIKED_SONGS_ID = "liked" }
}
