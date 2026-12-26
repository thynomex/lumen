package com.lumen.audio.viewmodel.lyrics

import android.content.Context
import android.util.Log
import com.lumen.audio.data.lyrics.LyricLine
import com.lumen.audio.data.lyrics.LyricsRepository
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.data.lyrics.LyricsState
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Handles lyrics state, fetch, and retry flows for player view models.
 * Kotlin + StateFlow implementation for modern reactive architecture.
 */
class PlayerLyricsStateController(
    private val logTag: String,
    private val onMetadataRepaired: (SongItem, String?, String?) -> Unit = { _, _, _ -> },
    private var cancelCurrent: () -> Unit = {}
) {
    private var activeLyricsSong: SongItem? = null
    private var lastAppliedResult: LyricsResult? = null
    private var requestGeneration = 0L

    private val _syncedLyrics = MutableStateFlow<List<LyricLine>?>(null)
    val syncedLyrics: StateFlow<List<LyricLine>?> = _syncedLyrics.asStateFlow()

    private val _plainLyrics = MutableStateFlow<String?>(null)
    val plainLyrics: StateFlow<String?> = _plainLyrics.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<Throwable?>(null)
    val error: StateFlow<Throwable?> = _error.asStateFlow()

    private val _isLyricsModeEnabled = MutableStateFlow(false)
    val isLyricsModeEnabled: StateFlow<Boolean> = _isLyricsModeEnabled.asStateFlow()

    private val _lyricsState = MutableStateFlow(LyricsState.IDLE)
    val lyricsState: StateFlow<LyricsState> = _lyricsState.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)

    private val _providerResults = MutableStateFlow<Map<String, LyricsResult>>(emptyMap())
    val providerResults: StateFlow<Map<String, LyricsResult>> = _providerResults.asStateFlow()

    // The displayed source can change on an accepted upgrade until the user pins a provider.
    private var providerPinned = false
    private val _selectedProvider = MutableStateFlow<String?>(null)
    val selectedProvider: StateFlow<String?> = _selectedProvider.asStateFlow()

    val shouldShowLyrics: Boolean get() = _isLyricsModeEnabled.value

    fun setLyricsModeEnabled(enabled: Boolean) {
        _isLyricsModeEnabled.value = enabled
    }

    fun clearForSongChange(song: SongItem? = null) {
        cancelCurrent()
        requestGeneration++
        lastAppliedResult = null
        activeLyricsSong = song
        _syncedLyrics.value = null
        _plainLyrics.value = null
        _error.value = null
        _isLoading.value = false
        _lyricsState.value = LyricsState.IDLE
        _statusMessage.value = null
        _providerResults.value = emptyMap()
        providerPinned = false
        _selectedProvider.value = null
    }

    fun fetchLyrics(context: Context, song: SongItem?) {
        if (song == null) return

        val repository = LyricsRepository.getInstance(context)
        cancelCurrent = repository::cancelCurrent
        activeLyricsSong = song
        requestGeneration++
        lastAppliedResult = null
        repository.cancelCurrent()

        // Reset state
        _lyricsState.value = LyricsState.IDLE
        _syncedLyrics.value = null
        _plainLyrics.value = null
        _error.value = null
        _providerResults.value = emptyMap()
        providerPinned = false
        _selectedProvider.value = null

        setLyricsState(LyricsState.FETCHING)
        _statusMessage.value = "Searching for lyrics..."

        repository.fetchLyrics(
            song.title,
            song.artist,
            null,
            song.duration,
            song.path,
            createCallback(
                requestSongId = song.id,
                keepExistingLyricsOnNotFound = true,
                instrumentalMessage = "Instrumental track - no vocals",
                logUpgrades = true
            ),
            song.videoId
        )
    }

    fun retryLyrics(context: Context, song: SongItem?) {
        if (song == null) return

        activeLyricsSong = song
        requestGeneration++
        lastAppliedResult = null
        val repository = LyricsRepository.getInstance(context)
        cancelCurrent = repository::cancelCurrent

        // Reset state
        _syncedLyrics.value = null
        _plainLyrics.value = null
        _error.value = null
        _lyricsState.value = LyricsState.IDLE
        _providerResults.value = emptyMap()
        providerPinned = false
        _selectedProvider.value = null

        setLyricsState(LyricsState.FETCHING)
        _statusMessage.value = "Retrying all sources..."

        repository.retryLyrics(
            song.title,
            song.artist,
            null,
            song.duration,
            song.path,
            createCallback(
                requestSongId = song.id,
                keepExistingLyricsOnNotFound = false,
                instrumentalMessage = "Instrumental track",
                logUpgrades = false
            ),
            song.videoId
        )
    }

    fun selectProvider(providerName: String) {
        val result = _providerResults.value[providerName]
        if (result != null && result.hasLyrics()) {
            providerPinned = true
            applyLyricsResult(result, providerName)
        }
    }

    internal fun createCallback(
        requestSongId: Long,
        keepExistingLyricsOnNotFound: Boolean,
        instrumentalMessage: String,
        logUpgrades: Boolean
    ): LyricsRepository.ExtendedLyricsCallback {
        val generation = requestGeneration
        return object : LyricsRepository.ExtendedLyricsCallback {
            private fun isActiveLyricsRequest(songId: Long) =
                activeLyricsSong?.id == songId && requestGeneration == generation

            override fun onMetadataRepaired(title: String?, artist: String?) {
                if (!isActiveLyricsRequest(requestSongId)) return
                val original = activeLyricsSong ?: return
                this@PlayerLyricsStateController.onMetadataRepaired(original, title, artist)
            }

            override fun onLyricsFound(result: LyricsResult) {
                if (!isActiveLyricsRequest(requestSongId)) return

                if (!providerPinned) applyLyricsResult(result)
            }

            override fun onLyricsUpgraded(betterResult: LyricsResult) {
                if (!isActiveLyricsRequest(requestSongId)) return

                if (!providerPinned && betterResult.hasLyrics()) {
                    applyLyricsResult(betterResult)
                    if (logUpgrades) {
                        _statusMessage.value = "Upgraded lyrics from ${betterResult.providerName}"
                        Log.d(logTag, "Lyrics upgraded from ${betterResult.providerName}")
                    }
                }
            }

            override fun onLyricsNotFound(reason: String) {
                if (!isActiveLyricsRequest(requestSongId)) return

                if (keepExistingLyricsOnNotFound && hasLyricsData()) return

                if (_syncedLyrics.value.isNullOrEmpty() && _plainLyrics.value.isNullOrEmpty()) {
                    _lyricsState.value = LyricsState.FAILED
                    _isLoading.value = false
                    _error.value = Exception(reason)
                    _statusMessage.value = null
                }
            }

            override fun onInstrumental() {
                if (!isActiveLyricsRequest(requestSongId)) return

                if (_syncedLyrics.value.isNullOrEmpty() && _plainLyrics.value.isNullOrEmpty()) {
                    _lyricsState.value = LyricsState.FAILED
                    _isLoading.value = false
                    _error.value = Exception(instrumentalMessage)
                    _statusMessage.value = null
                }
            }

            override fun onSearchStatus(message: String) {
                if (!isActiveLyricsRequest(requestSongId)) return

                _statusMessage.value = message
            }

            override fun onProviderResult(providerName: String, result: LyricsResult?) {
                if (!isActiveLyricsRequest(requestSongId)) return

                // Discovery populates the picker. Only found/upgraded callbacks publish winners.
                if (providerName == _selectedProvider.value && result !== lastAppliedResult) return
                val candidate = result ?: LyricsResult(providerName = providerName, confidence = -1f)
                _providerResults.value = _providerResults.value + (providerName to candidate)
            }
        }
    }

    private fun applyLyricsResult(result: LyricsResult, providerName: String? = null) {
        val name = providerName ?: _providerResults.value.entries.firstOrNull { it.value === result }?.key
            ?: result.providerName
        if (name != null && _providerResults.value[name] !== result) {
            _providerResults.value = _providerResults.value + (name to result)
        }
        _selectedProvider.value = name
        _lyricsState.value = LyricsState.SUCCESS
        _isLoading.value = false
        _error.value = null
        _statusMessage.value = "Lyrics from $name"
        if (result === lastAppliedResult) return
        lastAppliedResult = result
        if (result.isSynced && !result.parsedLines.isNullOrEmpty()) {
            _syncedLyrics.value = result.parsedLines
            _plainLyrics.value = null
        } else if (!result.plainLyrics.isNullOrEmpty()) {
            _syncedLyrics.value = null
            _plainLyrics.value = result.plainLyrics
        } else if (!result.parsedLines.isNullOrEmpty()) {
            _syncedLyrics.value = null
            _plainLyrics.value = result.parsedLines!!.joinToString("\n") { it.content }
        }
    }

    private fun hasLyricsData(): Boolean {
        val synced = _syncedLyrics.value
        val plain = _plainLyrics.value
        return !synced.isNullOrEmpty() || !plain.isNullOrEmpty()
    }

    private fun setLyricsState(newState: LyricsState) {
        val current = _lyricsState.value
        if (!current.canTransitionTo(newState)) {
            Log.w(logTag, "Invalid lyrics state transition: $current -> $newState. Blocked.")
            return
        }
        _lyricsState.value = newState
        _isLoading.value = newState.isLoading
    }
}
