package com.lumen.audio.viewmodel

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.lumen.audio.R
import com.lumen.audio.data.db.PlaylistDao
import com.lumen.audio.data.db.PlaylistEntity
import com.lumen.audio.data.innertube.AccountManager
import com.lumen.audio.data.innertube.InnerTubeClient
import com.lumen.audio.data.innertube.PlayerResult
import com.lumen.audio.data.innertube.YouTubeMusic
import com.lumen.audio.data.innertube.musicArtist
import com.lumen.audio.data.innertube.path
import com.lumen.audio.data.innertube.toPlayableSong
import com.lumen.audio.model.SongItem
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.toPlaylistSongEntity
import com.lumen.audio.service.AudioPlaybackService
import com.lumen.audio.util.FavoritesManager
import com.lumen.audio.util.PlaybackStateManager
import com.lumen.audio.util.PlayerHapticManager
import com.lumen.audio.util.SongDownloader
import com.lumen.audio.util.LocalArtwork
import com.lumen.audio.util.LocalArtworkSource
import com.lumen.audio.util.LocalSongResolver
import com.lumen.audio.util.LocalTrackMetadata
import com.lumen.audio.viewmodel.lyrics.PlayerLyricsStateController
import com.google.gson.JsonElement
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.Random
import javax.inject.Inject
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

internal data class PlaybackRestoreSnapshot(
    val song: SongItem, val queue: List<SongItem>, val index: Int, val positionMs: Long
)

enum class QueueClearMode {
    UPCOMING, ALL_EXCEPT_CURRENT, ENTIRE_QUEUE;

    /** A missing selection must never turn a request to keep a track into a full clear. */
    internal fun retainedSongs(songs: List<SongItem>, index: Int): List<SongItem>? = when {
        this == ENTIRE_QUEUE -> emptyList()
        index !in songs.indices -> null
        this == ALL_EXCEPT_CURRENT -> listOf(songs[index])
        else -> songs.throughCurrent(index)
    }
}

/**
 * Premium Kotlin-first ViewModel for Lumen.
 * Migrated from legacy Java/LiveData architecture to StateFlow + Coroutines.
 * Optimized for Material 3 Expressive and Media3 integration.
 */
@HiltViewModel
class PlayerSharedViewModel @Inject constructor(
    private val application: Application,
    private val playlistDao: PlaylistDao
) : AndroidViewModel(application) {
    
    // Retain the public alias used by callers; lifecycle clearing now cancels every child.
    val bgScope get() = viewModelScope
    private var playbackRestoreGeneration = 0L
    private var playbackRestoreJob: Job? = null
    private var pendingPlaybackStart = false
    private var relatedQueueJob: Job? = null
    private val playbackOptions by lazy { com.lumen.audio.service.PlaybackQolPreferences(appContext) }
    private val playedIds = mutableSetOf<String>()
    private val radioTracks = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<SongItem, Boolean>())
    private var radioContinuation: String? = null
    private var radioSuppressed = false
    var queueRevision: Long = 0
        private set

    fun cleanupBgScope() {
        bgScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    // Local custom playlists backing flow (OuterTune style)
    val localPlaylistsFlow = playlistDao.getAllPlaylists().stateIn(
        bgScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    // ========== PERSONAL LISTENING ANALYTICS & RECAP MODELS ==========

    data class TopSongStat(
        val songId: String,
        val title: String,
        val artist: String,
        val thumbnailUrl: String?,
        val count: Int
    )

    data class TopArtistStat(
        val artist: String,
        val count: Int,
        val thumbnailUrl: String?
    )

    data class MusicPersonality(
        val title: String,
        val subtitle: String
    )

    data class ListeningRecap(
        val totalPlayCount: Int,
        val totalMinutes: Long,
        val topSongs: List<TopSongStat>,
        val topArtists: List<TopArtistStat>,
        val peakMood: String,
        val peakMoodDescription: String,
        val listeningStreakDays: Int = 1,
        val longestSessionMinutes: Long = totalMinutes.coerceAtLeast(1L),
        val personality: MusicPersonality = MusicPersonality(peakMood, peakMoodDescription)
    )

    // Room returns only bounded aggregate rows; collection and recap assembly run off Main.
    val listeningRecapFlow = combine(
        playlistDao.getHistoryTotals(), playlistDao.getTopHistorySongs(),
        playlistDao.getTopHistoryArtists(), playlistDao.getPeakListeningHour()
    ) { totals, songs, artists, peakHour ->
        if (totals.playCount == 0) return@combine null
        val (peakMood, description) = when (peakHour ?: 12) {
            in 5..11 -> "Morning Spark" to "You find your energy in morning melodies."
            in 12..16 -> "Afternoon Groove" to "Midday rhythms keep you focused and moving."
            in 17..21 -> "Evening Harmony" to "Winding down with perfect sunset soundtracks."
            else -> "Midnight Mystique" to "Late night is when your true music flow awakens."
        }
        ListeningRecap(
            totals.playCount, totals.durationMs / 60_000L,
            songs.map { TopSongStat(it.songId, it.title, it.artist, it.thumbnailUrl, it.count) },
            artists.map { TopArtistStat(it.artist, it.count, it.thumbnailUrl) },
            peakMood, description
        )
    }.flowOn(Dispatchers.Default).stateIn(bgScope, SharingStarted.WhileSubscribed(5000), null)

    val artistProfileMap = mutableStateMapOf<String, String>()

    fun getArtistProfileImage(name: String): String? {
        val artistName = ArtistCredit.known(name) ?: return null
        val cached = artistProfileMap[artistName]
        if (cached != null) return cached
        resolveArtistProfileImage(artistName)
        return null
    }

    fun resolveArtistProfileImage(name: String) {
        val artistName = ArtistCredit.known(name) ?: return
        if (artistProfileMap.containsKey(artistName)) return
        bgScope.launch(Dispatchers.IO) {
            try {
                com.lumen.audio.data.innertube.ArtistPortraits.resolve(appContext, artistName)?.let { url ->
                    withContext(Dispatchers.Main) { artistProfileMap[artistName] = url }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.e("PlayerSharedViewModel", "Failed to fetch artist profile image for $artistName: ${e.message}")
            }
        }
    }

    private var serviceOwned = false
    private var serviceAttachmentChanging = false

    /** The service adopts only application-level state, never an Activity, callback or cleared scope. */
    internal fun newBackgroundPlayer(): PlayerSharedViewModel =
        PlayerSharedViewModel(application, playlistDao).also {
            it.serviceOwned = true
            it.invalidatePlaybackRestore()
        }

    fun createLocalPlaylist(title: String) {
        bgScope.launch(Dispatchers.IO) {
            playlistDao.insertPlaylist(PlaylistEntity(title = title))
        }
    }

    fun createLocalPlaylistWithSongs(
        title: String,
        songs: List<SongItem>,
        thumbnailUrl: String? = null
    ) {
        bgScope.launch(Dispatchers.IO) {
            val playlistId = playlistDao.insertPlaylist(
                PlaylistEntity(title = title, thumbnailUrl = thumbnailUrl)
            )
            songs.forEachIndexed { index, song ->
                playlistDao.insertPlaylistSong(song.toPlaylistSongEntity(playlistId, index))
            }
        }
    }

    fun createYouTubePlaylistWithSongs(
        title: String,
        songs: List<SongItem>,
        onComplete: (Boolean, String?) -> Unit = { _, _ -> }
    ) {
        bgScope.launch(Dispatchers.IO) {
            val videoIds = songs.mapNotNull { it.videoId?.takeIf(String::isNotBlank) }.distinct()
            val result = YouTubeMusic.createPlaylist(
                title = title,
                description = "Created with Lumen Listening Recap",
                privacyStatus = "PRIVATE",
                videoIds = videoIds
            )
            withContext(Dispatchers.Main) {
                result.onSuccess { playlistId ->
                    onComplete(true, playlistId)
                }.onFailure {
                    onComplete(false, null)
                }
            }
        }
    }

    fun deleteLocalPlaylist(playlistId: Long) {
        bgScope.launch(Dispatchers.IO) {
            val playlist = playlistDao.getPlaylistById(playlistId)
            if (playlist != null) {
                playlistDao.deletePlaylist(playlist)
                playlistDao.deleteAllSongsInPlaylist(playlistId)
            }
        }
    }

    fun addSongToLocalPlaylist(playlistId: Long, song: SongItem) {
        bgScope.launch(Dispatchers.IO) {
            val count = playlistDao.getSongCountForPlaylistSync(playlistId)
            val entity = song.toPlaylistSongEntity(playlistId, count)
            playlistDao.insertPlaylistSong(entity)
        }
    }

    fun removeSongFromLocalPlaylist(playlistId: Long, songId: String) {
        bgScope.launch(Dispatchers.IO) {
            playlistDao.deletePlaylistSong(playlistId, songId)
        }
    }

    fun getSongsForLocalPlaylist(playlistId: Long) = playlistDao.getSongsForPlaylist(playlistId)

    private val appContext: Context get() = application.applicationContext

    companion object {
        private const val TAG = "PlayerSharedViewModel"
        
        const val REPEAT_OFF = 0
        const val REPEAT_ALL = 1
        const val REPEAT_ONE = 2
    }

    private val shuffleRandom = Random()
    private var favoritesManager: FavoritesManager? = null
    @Volatile private var favoritesInitJob: Job? = null
    private val paletteCache = object : android.util.LruCache<String, Triple<Int, Int, Int>>(48) {}
    @SuppressLint("StaticFieldLeak")
    var onRequestAudioServiceBind: (() -> Unit)? = null

    var audioService: AudioPlaybackService? = null
        set(value) {
            val previous = field
            val queuedIndex = _currentSongIndex.value
            val queuedPosition = _currentPosition.value.toLong()
            val queuedBeforeBind = _songList.value.takeIf {
                value != null && pendingPlaybackStart && queuedIndex in it.indices
            }
            field = value
            _audioServiceState.value = value
            value?.setViewModel(this)
            // The Activity clears this reference as soon as it unbinds. Keep the active
            // queue and its controls owned by the still-playing service across that gap.
            if (value == null && previous != null && !serviceOwned && !serviceAttachmentChanging) {
                previous.onPlayerUiCleared(this)
            }
            if (serviceOwned) return
            if (value != null) {
                val activeMediaItem = value.player.currentMediaItem
                if (activeMediaItem != null) {
                    invalidatePlaybackRestore()
                    adoptServiceSelection(value)
                    if (queuedBeforeBind != null) {
                        pendingPlaybackStart = false
                        val active = value.selectedSong
                        if (active == null || !queuedBeforeBind[queuedIndex].sameTrackAs(active) ||
                            queuedIndex != _currentSongIndex.value || value.pendingQueueIndex != null) {
                            playQueue(queuedBeforeBind, queuedIndex)
                        } else {
                            setSongList(queuedBeforeBind.mergeTrackMetadata(active, active.artist))
                            value.play()
                        }
                    }
                } else {
                    if (queuedBeforeBind != null) {
                        pendingPlaybackStart = true
                        if (_songList.value !== queuedBeforeBind || _currentSongIndex.value != queuedIndex) {
                            setSongList(queuedBeforeBind)
                            publishQueueSelection(queuedIndex, queuedPosition, ready = false)
                        }
                    }
                    prepareRestoredSelection(value)
                }
            }
        }

    /** Clear or replace the service reference as part of a service-owned handoff. */
    internal fun setAudioServiceFromService(value: AudioPlaybackService?) {
        serviceAttachmentChanging = true
        try {
            audioService = value
        } finally {
            serviceAttachmentChanging = false
        }
    }

    /** Adopt the audible item on service binding or popup handoff without seeking or starting it again. */
    internal fun adoptServiceSelection(service: AudioPlaybackService, handoff: SongItem? = null): Boolean {
        val item = service.player.currentMediaItem ?: return false
        val live = service.selectedSong ?: return false
        if (item.mediaId != live.id.toString()) return false
        if (handoff != null && (!live.sameTrackAs(handoff) || service.getCurrentSourceUri() != handoff.contentUri)) return false
        invalidatePlaybackRestore()
        val queue = _songList.value
        val preferred = item.localConfiguration?.tag as? Int ?: _currentSongIndex.value
        val index = queue.indexOfTrack(live, preferred)
        val source = queue.getOrNull(index)?.takeIf { ArtistCredit.known(it.artist) != null } ?:
            queue.firstOrNull { live.sameTrackAs(it) && ArtistCredit.known(it.artist) != null }
        val song = live.withRecoveredMetadata(handoff?.artist, handoff?.artistId, handoff?.title)
            .withRecoveredMetadata(source?.artist, source?.artistId, source?.title)
        if (index < 0) {
            _songList.value = queue + song
            _currentSongIndex.value = queue.size
        } else {
            val merged = queue.mergeTrackMetadata(song, song.artist)
            _songList.value = if (merged[index] === song) merged else merged.toMutableList().also { it[index] = song }
            _currentSongIndex.value = index
        }
        if (_currentSong.value?.sameTrackAs(song) != true) lyricsController.clearForSongChange(song)
        _currentSong.value = song
        syncVideoModeForSong(song)
        _songUri.value = song.preparePlaybackUri()
        _currentPosition.value = service.player.currentPosition.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val duration = service.player.duration.takeIf { it > 0L } ?: song.duration
        _duration.value = duration.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        _isPlaybackReady.value = service.player.playbackState == androidx.media3.common.Player.STATE_READY
        _isPlaying.value = service.player.playWhenReady
        service.updateSelectedMetadata(song)
        savePlaybackState()
        return true
    }

    fun restoreStateFrom(oldVm: PlayerSharedViewModel) {
        // A rotation can bind the replacement while the old VM is still waiting for storage.
        // Its empty state must not cancel the replacement's own restore or erase its result.
        if (oldVm._currentSong.value == null && oldVm.playbackRestoreJob?.isActive == true) return
        invalidatePlaybackRestore()
        pendingPlaybackStart = oldVm.pendingPlaybackStart
        Log.d(TAG, "Restoring UI state from old ViewModel instance to prevent memory leak and state wipe.")
        queueRevision++
        playedIds.clear()
        playedIds.addAll(oldVm.playedIds)
        radioTracks.clear()
        radioTracks.addAll(oldVm.radioTracks)
        radioContinuation = oldVm.radioContinuation
        radioSuppressed = oldVm.radioSuppressed
        _songList.value = oldVm._songList.value
        setLocalSongs(oldVm.librarySourceSnapshot.value.songs)
        _currentSongIndex.value = oldVm._currentSongIndex.value
        _currentSong.value = oldVm._currentSong.value
        syncVideoModeForSong(_currentSong.value)
        _songUri.value = oldVm._songUri.value
        _isPlaying.value = oldVm._isPlaying.value
        _currentPosition.value = oldVm._currentPosition.value
        _duration.value = oldVm._duration.value
        _isShuffleEnabled.value = oldVm._isShuffleEnabled.value
        _repeatMode.value = oldVm._repeatMode.value
        _isPlayerExpanded.value = oldVm._isPlayerExpanded.value
        _sleepTimerEndTime.value = oldVm._sleepTimerEndTime.value
        _sleepTimerMode.value = oldVm._sleepTimerMode.value
        lyricsController.setLyricsModeEnabled(oldVm.lyricsController.isLyricsModeEnabled.value)
        
        if (_sleepTimerMode.value == SleepTimerMode.CUSTOM) scheduleSleepTimer(_sleepTimerEndTime.value)
        _isCurrentSongFavorite.value = oldVm._isCurrentSongFavorite.value
        _is8DEnabled.value = oldVm._is8DEnabled.value
        _isBassEnabled.value = oldVm._isBassEnabled.value
        _bassBoost.value = oldVm._bassBoost.value
        _isReverbEnabled.value = oldVm._isReverbEnabled.value
        _reverbPreset.value = oldVm._reverbPreset.value
        _isEqualizerEnabled.value = oldVm._isEqualizerEnabled.value
        _eqBand1.value = oldVm._eqBand1.value
        _eqBand2.value = oldVm._eqBand2.value
        _eqBand3.value = oldVm._eqBand3.value
        _eqBand4.value = oldVm._eqBand4.value
        _eqBand5.value = oldVm._eqBand5.value
        _isLoudnessEnabled.value = oldVm._isLoudnessEnabled.value
        _loudnessGain.value = oldVm._loudnessGain.value
        _balance.value = oldVm._balance.value
        _playbackSpeed.value = oldVm._playbackSpeed.value
        _isPitchMatched.value = oldVm._isPitchMatched.value
        
        // Ensure UI stays in sync with ExoPlayer if active
        _isPlaybackReady.value = oldVm._isPlaybackReady.value
    }
    var hapticManager: PlayerHapticManager? = null

    // ========== STATEFLOW DEFINITIONS ==========

    private val _songUri = MutableStateFlow<Uri?>(null)
    val songUri: StateFlow<Uri?> = _songUri.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentPosition = MutableStateFlow(0)
    val currentPosition: StateFlow<Int> = _currentPosition.asStateFlow()

    private val _duration = MutableStateFlow(0)
    val duration: StateFlow<Int> = _duration.asStateFlow()

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _processingProgress = MutableStateFlow(0)
    val processingProgress: StateFlow<Int> = _processingProgress.asStateFlow()

    // Song Library Management
    private val _songList = MetadataState<List<SongItem>>(emptyList())
    val songList: StateFlow<List<SongItem>> = _songList.asStateFlow()
    internal val songListSnapshot = _songList.snapshots

    private val _isQueueExpanded = MutableStateFlow(false)
    val isQueueExpanded: StateFlow<Boolean> = _isQueueExpanded.asStateFlow()
    fun setQueueExpanded(expanded: Boolean) {
        _isQueueExpanded.value = expanded
    }

    private val _localSongs = MetadataState<List<SongItem>>(emptyList())
    val localSongs: StateFlow<List<SongItem>> = _localSongs.asStateFlow()
    private val _librarySourceSnapshot = MutableStateFlow(LibrarySourceSnapshot(emptyList()))
    internal val librarySourceSnapshot: StateFlow<LibrarySourceSnapshot> = _librarySourceSnapshot.asStateFlow()

    // Dynamic blend color extracted from album art — drives the activity-level mini player background
    private val _miniPlayerBlendColor = MutableStateFlow(0)
    val miniPlayerBlendColor: StateFlow<Int> = _miniPlayerBlendColor.asStateFlow()

    private val _bottomNavTranslationY = MutableStateFlow(0f)
    val bottomNavTranslationY: StateFlow<Float> = _bottomNavTranslationY.asStateFlow()
    fun setBottomNavTranslationY(translation: Float) {
        _bottomNavTranslationY.value = translation
    }

    private val _bottomNavHeight = MutableStateFlow(0f)
    val bottomNavHeight: StateFlow<Float> = _bottomNavHeight.asStateFlow()
    fun setBottomNavHeight(height: Float) {
        _bottomNavHeight.value = height
    }

    private val _playerBackgroundColor = MutableStateFlow(0xFF0F0F0F.toInt())
    val playerBackgroundColor: StateFlow<Int> = _playerBackgroundColor.asStateFlow()

    private val _dynamicThemeSeed = MutableStateFlow<Int?>(null)
    val dynamicThemeSeed: StateFlow<Int?> = _dynamicThemeSeed.asStateFlow()

    private val _currentSongIndex = MutableStateFlow(-1)
    val currentSongIndex: StateFlow<Int> = _currentSongIndex.asStateFlow()

    private val _currentSong = MetadataState<SongItem?>(null)
    val currentSong: StateFlow<SongItem?> = _currentSong.asStateFlow()
    private val _isVideoModeEnabled = MutableStateFlow(false)
    val isVideoModeEnabled: StateFlow<Boolean> = _isVideoModeEnabled.asStateFlow()
    internal val currentSongSnapshot = _currentSong.snapshots

    private val _currentSongArtwork = MutableStateFlow<ByteArray?>(null)

    private val _shouldPromptEffects = MutableStateFlow(false)

    private val _effectsRefreshTrigger = MutableStateFlow(false)


    // Lyrics State (Delegated to Controller)
    val lyricsController = PlayerLyricsStateController(TAG, onMetadataRepaired = { original, title, artist ->
        if (_currentSong.value?.sameTrackAs(original) == true) applyRecoveredMetadata(original, title, artist)
    })

    // Effects settings
    private val _is8DEnabled = MutableStateFlow(false)
    val is8DEnabled: StateFlow<Boolean> = _is8DEnabled.asStateFlow()

    private val _isBassEnabled = MutableStateFlow(false)
    val isBassEnabled: StateFlow<Boolean> = _isBassEnabled.asStateFlow()

    private val _isReverbEnabled = MutableStateFlow(false)
    val isReverbEnabled: StateFlow<Boolean> = _isReverbEnabled.asStateFlow()

    private val _reverbPreset = MutableStateFlow<Short>(0)
    val reverbPreset: StateFlow<Short> = _reverbPreset.asStateFlow()

    private val _speed8D = MutableStateFlow(0.2f)
    val speed8D: StateFlow<Float> = _speed8D.asStateFlow()

    private val _bassBoost = MutableStateFlow(0)
    val bassBoost: StateFlow<Int> = _bassBoost.asStateFlow()

    // 5-Band Equalizer
    private val _isEqualizerEnabled = MutableStateFlow(false)
    val isEqualizerEnabled: StateFlow<Boolean> = _isEqualizerEnabled.asStateFlow()

    private val _eqBand1 = MutableStateFlow(0) // 60Hz
    private val _eqBand2 = MutableStateFlow(0) // 230Hz
    private val _eqBand3 = MutableStateFlow(0) // 910Hz
    private val _eqBand4 = MutableStateFlow(0) // 3600Hz
    private val _eqBand5 = MutableStateFlow(0) // 14000Hz

    val eqBand1: StateFlow<Int> = _eqBand1.asStateFlow()
    val eqBand2: StateFlow<Int> = _eqBand2.asStateFlow()
    val eqBand3: StateFlow<Int> = _eqBand3.asStateFlow()
    val eqBand4: StateFlow<Int> = _eqBand4.asStateFlow()
    val eqBand5: StateFlow<Int> = _eqBand5.asStateFlow()

    // Loudness Enhancer
    private val _isLoudnessEnabled = MutableStateFlow(false)
    val isLoudnessEnabled: StateFlow<Boolean> = _isLoudnessEnabled.asStateFlow()

    private val _loudnessGain = MutableStateFlow(0) // 0-12 dB
    val loudnessGain: StateFlow<Int> = _loudnessGain.asStateFlow()

    // Balance (L/R)
    private val _balance = MutableStateFlow(0f) // -50.0 to +50.0
    val balance: StateFlow<Float> = _balance.asStateFlow()

    // Playback Speed
    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _isPitchMatched = MutableStateFlow(true)
    val isPitchMatched: StateFlow<Boolean> = _isPitchMatched.asStateFlow()

    // Shuffle & Repeat
    private val _isShuffleEnabled = MutableStateFlow(false)
    val isShuffleEnabled: StateFlow<Boolean> = _isShuffleEnabled.asStateFlow()

    private val _repeatMode = MutableStateFlow(REPEAT_OFF)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    private val _favoriteSongIds = MutableStateFlow<Set<Long>>(emptySet())
    val favoriteSongIds: StateFlow<Set<Long>> = _favoriteSongIds.asStateFlow()

    // Favorites
    private val _isCurrentSongFavorite = MutableStateFlow(false)
    val isCurrentSongFavorite: StateFlow<Boolean> = _isCurrentSongFavorite.asStateFlow()

    private val _isCurrentSongDisliked = MutableStateFlow(false)
    val isCurrentSongDisliked: StateFlow<Boolean> = _isCurrentSongDisliked.asStateFlow()

    // Haptics
    private val _isHapticsEnabled = MutableStateFlow(appContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).getBoolean("haptics_enabled", false))
    val isHapticsEnabled: StateFlow<Boolean> = _isHapticsEnabled.asStateFlow()

    // Service Reference
    private val _audioServiceState = MutableStateFlow<AudioPlaybackService?>(null)
    val audioServiceState: StateFlow<AudioPlaybackService?> = _audioServiceState.asStateFlow()

    private val _likesCount = MutableStateFlow("Like")
    val likesCount: StateFlow<String> = _likesCount.asStateFlow()
    val likesCountFlow get() = likesCount

    private val _showSignInDialog = MutableStateFlow(false)
    val showSignInDialog: StateFlow<Boolean> = _showSignInDialog.asStateFlow()

    private val _isPlayerExpanded = MutableStateFlow(false)
    val isPlayerExpanded: StateFlow<Boolean> = _isPlayerExpanded.asStateFlow()

    fun setPlayerExpanded(expanded: Boolean) {
        _isPlayerExpanded.value = expanded
    }

    private val _playerExpansionFraction = MutableStateFlow(0f)
    val playerExpansionFraction: StateFlow<Float> = _playerExpansionFraction.asStateFlow()

    fun setPlayerExpansionFraction(fraction: Float) {
        _playerExpansionFraction.value = fraction
    }

    private val _isPlaybackReady = MutableStateFlow(false)
    val isPlaybackReady: StateFlow<Boolean> = _isPlaybackReady.asStateFlow()

    fun setPlaybackReady(ready: Boolean) {
        _isPlaybackReady.value = ready
    }

    fun dismissSignInDialog() {
        _showSignInDialog.value = false
    }

    // ========== SLEEP TIMER SYSTEM ==========
    enum class SleepTimerMode {
        OFF,
        END_OF_SONG,
        END_OF_QUEUE,
        CUSTOM
    }

    private val _sleepTimerMode = MutableStateFlow(SleepTimerMode.OFF)
    val sleepTimerMode: StateFlow<SleepTimerMode> = _sleepTimerMode.asStateFlow()

    private val _sleepTimerEndTime = MutableStateFlow(0L)
    val sleepTimerEndTime: StateFlow<Long> = _sleepTimerEndTime.asStateFlow()

    private var sleepTimerJob: Job? = null

    fun setSleepTimerMode(mode: SleepTimerMode) {
        _sleepTimerMode.value = mode
        if (mode != SleepTimerMode.CUSTOM) {
            sleepTimerJob?.cancel()
            sleepTimerJob = null
            _sleepTimerEndTime.value = 0L
        }
    }

    fun startCustomSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        _sleepTimerMode.value = SleepTimerMode.CUSTOM
        val endTime = System.currentTimeMillis() + (minutes * 60 * 1000L)
        _sleepTimerEndTime.value = endTime
        scheduleSleepTimer(endTime)
    }

    private fun scheduleSleepTimer(endTime: Long) {
        sleepTimerJob?.cancel()
        sleepTimerJob = bgScope.launch(Dispatchers.Main) {
            delay((endTime - System.currentTimeMillis()).coerceAtLeast(0L))
            if (_sleepTimerMode.value == SleepTimerMode.CUSTOM) {
                pauseAudio()
                setSleepTimerMode(SleepTimerMode.OFF)
            }
        }
    }

    fun cancelSleepTimer() {
        setSleepTimerMode(SleepTimerMode.OFF)
    }

    // Dynamic likes count tracking
    private var baseLikesCountInt = 0

    private fun parseLikesCount(likesStr: String): Int {
        var str = likesStr.uppercase().trim().replace(",", "").replace(".", "")
        // Bail early on known non-numeric YouTube strings
        if (str.isBlank() || str == "LIKE" || str == "LIKED" ||
            str.contains("NO LIKE") || str.contains("HIDDEN") ||
            !str.any(Char::isDigit)) return 0

        var multiplier = 1
        when {
            str.endsWith("B") -> { multiplier = 1_000_000_000; str = str.removeSuffix("B") }
            str.endsWith("M") -> { multiplier = 1_000_000;     str = str.removeSuffix("M") }
            str.endsWith("K") -> { multiplier = 1_000;         str = str.removeSuffix("K") }
        }
        return ((str.toDoubleOrNull() ?: return 0) * multiplier).toInt()
    }

    private fun formatLikesCount(count: Int): String {
        if (count <= 0) return "Like"
        if (count < 10_000) { // Under 10,000 likes, show the exact count with commas for interactive increment visibility (e.g. 1,234 -> 1,235)
            return String.format(Locale.US, "%,d", count)
        }
        if (count < 1_000_000) {
            val k = count / 1_000.0
            return String.format(Locale.US, "%.1fK", k).replace(".0K", "K")
        }
        val m = count / 1_000_000.0
        return String.format(Locale.US, "%.1fM", m).replace(".0M", "M")
    }

    private fun updateLikesCountDisplay(userLiked: Boolean) {
        if (baseLikesCountInt <= 0) {
            _likesCount.value = if (userLiked) "1" else "Like"
            return
        }
        val targetCount = if (userLiked) baseLikesCountInt + 1 else baseLikesCountInt
        _likesCount.value = formatLikesCount(targetCount)
    }

    private var engagementJob: Job? = null

    internal suspend fun repairEngagementArtist(song: SongItem, result: PlayerResult?) {
        val credit = result?.musicArtist ?: return
        if (result.videoId != song.videoId || ArtistCredit.known(song.artist) != null) return
        withContext(Dispatchers.Main.immediate) {
            if (_currentSong.value?.sameTrackAs(song) == true) applyArtistCredit(song, credit)
        }
    }

    private fun fetchEngagementAndHistoryForSong(song: SongItem) {
        engagementJob?.cancel()
        baseLikesCountInt = 0
        _likesCount.value = "Like"
        if (song.videoId.isNullOrEmpty()) {
            return
        }
        val settings = appContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        if (settings.getBoolean("data_saver", false) || settings.getString("audio_quality", "High") == "Data Saver") return

        engagementJob = bgScope.launch(Dispatchers.IO) {
            try {
                // Audio resolution and its first buffer take priority over optional likes requests.
                isPlaybackReady.first { it }
                delay(3_000)
                if (currentSong.value?.sameTrackAs(song) != true || !isPlaybackReady.value) return@launch
                // Initialize default state
                withContext(Dispatchers.Main) {
                    _likesCount.value = "Like"
                }
                baseLikesCountInt = 0

                // Fetch player info for likes count
                val playerResult = YouTubeMusic.player(song.videoId).getOrNull()
                repairEngagementArtist(song, playerResult)

                // Fallback Chain for Real Likes Count
                var likesCountStr = playerResult?.likesCount
                var remoteLikeStatus: Boolean?

                // Always try nextYoutubeWeb endpoint (highly reliable for authenticated like status and guest likes)
                try {
                    val nextYoutubeWebJson = InnerTubeClient.nextYoutubeWeb(song.videoId)
                    remoteLikeStatus = parseLikeStatusFromNextResponse(nextYoutubeWebJson)
                    if (likesCountStr.isNullOrBlank()) {
                        likesCountStr = parseLikesFromNextResponse(nextYoutubeWebJson)
                        if (!likesCountStr.isNullOrBlank()) {
                            Log.d("LikesFix", "Count resolved from nextYoutubeWeb: $likesCountStr")
                        }
                    }
                    if (remoteLikeStatus != null) {
                        Log.d("LikesFix", "Remote like status resolved: $remoteLikeStatus")
                        withContext(Dispatchers.Main) {
                            favoritesManager?.setFavorite(song.id, remoteLikeStatus)
                            _isCurrentSongFavorite.value = remoteLikeStatus
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("LikesFix", "nextYoutubeWeb failed: ${e.message}")
                }

                // Fallback 2: Try nextAndroid endpoint (extremely reliable for mobile engagement/exact likes)
                if (likesCountStr.isNullOrBlank()) {
                    try {
                        val nextAndroidJson = InnerTubeClient.nextAndroid(song.videoId)
                        likesCountStr = parseLikesFromNextResponse(nextAndroidJson)
                        if (!likesCountStr.isNullOrBlank()) {
                            Log.d("LikesFix", "Count resolved from nextAndroid: $likesCountStr")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("LikesFix", "nextAndroid failed: ${e.message}")
                    }
                }

                // Fallback 3: Try next web remix endpoint
                if (likesCountStr.isNullOrBlank()) {
                    try {
                        val nextJson = InnerTubeClient.next(song.videoId)
                        likesCountStr = parseLikesFromNextResponse(nextJson)
                        if (!likesCountStr.isNullOrBlank()) {
                            Log.d("LikesFix", "Count resolved from next(WEB_REMIX): $likesCountStr")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("LikesFix", "next(WEB_REMIX) failed: ${e.message}")
                    }
                }

                if (likesCountStr.isNullOrBlank()) {
                    Log.e("LikesFix", "All tiers failed — no likes count found for videoId=${song.videoId}")
                }

                likesCountStr?.let { count ->
                    baseLikesCountInt = parseLikesCount(count)
                    // Post to Main thread safely to update display Flow
                    withContext(Dispatchers.Main) {
                        updateLikesCountDisplay(_isCurrentSongFavorite.value)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to report playback start or fetch engagement: ${e.message}")
            }
        }
    }

    private fun parseLikeStatusFromNextResponse(json: JsonElement): Boolean? {
        if (json.isJsonObject) {
            val obj = json.asJsonObject
            
            // ── CHECK 0b (NEW): segmentedLikeDislikeButtonViewModel ─────────────
            // Newer ViewComponent-based layout (YouTube 2025+)
            if (obj.has("segmentedLikeDislikeButtonViewModel")) {
                val vm = obj.getAsJsonObject("segmentedLikeDislikeButtonViewModel")
                val lbvm = vm.get("likeButtonViewModel")
                if (lbvm != null && lbvm.isJsonObject) {
                    val lbvmObj = lbvm.asJsonObject
                    // Check for nested toggleButtonViewModel configurations
                    lbvmObj.path("toggleButtonViewModel.toggleButtonViewModel.isToggled")?.asBoolean?.let { return it }
                    lbvmObj.path("toggleButtonViewModel.isToggled")?.asBoolean?.let { return it }
                }
            }

            if (obj.has("likeButtonViewModel")) {
                val lbvmObj = obj.getAsJsonObject("likeButtonViewModel")
                lbvmObj.path("toggleButtonViewModel.toggleButtonViewModel.isToggled")?.asBoolean?.let { return it }
                lbvmObj.path("toggleButtonViewModel.isToggled")?.asBoolean?.let { return it }
            }

            // Check for segmentedLikeDislikeButtonRenderer
            if (obj.has("segmentedLikeDislikeButtonRenderer")) {
                val seg = obj.getAsJsonObject("segmentedLikeDislikeButtonRenderer")
                val likeButtonEl = seg.get("likeButton")
                if (likeButtonEl != null && likeButtonEl.isJsonObject) {
                    val inner = likeButtonEl.asJsonObject
                    if (inner.has("toggleButtonRenderer")) {
                        val tbr = inner.getAsJsonObject("toggleButtonRenderer")
                        return tbr.get("isToggled")?.asBoolean ?: false
                    }
                    if (inner.has("likeButtonRenderer")) {
                        val lbr = inner.getAsJsonObject("likeButtonRenderer")
                        val status = lbr.get("likeStatus")?.asString
                        if (status != null) {
                            return status == "LIKE"
                        }
                    }
                }
            }
            
            // Check for toggleButtonRenderer representing LIKE icon
            if (obj.has("toggleButtonRenderer")) {
                val toggleRenderer = obj.getAsJsonObject("toggleButtonRenderer")
                val iconType = toggleRenderer.path("defaultIcon.iconType")?.asString 
                    ?: toggleRenderer.path("defaultIcon.icon.iconType")?.asString
                val isLikeButton = iconType == "LIKE" || iconType?.contains("THUMB", ignoreCase = true) == true || iconType?.contains("FAVORITE", ignoreCase = true) == true
                
                if (isLikeButton) {
                    return toggleRenderer.get("isToggled")?.asBoolean ?: false
                }
            }

            if (obj.has("likeButtonRenderer")) {
                val lbr = obj.getAsJsonObject("likeButtonRenderer")
                val status = lbr.get("likeStatus")?.asString
                if (status != null) {
                    return status == "LIKE"
                }
            }
            
            for (entry in obj.entrySet()) {
                val result = parseLikeStatusFromNextResponse(entry.value)
                if (result != null) return result
            }
        } else if (json.isJsonArray) {
            val arr = json.asJsonArray
            for (element in arr) {
                val result = parseLikeStatusFromNextResponse(element)
                if (result != null) return result
            }
        }
        return null
    }

    private fun parseLikesFromNextResponse(json: JsonElement): String? {
        if (json.isJsonObject) {
            val obj = json.asJsonObject

            // ── CHECK 0 (NEW): segmentedLikeDislikeButtonRenderer ──────────────
            // Current YouTube /next response format (2024-2025)
            if (obj.has("segmentedLikeDislikeButtonRenderer")) {
                val seg = obj.getAsJsonObject("segmentedLikeDislikeButtonRenderer")
                // Path: likeButton -> likeButtonRenderer -> likeCount / likesCount
                val likeButtonEl = seg.get("likeButton")
                if (likeButtonEl != null && likeButtonEl.isJsonObject) {
                    val inner = likeButtonEl.asJsonObject
                    if (inner.has("likeButtonRenderer")) {
                        val lbr = inner.getAsJsonObject("likeButtonRenderer")
                        val el = lbr.get("likeCount") ?: lbr.get("likesCount")
                        if (el != null && el.isJsonPrimitive) {
                            val s = el.asString
                            if (s.isNotBlank()) return s
                        }
                    }
                }
            }

            // ── CHECK 0b (NEW): segmentedLikeDislikeButtonViewModel ─────────────
            // Newer ViewComponent-based layout (YouTube 2025+)
            if (obj.has("segmentedLikeDislikeButtonViewModel")) {
                val vm = obj.getAsJsonObject("segmentedLikeDislikeButtonViewModel")
                // likeButtonViewModel -> likeCountEntity -> likeCountIfLiked / likeCountIfIndifferent
                val lbvm = vm.get("likeButtonViewModel")
                if (lbvm != null && lbvm.isJsonObject) {
                    val lbvmObj = lbvm.asJsonObject
                    // toggledText holds the "liked" count string
                    lbvmObj.path("toggleButtonViewModel.toggledText.styleText.style1.text.content")
                        ?.asString?.let { if (it.isNotBlank() && it.any(Char::isDigit)) return it }
                    // defaultText holds the unliked count string
                    lbvmObj.path("toggleButtonViewModel.defaultText.styleText.style1.text.content")
                        ?.asString?.let { if (it.isNotBlank() && it.any(Char::isDigit)) return it }
                }
            }
            
            // Check for factoidRenderer representing likes (Highly reliable standard YouTube engagement panel)
            if (obj.has("factoidRenderer")) {
                val factoid = obj.getAsJsonObject("factoidRenderer")
                val label = factoid.path("label.runs.0.text")?.asString 
                    ?: factoid.path("label.simpleText")?.asString
                val isLikesFactoid = label?.contains("like", ignoreCase = true) == true
                if (isLikesFactoid) {
                    factoid.path("value.simpleText")?.asString?.let { if (it.isNotBlank()) return it }
                    factoid.path("value.runs.0.text")?.asString?.let { if (it.isNotBlank()) return it }
                }
            }

            // Check for likeButtonRenderer
            if (obj.has("likeButtonRenderer")) {
                val likeRenderer = obj.getAsJsonObject("likeButtonRenderer")
                
                val likesCountEl = likeRenderer.get("likesCount") ?: likeRenderer.get("likeCount")
                if (likesCountEl != null) {
                    if (likesCountEl.isJsonPrimitive) {
                        val str = likesCountEl.asString
                        if (str.isNotBlank()) return str
                    } else if (likesCountEl.isJsonObject) {
                        val countObj = likesCountEl.asJsonObject
                        countObj.get("simpleText")?.asString?.let { if (it.isNotBlank()) return it }
                        countObj.getAsJsonArray("runs")?.firstOrNull()?.asJsonObject?.get("text")?.asString?.let {
                            if (it.isNotBlank()) return it
                        }
                    }
                }
                
                val likesText = likeRenderer.getAsJsonObject("likesCountText") ?: likeRenderer.getAsJsonObject("likeCountText")
                if (likesText != null) {
                    likesText.get("simpleText")?.asString?.let { if (it.isNotBlank()) return it }
                    likesText.getAsJsonArray("runs")?.firstOrNull()?.asJsonObject?.get("text")?.asString?.let {
                        if (it.isNotBlank()) return it
                    }
                }
            }
            
            // Check for toggleButtonRenderer representing LIKE icon
            if (obj.has("toggleButtonRenderer")) {
                val toggleRenderer = obj.getAsJsonObject("toggleButtonRenderer")
                val iconType = toggleRenderer.path("defaultIcon.iconType")?.asString 
                    ?: toggleRenderer.path("defaultIcon.icon.iconType")?.asString
                val isLikeButton = iconType == "LIKE" || iconType?.contains("THUMB", ignoreCase = true) == true || iconType?.contains("FAVORITE", ignoreCase = true) == true
                
                if (isLikeButton) {
                    toggleRenderer.path("defaultText.simpleText")?.asString?.let { if (it.isNotBlank()) return it }
                    toggleRenderer.path("defaultText.runs.0.text")?.asString?.let { if (it.isNotBlank()) return it }
                    toggleRenderer.path("toggledText.simpleText")?.asString?.let { if (it.isNotBlank()) return it }
                    toggleRenderer.path("toggledText.runs.0.text")?.asString?.let { if (it.isNotBlank()) return it }
                }
            }
            
            // Recurse down object entries
            for (entry in obj.entrySet()) {
                val result = parseLikesFromNextResponse(entry.value)
                if (result != null) return result
            }
        } else if (json.isJsonArray) {
            val arr = json.asJsonArray
            for (element in arr) {
                val result = parseLikesFromNextResponse(element)
                if (result != null) return result
            }
        }
        return null
    }

    private val _isCurrentSongDownloaded = MutableStateFlow(false)
    val isCurrentSongDownloaded: StateFlow<Boolean> = _isCurrentSongDownloaded.asStateFlow()

    private val _currentSongDownloadProgress = MutableStateFlow<Int?>(null)
    val currentSongDownloadProgress: StateFlow<Int?> = _currentSongDownloadProgress.asStateFlow()

    // ========== INITIALIZATION ==========

    init {
        initializeFavoritesAsync(appContext)
        loadLastPlaybackState()
        bgScope.launch(Dispatchers.Main) {
            currentSong.collectLatest { song ->
                engagementJob?.cancel()
                _likesCount.value = "Like"
                _isCurrentSongDisliked.value = false
                _currentSongArtwork.value = null
                if (serviceOwned) return@collectLatest
                if (song != null) {
                    reconcileStoredArtist(song)
                    fetchEngagementAndHistoryForSong(song)
                    // Load embedded artwork bytes for legacy notification/artwork references
                    val embedded = (song.getArtworkModel() as? LocalArtworkSource)?.let {
                        withContext(Dispatchers.IO) { LocalArtwork.embeddedPicture(appContext, it) }
                    }
                    _currentSongArtwork.value = embedded
                    
                    val colors = extractColorsFromArtwork(song, embedded)
                    _miniPlayerBlendColor.value = colors.first
                    _playerBackgroundColor.value = colors.second
                    _dynamicThemeSeed.value = colors.third.takeIf { it != 0 }

                } else {
                    _currentSongArtwork.value = null
                    _miniPlayerBlendColor.value = 0
                    _playerBackgroundColor.value = 0xFF0F0F0F.toInt()
                    _dynamicThemeSeed.value = null
                }
            }
        }

        observeDownloadProgress()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observeDownloadProgress() {
        bgScope.launch(Dispatchers.IO) {
            currentSong.map { it?.videoId to it }.distinctUntilChanged { old, new ->
                old.first == new.first && old.second?.id == new.second?.id
            }.flatMapLatest { (_, song) ->
                val videoId = song?.videoId
                when {
                    song == null -> flowOf(false to null)
                    videoId.isNullOrEmpty() -> flowOf(true to null)
                    else -> SongDownloader.downloadProgress.map { it[videoId] }
                        .distinctUntilChanged().map { progress ->
                            if (progress != null) false to progress
                            else SongDownloader.isSongDownloaded(appContext, song) to null
                        }
                }
            }.collect { (downloaded, progress) ->
                _isCurrentSongDownloaded.value = downloaded
                _currentSongDownloadProgress.value = progress
            }
        }
    }

    private suspend fun extractColorsFromArtwork(song: SongItem, embeddedArtwork: ByteArray?): Triple<Int, Int, Int> {
        val cacheKey = song.getArtworkCacheKey()
        paletteCache.get(cacheKey)?.let { return it }
        val artworkSource = embeddedArtwork ?: song.getArtworkModel()
        
        val request = ImageRequest.Builder(appContext)
            .data(artworkSource)
            .allowHardware(false) // Hardware Bitmaps are not allowed for Palette extraction!
            .size(112)
            .build()
            
        val colors = withContext(Dispatchers.Default) {
            var bitmap: Bitmap? = null
            try {
                val result = appContext.imageLoader.execute(request)
                if (result is SuccessResult) {
                    bitmap = (result.drawable as? BitmapDrawable)?.bitmap
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Coil failed to load album art for palette: ${e.message}")
            }

            if (bitmap != null) {
                try {
                    val palette = Palette.from(bitmap)
                        .maximumColorCount(24) // More swatches for richer seed selection
                        .generate()
                    
                    // 1. Extract palette swatches and pick the most chromatic + relevant accent
                    val allSwatches = palette.swatches
                    val totalPopulation = allSwatches.sumOf { it.population }.coerceAtLeast(1)
                    val candidateSwatches = listOfNotNull(
                        palette.vibrantSwatch,
                        palette.darkVibrantSwatch,
                        palette.lightVibrantSwatch,
                        palette.mutedSwatch,
                        palette.darkMutedSwatch,
                        palette.lightMutedSwatch,
                        palette.dominantSwatch
                    )
                    val bestAccentSwatch = candidateSwatches.maxByOrNull { swatch ->
                        val sat = swatch.hsl[1]
                        val pop = swatch.population.toFloat() / totalPopulation.toFloat()
                        sat * (0.25f + pop)
                    }
                    val accentColor = bestAccentSwatch?.rgb
                        ?: palette.getVibrantColor(palette.getDominantColor(0xFF8338EC.toInt()))

                    // 2. Extract the dominant color as background seed
                    val baseBgColor = palette.getDominantColor(0xFF0F0F0F.toInt())
                    
                    // 3. Pick the best seed for theme generation (prefer vibrant, fall back to accent)
                    val themeSeed = (palette.vibrantSwatch?.rgb
                        ?: palette.lightVibrantSwatch?.rgb
                        ?: palette.darkVibrantSwatch?.rgb
                        ?: bestAccentSwatch?.rgb
                        ?: palette.dominantSwatch?.rgb
                        ?: accentColor)
                    
                    // Convert both to HSL for precise visual enhancements
                    val accentHsl = FloatArray(3)
                    val bgHsl = FloatArray(3)
                    ColorUtils.colorToHSL(accentColor, accentHsl)
                    ColorUtils.colorToHSL(baseBgColor, bgHsl)
                    
                    // Detect monochrome only when palette is truly near-grayscale.
                    val maxChannelDelta = maxOf(
                        abs(Color.red(baseBgColor) - Color.green(baseBgColor)),
                        abs(Color.green(baseBgColor) - Color.blue(baseBgColor)),
                        abs(Color.blue(baseBgColor) - Color.red(baseBgColor))
                    ) / 255f
                    val colorfulPopulation = allSwatches
                        .filter { it.hsl[1] >= 0.16f }
                        .sumOf { it.population }
                    val colorfulRatio = colorfulPopulation.toFloat() / totalPopulation.toFloat()
                    val isMonochromatic = (
                        colorfulRatio < 0.08f &&
                            bgHsl[1] < 0.14f &&
                            accentHsl[1] < 0.18f &&
                            maxChannelDelta < 0.09f
                        ) || (bgHsl[1] < 0.06f && accentHsl[1] < 0.08f)
                    
                    val finalAccent = if (isMonochromatic) {
                        // For grayscale/monochromatic art, apply a matching pure white accent color (saturation = 0)
                        accentHsl[0] = 0f
                        accentHsl[1] = 0f
                        accentHsl[2] = 1f
                        ColorUtils.HSLToColor(accentHsl)
                    } else {
                        // For colorful art, boost the saturation and lightness of the extracted accent color so it pops
                        if (accentHsl[2] < 0.60f) {
                            accentHsl[2] = 0.65f // Elevate brightness for crisp contrast
                        }
                        if (accentHsl[1] < 0.30f) {
                            accentHsl[1] = 0.60f // Inject beautiful saturation to keep it vibrant
                        }
                        ColorUtils.HSLToColor(accentHsl)
                    }
                    
                    val finalBg = if (isMonochromatic) {
                        // For grayscale/monochromatic art, apply a pure neutral gray/charcoal background seed (saturation = 0)
                        bgHsl[0] = 0f
                        bgHsl[1] = 0f
                        bgHsl[2] = 0.30f
                        ColorUtils.HSLToColor(bgHsl)
                    } else {
                        // For colorful art, avoid muddy hue from near-gray dominant colors:
                        // if dominant saturation is low, borrow hue from accent and keep saturation tasteful.
                        if (bgHsl[1] < 0.16f) {
                            bgHsl[0] = accentHsl[0]
                            bgHsl[1] = (accentHsl[1] * 0.36f).coerceIn(0.18f, 0.40f)
                        } else {
                            bgHsl[1] = bgHsl[1].coerceIn(0.18f, 0.60f)
                        }
                        bgHsl[2] = bgHsl[2].coerceIn(0.22f, 0.48f)
                        ColorUtils.HSLToColor(bgHsl)
                    }

                    // Boost theme seed saturation for richer M3 palette generation
                    val seedHsl = FloatArray(3)
                    ColorUtils.colorToHSL(themeSeed, seedHsl)
                    if (!isMonochromatic && seedHsl[1] < 0.35f) {
                        seedHsl[1] = 0.50f
                    }
                    if (!isMonochromatic && seedHsl[2] < 0.30f) {
                        seedHsl[2] = 0.45f
                    }
                    val finalSeed = if (isMonochromatic) {
                        0xFF6750A4.toInt() // Fallback to M3 purple for grayscale art
                    } else {
                        ColorUtils.HSLToColor(seedHsl)
                    }
                    
                    return@withContext Triple(finalAccent, finalBg, finalSeed)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to generate Palette from bitmap: ${e.message}")
                }
            }

            // Sleek fallback colors (vibrant neon violet and elegant deep charcoal; 0 seed signals fallback to system palette)
            Triple(0xFF8338EC.toInt(), 0xFF0A0B0E.toInt(), 0)
        }
        paletteCache.put(cacheKey, colors)
        return colors
    }

    private fun initializeFavoritesAsync(context: Context) {
        if (favoritesManager != null || favoritesInitJob?.isActive == true) return
        favoritesInitJob = bgScope.launch(Dispatchers.IO) {
            val manager = FavoritesManager(context)
            withContext(Dispatchers.Main.immediate) {
                if (favoritesManager == null) favoritesManager = manager
                refreshFavorites()
            }
        }
    }

    fun initFavorites(context: Context) {
        initializeFavoritesAsync(context)
    }

    fun refreshFavorites() {
        val ids = favoritesManager?.favoriteIds?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet()
        _favoriteSongIds.value = ids
        _currentSong.value?.let { song ->
            val isFav = ids.contains(song.id)
            _isCurrentSongFavorite.value = isFav
            updateLikesCountDisplay(isFav)
        }
    }

    /**
     * Prime the player with its last persisted memory.
     */
    fun loadLastPlaybackState() {
        restorePlaybackState {
            val snapshot = PlaybackStateManager.getLastSelection(appContext) ?: return@restorePlaybackState null
            val rawSong = snapshot.song ?: return@restorePlaybackState null
            var repairedAny = false
            fun repairIfCorrupted(item: SongItem): SongItem {
                if (item.videoId != null || (!LocalTrackMetadata.looksQuestionMarkCorrupted(item.artist) &&
                        !LocalTrackMetadata.looksQuestionMarkCorrupted(item.title))) return item
                val fixed = LocalSongResolver.libraryMetadata(
                    appContext, item.contentUri, item.title, item.artist, item.path, null
                )
                val newTitle = fixed.title ?: item.title
                val newArtist = fixed.artist ?: item.artist
                if (newTitle == item.title && newArtist == item.artist) return item
                repairedAny = true
                return item.copy(title = newTitle, artist = newArtist).apply {
                    thumbnailUrl = item.thumbnailUrl
                    videoId = item.videoId
                    artistId = item.artistId
                    lufs = item.lufs
                    isExplicit = item.isExplicit
                    artworkVersion = item.artworkVersion
                    contentUri = item.contentUri
                    albumName = fixed.album ?: item.albumName
                }
            }
            val song = repairIfCorrupted(rawSong)
            val queue = snapshot.queue.map(::repairIfCorrupted)
            val lastPosition = PlaybackStateManager.getLastPosition(appContext)
            if (repairedAny) {
                PlaybackStateManager.saveState(appContext, song, lastPosition, queue, snapshot.index)
            }
            PlaybackRestoreSnapshot(song, queue, snapshot.index, lastPosition)
        }
    }

    /** The delayed disk snapshot belongs only to the selection present when restoration began. */
    internal fun restorePlaybackState(read: suspend () -> PlaybackRestoreSnapshot?): Job {
        invalidatePlaybackRestore()
        val request = playbackRestoreGeneration
        return bgScope.launch(Dispatchers.IO) {
            val saved = read()?.withQueueCredit() ?: return@launch
            withContext(Dispatchers.Main) {
                if (request != playbackRestoreGeneration || _currentSong.value != null ||
                    audioService?.player?.currentMediaItem != null) return@withContext
                val lastSong = saved.song
                _songList.value = saved.queue
                _currentSongIndex.value = saved.index
                _currentSong.value = lastSong
                syncVideoModeForSong(lastSong)
                _duration.value = lastSong.duration.toInt()
                _currentPosition.value = saved.positionMs.coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                _songUri.value = lastSong.preparePlaybackUri()
                // Binding can finish before storage. Both completion orders must prepare once.
                audioService?.let(::prepareRestoredSelection)
            }
        }.also { playbackRestoreJob = it }
    }

    private fun invalidatePlaybackRestore() {
        playbackRestoreGeneration += 1L
        playbackRestoreJob?.cancel()
        playbackRestoreJob = null
    }

    private fun prepareRestoredSelection(service: AudioPlaybackService) {
        if (service.player.currentMediaItem != null) return
        val song = _currentSong.value ?: return
        val uri = _songUri.value ?: return
        if (service.getCurrentSourceUri() == uri) return
        Log.d(TAG, "Preparing retained selection: ${song.title} at pos ${_currentPosition.value}")
        if (pendingPlaybackStart) service.loadAndPlay(uri, _currentPosition.value.toLong(), song)
        else service.loadAudio(uri, _currentPosition.value.toLong(), song)
        pendingPlaybackStart = false
    }

    fun savePlaybackState() {
        val song = _currentSong.value ?: return
        val queue = _songList.value
        val idx = _currentSongIndex.value
        val pos = _currentPosition.value

        PlaybackStateManager.saveState(
            appContext,
            song,
            pos.toLong(),
            queue,
            idx
        )
    }

    // ========== SERVICE & MANAGERS ==========


    val isProcessingFlow get() = isProcessing
    val processingProgressFlow get() = processingProgress
    val isEqualizerEnabledFlow get() = isEqualizerEnabled
    val isBassEnabledFlow get() = isBassEnabled
    val isReverbEnabledFlow get() = isReverbEnabled
    val isLoudnessEnabledFlow get() = isLoudnessEnabled
    val is8DEnabledFlow get() = is8DEnabled
    val bassBoostFlow get() = bassBoost
    val reverbPresetFlow get() = reverbPreset
    val loudnessGainFlow get() = loudnessGain
    val balanceFlow get() = balance
    val playbackSpeedFlow get() = playbackSpeed
    val isPitchMatchedFlow get() = isPitchMatched
    val eqBand1Flow get() = eqBand1
    val eqBand2Flow get() = eqBand2
    val eqBand3Flow get() = eqBand3
    val eqBand4Flow get() = eqBand4
    val eqBand5Flow get() = eqBand5
    val songListFlow get() = songList
    val currentSongIndexFlow get() = currentSongIndex
    val isCurrentSongFavoriteFlow get() = isCurrentSongFavorite
    
    // Lyrics delegated flows
    val syncedLyrics get() = lyricsController.syncedLyrics
    val plainLyrics get() = lyricsController.plainLyrics
    val isLyricsLoading get() = lyricsController.isLoading
    val lyricsError get() = lyricsController.error
    val isLyricsModeEnabled get() = lyricsController.isLyricsModeEnabled
    val providerResults get() = lyricsController.providerResults
    val selectedProvider get() = lyricsController.selectedProvider

    // ========== PLAYBACK CONTROLS ==========

    fun playAudio() {
        if (audioService == null && _currentSong.value != null) {
            pendingPlaybackStart = true
            onRequestAudioServiceBind?.invoke()
        }
        audioService?.play()
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_play_pause")
    }
    fun pauseAudio() {
        pendingPlaybackStart = false
        audioService?.pause()
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_play_pause")
    }
    fun seekTo(position: Int) {
        relatedQueueJob?.cancel()
        audioService?.seekTo(position)
    }
    fun toggleFavorite(songId: Long) = toggleFavorite()

    fun toggleFavorite() {
        val song = _currentSong.value ?: return
        val manager = favoritesManager ?: return

        // Guard guest likes: Prompts premium Sign In Dialog
        if (!AccountManager.isLoggedIn(appContext)) {
            _showSignInDialog.value = true
            return
        }

        val newState = !manager.isFavorite(song.id)
        manager.setFavorite(song.id, newState)
        _isCurrentSongFavorite.value = newState
        updateLikesCountDisplay(newState)
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_favorite")

        // If we liked it, we cannot have it disliked
        if (newState) {
            _isCurrentSongDisliked.value = false
        }

        audioService?.updateWidgetState(_isPlaying.value)
        com.lumen.audio.data.lastfm.LastFmRepository.getInstance(application)
            .engine.onTrackLovedChanged(song.title, song.artist, newState)

        if (newState && !song.videoId.isNullOrEmpty() &&
            com.lumen.audio.service.PlaybackQolPreferences(appContext).autoDownloadFavorites
        ) {
            com.lumen.audio.util.SongDownloader.downloadSong(appContext, song)
        }

        // Sync like status to YouTube Music in the background
        if (!song.videoId.isNullOrEmpty()) {
            bgScope.launch(Dispatchers.IO) {
                try {
                    val status = if (newState) {
                        YouTubeMusic.LikeStatus.LIKE
                    } else {
                        YouTubeMusic.LikeStatus.INDIFFERENT
                    }
                    val result = YouTubeMusic.updateLikeStatus(song.videoId!!, status)
                    Log.d(TAG, "Synced like status to YouTube Music for ${song.title}: success=${result.getOrDefault(false)}")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to sync like to YouTube Music: ${e.message}")
                }
            }
        }
    }

    fun toggleDislike() {
        val song = _currentSong.value ?: return
        
        // Guard guest dislikes: Prompts premium Sign In Dialog
        if (!AccountManager.isLoggedIn(appContext)) {
            _showSignInDialog.value = true
            return
        }

        val newState = !_isCurrentSongDisliked.value
        _isCurrentSongDisliked.value = newState

        // If we are now disliking, we cannot have it liked
        if (newState && _isCurrentSongFavorite.value) {
            val manager = favoritesManager
            if (manager != null) {
                manager.setFavorite(song.id, false)
                _isCurrentSongFavorite.value = false
                updateLikesCountDisplay(false)
            }
        }

        audioService?.updateWidgetState(_isPlaying.value)

        // Sync dislike status to YouTube Music in the background
        if (!song.videoId.isNullOrEmpty()) {
            bgScope.launch(Dispatchers.IO) {
                try {
                    val status = if (newState) {
                        YouTubeMusic.LikeStatus.DISLIKE
                    } else {
                        YouTubeMusic.LikeStatus.INDIFFERENT
                    }
                    val result = YouTubeMusic.updateLikeStatus(song.videoId!!, status)
                    Log.d(TAG, "Synced dislike status to YouTube Music for ${song.title}: success=${result.getOrDefault(false)}")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to sync dislike to YouTube Music: ${e.message}")
                }
            }
        }
    }

    fun toggleLoopMode() {
        val nextMode = when (_repeatMode.value) {
            REPEAT_OFF -> REPEAT_ALL
            REPEAT_ALL -> REPEAT_ONE
            else -> REPEAT_OFF
        }
        _repeatMode.value = nextMode
    }

    fun setRepeatMode(mode: Int) {
        val normalizedMode = when (mode) {
            REPEAT_OFF, REPEAT_ALL, REPEAT_ONE -> mode
            else -> REPEAT_OFF
        }
        if (_repeatMode.value != normalizedMode) {
            _repeatMode.value = normalizedMode
        }
    }

    fun updateSongIndexOnly(index: Int) {
        invalidatePlaybackRestore()
        _currentSongIndex.value = index
        if (index in _songList.value.indices) {
            val song = _songList.value[index]
            recordSelection(song)
            if (_currentSong.value?.id != song.id) {
                lyricsController.clearForSongChange(song)
            }
            _currentSong.value = song
            syncVideoModeForSong(song)
            _songUri.value = song.preparePlaybackUri()
            _currentPosition.value = audioService?.player?.currentPosition?.toInt()?.coerceAtLeast(0) ?: 0
            savePlaybackState()
        }
    }
    fun postIsProcessing(processing: Boolean) {
        _isProcessing.value = processing
    }

    fun triggerEffectsRefresh() {
        _effectsRefreshTrigger.value = !_effectsRefreshTrigger.value
    }
    
    fun retryLyrics() = lyricsController.retryLyrics(appContext, _currentSong.value)

    fun fetchLyrics() = lyricsController.fetchLyrics(appContext, _currentSong.value)

    fun fetchLyricsForCurrentSong() = fetchLyrics()

    fun setLyricsModeEnabled(enabled: Boolean) {
        lyricsController.setLyricsModeEnabled(enabled)
    }

    fun selectLyricsProvider(providerName: String) {
        lyricsController.selectProvider(providerName)
    }


    fun setIsPlaying(playing: Boolean) {
        if (!playing) relatedQueueJob?.cancel()
        _isPlaying.value = playing
    }

    fun postIsPlaying(playing: Boolean) {
        _isPlaying.value = playing
    }

    fun setCurrentPosition(position: Int) {
        _currentPosition.value = position
    }

    fun setDuration(dur: Int) {
        _duration.value = dur
    }

    // ========== AUDIO EFFECTS ==========

    fun set8DEnabled(enabled: Boolean) {
        if (enabled && _isReverbEnabled.value) {
            setReverbEnabled(false)
        }
        _is8DEnabled.value = enabled
        audioService?.set8DEnabled(enabled)
    }

    fun setBassEnabled(enabled: Boolean) {
        _isBassEnabled.value = enabled
        audioService?.setBassEnabled(enabled)
    }

    fun setBassBoost(boost: Int) {
        _bassBoost.value = boost
        if (audioService != null) {
            if (_isEqualizerEnabled.value && boost > 0) {
                if (_eqBand1.value > 500) setEqBand1(500)
            }
            audioService?.setBassBoost(boost)
        }
    }

    fun setReverbEnabled(enabled: Boolean) {
        if (enabled && _is8DEnabled.value) {
            set8DEnabled(false)
        }
        _isReverbEnabled.value = enabled
        audioService?.setReverbEnabled(enabled)
    }

    fun setReverbPreset(preset: Int) {
        val shortPreset = preset.toShort()
        _reverbPreset.value = shortPreset
        audioService?.setReverbPreset(shortPreset)
    }

    fun setEqualizerEnabled(enabled: Boolean) {
        _isEqualizerEnabled.value = enabled
        if (audioService != null) {
            audioService?.setEqualizerEnabled(enabled)
            if (enabled && _isLoudnessEnabled.value) {
                if (_loudnessGain.value > 800) setLoudnessGain(600)
            }
        }
    }

    fun setEqBand1(gainDb: Int) { _eqBand1.value = gainDb; audioService?.setEqBandGain(0, gainDb) }
    fun setEqBand2(gainDb: Int) { _eqBand2.value = gainDb; audioService?.setEqBandGain(1, gainDb) }
    fun setEqBand3(gainDb: Int) { _eqBand3.value = gainDb; audioService?.setEqBandGain(2, gainDb) }
    fun setEqBand4(gainDb: Int) { _eqBand4.value = gainDb; audioService?.setEqBandGain(3, gainDb) }
    fun setEqBand5(gainDb: Int) { _eqBand5.value = gainDb; audioService?.setEqBandGain(4, gainDb) }

    fun setLoudnessEnabled(enabled: Boolean) {
        _isLoudnessEnabled.value = enabled
        audioService?.setLoudnessEnabled(enabled)
    }

    fun setLoudnessGain(gain: Int) {
        _loudnessGain.value = gain
        audioService?.setLoudnessGain(gain)
    }

    fun setBalance(balanceValue: Float) {
        _balance.value = balanceValue
        audioService?.setBalance(balanceValue)
    }

    fun setPlaybackSpeed(speed: Float) {
        _playbackSpeed.value = speed
        audioService?.setPlaybackSpeed(speed, _isPitchMatched.value)
    }

    fun setPitchMatched(enabled: Boolean) {
        _isPitchMatched.value = enabled
        audioService?.setPlaybackSpeed(_playbackSpeed.value, enabled)
    }

    // ========== LIBRARY MANAGEMENT ==========

    fun playQueue(songs: List<SongItem>, startIndex: Int) {
        if (startIndex !in songs.indices) return
        val activeIndex = _currentSong.value?.let { songs.indexOfTrack(it, _currentSongIndex.value) } ?: -1
        setSongList(songs)
        _currentSongIndex.value = activeIndex
        playSongAtIndex(startIndex)
    }

    fun setSongList(songs: List<SongItem>) {
        queueRevision++
        cancelRadioRequest()
        radioTracks.clear()
        radioContinuation = null
        radioSuppressed = false
        playedIds.clear()
        updateQueue(songs)
    }

    fun appendToQueueIfCurrent(revision: Long, songs: List<SongItem>): Boolean {
        if (revision != queueRevision || _songList.value.isEmpty()) return false
        if (songs.isNotEmpty()) {
            updateQueue(_songList.value + songs)
            audioService?.refreshNativeQueue()
            savePlaybackState()
        }
        return true
    }

    private fun updateQueue(songs: List<SongItem>) {
        invalidatePlaybackRestore()
        _songList.value = songs.retainQueueCredits(_songList.value, _currentSong.value)
        val current = _currentSong.value
        if (current != null && ArtistCredit.known(current.artist) == null) {
            _songList.value.firstOrNull { it.sameTrackAs(current) && ArtistCredit.known(it.artist) != null }
                ?.let { applyArtistCredit(it, it.artist) }
        }
        if (songs.isEmpty()) {
            _currentSongIndex.value = -1
        }
        Log.d(TAG, "Song list updated: ${songs.size} songs")
    }

    fun setLocalSongs(songs: List<SongItem>) {
        _localSongs.value = songs
        _librarySourceSnapshot.value = LibrarySourceSnapshot(songs)
        if (songs.isEmpty()) return
        bgScope.launch(Dispatchers.IO) {
            val credits = songs.mapNotNull { song -> ArtistCredit.known(song.artist)?.let { song.storageId to it } }.toMap()
            reconcileArtistRows(credits)
            withContext(Dispatchers.Main) {
                val current = _currentSong.value ?: return@withContext
                if (_librarySourceSnapshot.value.songs === songs && ArtistCredit.known(current.artist) == null &&
                    current.videoId.isNullOrBlank() && current.id >= 0) {
                    applyArtistCredit(current, credits[current.storageId])
                }
            }
        }
    }

    private fun reconcileStoredArtist(song: SongItem) {
        bgScope.launch(Dispatchers.IO) {
            val known = ArtistCredit.known(song.artist) ?: _librarySourceSnapshot.value.songs.firstOrNull(song::sameTrackAs)?.artist
            val stored = reconcileArtistRows(mapOf(song.storageId to known))[song.storageId]
            if (stored != null && ArtistCredit.known(song.artist) == null) {
                withContext(Dispatchers.Main) { applyArtistCredit(song, stored) }
            }
        }
    }

    private suspend fun reconcileArtistRows(candidates: Map<String, String?>): Map<String, String> = try {
        playlistDao.reconcileArtists(candidates)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w(TAG, "Could not reconcile saved artist credits", error)
        emptyMap()
    }

    /** Update credit in place for every occurrence. Playback and the queue cursor stay on their track. */
    internal fun applyArtistCredit(original: SongItem, candidate: String?) {
        applyRecoveredMetadata(original, null, candidate)
    }

    private fun applyRecoveredMetadata(original: SongItem, title: String?, candidate: String?) {
        val artist = ArtistCredit.known(candidate)
        if (artist == null && title == null) return
        val queue = _songList.value
        val updatedQueue = queue.mergeTrackMetadata(original, artist, title)
        if (updatedQueue !== queue && radioTracks.isNotEmpty()) {
            queue.forEachIndexed { index, entry ->
                if (entry !== updatedQueue[index] && radioTracks.remove(entry)) radioTracks.add(updatedQueue[index])
            }
        }
        _songList.value = updatedQueue
        val current = _currentSong.value
        val updated = current?.takeIf(original::sameTrackAs)?.withRecoveredMetadata(artist, original.artistId, title)
        if (updated != null && updated !== current) {
            _currentSong.value = updated
            syncVideoModeForSong(updated)
            audioService?.updateSelectedMetadata(updated)
        }
        if (updatedQueue !== queue || updated != null && updated !== current) {
            savePlaybackState()
            // A prepared (or queued) track may receive a credit before it becomes current.
            if (updated == null && artist != null) reconcileStoredArtist(original.withRecoveredMetadata(artist))
        }
    }

    /** Refresh the existing track's cover and metadata without restarting playback. */
    fun refreshEditedSong(original: SongItem, title: String, artist: String) {
        fun edited(song: SongItem): SongItem =
            song.withMetadata(title, ArtistCredit.known(artist) ?: ArtistCredit.known(song.artist).orEmpty())
        fun matches(song: SongItem) = song.id == original.id && song.contentUri == original.contentUri
        setLocalSongs(_librarySourceSnapshot.value.songs.map { if (matches(it)) edited(it) else it })
        updateQueue(_songList.value.map { if (matches(it)) edited(it) else it })
        _currentSong.value?.takeIf(::matches)?.let { current ->
            val updated = edited(current)
            setCurrentSong(updated)
            audioService?.setSongMetadataForSong(updated)
        }
        com.lumen.audio.ui.widget.LumenWidgetProvider.updateAllWidgets(
            appContext, _currentSong.value, _isPlaying.value, _currentPosition.value, _duration.value, null
        )
    }

    fun setCurrentSong(song: SongItem?) {
        invalidatePlaybackRestore()
        if (_currentSong.value?.id != song?.id) {
            lyricsController.clearForSongChange(song)
        }
        _currentSong.value = song
        syncVideoModeForSong(song)
    }

    private fun syncVideoModeForSong(song: SongItem?) {
        when {
            song?.isRealMusicVideo == true -> _isVideoModeEnabled.value = true
            song?.hasRealVideo != true -> _isVideoModeEnabled.value = false
        }
    }

    fun setVideoModeEnabled(enabled: Boolean) {
        val song = _currentSong.value
        if (enabled && song?.hasRealVideo != true) {
            _isVideoModeEnabled.value = false
            audioService?.onCastVideoModeChanged(false)
            return
        }
        _isVideoModeEnabled.value = enabled
        audioService?.onCastVideoModeChanged(enabled)
    }

    fun playSongAtIndex(index: Int) {
        if (index !in _songList.value.indices) {
            Log.w(TAG, "Invalid song index: $index")
            return
        }
        relatedQueueJob?.cancel()
        if (audioService?.requestQueueTransition(index) == true) {
            invalidatePlaybackRestore()
            return
        }
        playSongAtIndexDirect(index)
    }

    fun playSongAtIndexDirect(index: Int) {
        val song = publishQueueSelection(index, positionMs = 0L, ready = false) ?: return
        val service = audioService
        pendingPlaybackStart = service == null
        if (service == null) {
            onRequestAudioServiceBind?.invoke()
        } else {
            service.loadAndPlay(song.contentUri, song = song)
        }
    }

    fun commitQueueTransition(index: Int, positionMs: Long) {
        pendingPlaybackStart = false
        publishQueueSelection(index, positionMs, ready = true)
    }

    private fun publishQueueSelection(index: Int, positionMs: Long, ready: Boolean): SongItem? {
        val song = _songList.value.getOrNull(index) ?: return null
        invalidatePlaybackRestore()

        recordSelection(song)
        _currentSongIndex.value = index
        lyricsController.clearForSongChange(song)
        _currentSong.value = song
        syncVideoModeForSong(song)
        _songUri.value = song.preparePlaybackUri()
        _currentPosition.value = positionMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val playingDuration = if (ready) audioService?.player?.duration?.takeIf { it > 0L } else null
        _duration.value = (playingDuration ?: song.duration).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        _isPlaybackReady.value = ready

        if (hasActiveEffects()) {
            _shouldPromptEffects.value = true
        }

        _isCurrentSongFavorite.value = favoritesManager?.isFavorite(song.id) ?: false
        baseLikesCountInt = 0
        _likesCount.value = "Like"
        if (audioService != null) updateRecentArtists(song.artist)
        savePlaybackState()
        return song
    }

    private fun SongItem.preparePlaybackUri(): Uri {
        if (!videoId.isNullOrEmpty()) contentUri = "innertube://$videoId".toUri()
        return contentUri
    }

    private fun updateRecentArtists(name: String?) {
        val artist = ArtistCredit.known(name) ?: return
        
        val settings = appContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        if (settings.getBoolean("pause_history", false)) return
        bgScope.launch(Dispatchers.IO) {
            val prefs = appContext.getSharedPreferences("explore_prefs", Context.MODE_PRIVATE)
            val history = prefs.getString("recent_artists_list", "") ?: ""
            val currentList = history.split("|").mapNotNull(ArtistCredit::known).toMutableList()
            
            currentList.remove(artist.trim())
            currentList.add(0, artist.trim())
            val trimmed = currentList.take(3)
            if (settings.getBoolean("pause_history", false)) return@launch
            prefs.edit {
                putString("recent_artists_list", trimmed.joinToString("|"))
                    .putString("last_played_artist", artist)
            }
        }
    }

    fun findSongById(songId: Long): SongItem? {
        val song = _songList.value.firstOrNull { it.id == songId }
            ?: _librarySourceSnapshot.value.songs.firstOrNull { it.id == songId }
        if (song != null) return song

        return audioService?.selectedSong?.takeIf { it.id == songId }
    }

    fun dismissPlayer() {
        invalidatePlaybackRestore()
        relatedQueueJob?.cancel()
        pendingPlaybackStart = false
        _currentSong.value = null
        syncVideoModeForSong(null)
        audioService?.dismissService()
    }

    fun playSong(song: SongItem?) {
        if (song == null) return
        val index = _songList.value.indexOfTrack(song, _currentSongIndex.value)
        if (index != -1) {
            val credited = if (ArtistCredit.known(song.artist) != null) song else
                _songList.value.firstOrNull { it.sameTrackAs(song) && ArtistCredit.known(it.artist) != null }
            if (credited != null) applyArtistCredit(credited, credited.artist)
            playSongAtIndex(index)
        } else {
            addToQueue(song)
            playSongAtIndex(_songList.value.lastIndex)
        }
    }

    fun findSongIndexById(songId: Long): Int = _songList.value.indexOfFirst { it.id == songId }

    fun playNextSong(force: Boolean = false) {
        val songs = _songList.value
        val pendingIndex = audioService?.pendingQueueIndex
        val fromIndex = pendingIndex ?: _currentSongIndex.value
        if (force && pendingIndex == null && _sleepTimerMode.value == SleepTimerMode.END_OF_QUEUE &&
            fromIndex == songs.lastIndex) {
            pauseAudio()
            setSleepTimerMode(SleepTimerMode.OFF)
            return
        }
        if (!force) {
            if (_sleepTimerMode.value == SleepTimerMode.END_OF_SONG) {
                pauseAudio()
                setSleepTimerMode(SleepTimerMode.OFF)
                return
            }
            if (_sleepTimerMode.value == SleepTimerMode.END_OF_QUEUE && fromIndex == songs.lastIndex) {
                pauseAudio()
                setSleepTimerMode(SleepTimerMode.OFF)
                return
            }
        }
        val nextIndex = nextIndex(force, pendingIndex, audioService?.preparedNextQueueIndex)
        if (nextIndex >= 0) {
            if (force && audioService?.tryAdvanceToQueueIndex(nextIndex, songs[nextIndex]) == true) return
            playSongAtIndex(nextIndex)
        } else {
            val videoId = songs.getOrNull(fromIndex)?.videoId
            if (!videoId.isNullOrBlank() && canExtendQueue()) requestRadio(fromIndex, videoId, playNow = true)
            else if (pendingIndex == null) audioService?.pause()
        }
    }

    private fun recordSelection(song: SongItem) {
        if (!_isShuffleEnabled.value) return
        // Predictions must never start another cycle. Commit the reset once the new track is audible.
        if (song.storageId in playedIds && _songList.value.all { it.storageId in playedIds }) playedIds.clear()
        playedIds.add(song.storageId)
    }

    private fun nextIndex(force: Boolean, pending: Int?, prepared: Int?): Int {
        val songs = _songList.value
        if (_isShuffleEnabled.value) songs.getOrNull(_currentSongIndex.value)?.let { playedIds.add(it.storageId) }
        return nextQueueIndex(songs.size, _currentSongIndex.value, _repeatMode.value, _isShuffleEnabled.value,
            shuffleRandom, pending, prepared, manual = force, songs = songs, playedIds = playedIds)
    }

    internal fun canExtendQueue() =
        !radioSuppressed && playbackOptions.autoplayEnabled && !playbackOptions.offlineOnlyMode

    internal fun cancelRadioRequest() {
        relatedQueueJob?.cancel()
        relatedQueueJob = null
    }

    internal fun refreshAutoplay() {
        cancelRadioRequest()
        radioSuppressed = false
        if (!playbackOptions.autoplayEnabled || playbackOptions.offlineOnlyMode) {
            val cursor = _currentSongIndex.value
            // Remove only the automatic occurrences. Keep history, the current track and user additions.
            _songList.value = _songList.value.withoutUpcomingAutoplay(cursor, radioTracks)
            radioTracks.clear()
            radioContinuation = null
            savePlaybackState()
        }
        audioService?.refreshNativeQueue()
    }

    internal fun prefetchRadioForQueueProgress() {
        val songs = _songList.value
        val cursor = audioService?.pendingQueueIndex ?: _currentSongIndex.value
        if (cursor !in songs.indices) return
        val enabled = canExtendQueue()
        if (!shouldFetchAutoplayRadio(
                songsRemaining = songs.size - cursor,
                hasContinuation = radioContinuation != null,
                autoplayEnabled = enabled
            )) return
        val videoId = songs[cursor].videoId?.takeIf { it.isNotBlank() } ?: return
        requestRadio(cursor, videoId, playNow = false)
    }

    private fun requestRadio(index: Int, videoId: String, playNow: Boolean) {
        if (!canExtendQueue()) return
        if (!playNow && relatedQueueJob?.isActive == true) return
        cancelRadioRequest()
        val revision = queueRevision
        fun stillCurrent(): Boolean {
            val cursor = audioService?.pendingQueueIndex ?: _currentSongIndex.value
            return revision == queueRevision && cursor == index && _songList.value.getOrNull(index)?.videoId == videoId &&
                canExtendQueue()
        }
        relatedQueueJob = bgScope.launch {
            try {
                if (!stillCurrent()) return@launch
                // A continuation can contain only items already in the queue. Bound retries on duplicate pages.
                for (pageNumber in 1..3) {
                    val token = radioContinuation
                    val page = YouTubeMusic.radioPage(videoId, token)
                    if (!stillCurrent()) return@launch
                    radioContinuation = page.continuation?.takeUnless { it == token }
                    val queue = _songList.value
                    val existing = queue.mapNotNullTo(mutableSetOf()) { it.videoId }
                    val additions = page.songs.filter { existing.add(it.videoId) }.map { it.toPlayableSong() }
                    if (additions.isEmpty()) {
                        if (radioContinuation == null) break
                        continue
                    }
                    relatedQueueJob = null
                    radioTracks.addAll(additions)
                    _songList.value = queue + additions
                    if (playNow) {
                        playSongAtIndex(queue.size)
                    } else {
                        savePlaybackState()
                        audioService?.refreshNativeQueue()
                    }
                    return@launch
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Could not extend the radio queue", error)
            }
            if (playNow && stillCurrent()) audioService?.pause()
        }
    }

    fun playPreviousSong() {
        val size = _songList.value.size
        if (size == 0) return
        relatedQueueJob?.cancel()
        val index = previousQueueIndex(
            size, _currentSongIndex.value, audioService?.pendingQueueIndex, _currentPosition.value,
            _repeatMode.value, _isShuffleEnabled.value, shuffleRandom
        )
        if (index == null) audioService?.seekTo(0) else playSongAtIndex(index)
    }

    fun getNextSongIndex(): Int = nextIndex(false, null, null)

    /** Prefetch one lightweight stream resolution when a song row is pressed. */
    fun specPrefetch(song: SongItem) {
        if (song.videoId.isNullOrBlank() || playbackOptions.offlineOnlyMode) return
        com.lumen.audio.data.innertube.YouTubeMusic.prefetchStream(song.videoId)
    }

    // ========== QUEUE MANAGEMENT ==========

    fun reorderQueue(fromIndex: Int, toIndex: Int) {
        val songs = _songList.value
        if (fromIndex !in songs.indices || toIndex !in songs.indices) return
        invalidatePlaybackRestore()
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_queue")

        val newList = ArrayList(songs)
        val moved = newList.removeAt(fromIndex)
        newList.add(toIndex, moved)

        when (val currentIdx = _currentSongIndex.value) {
            fromIndex -> {
                _currentSongIndex.value = toIndex
            }
            in (fromIndex + 1)..toIndex -> {
                _currentSongIndex.value = currentIdx - 1
            }
            in toIndex..<fromIndex -> {
                _currentSongIndex.value = currentIdx + 1
            }
        }
        _songList.value = newList
        audioService?.refreshNativeQueue()
    }

    fun addToQueue(song: SongItem) {
        val newList = ArrayList(_songList.value)
        if (newList.none(song::sameTrackAs)) {
            invalidatePlaybackRestore()
            newList.add(song)
            _songList.value = newList
            audioService?.refreshNativeQueue()
        } else {
            applyArtistCredit(song, song.artist)
        }
    }

    fun enqueueTracks(songs: List<SongItem>, playNext: Boolean) {
        if (songs.isEmpty()) return
        invalidatePlaybackRestore()
        val queue = ArrayList(_songList.value)
        val position = if (playNext) (_currentSongIndex.value + 1).coerceIn(0, queue.size) else queue.size
        queue.addAll(position, songs)
        updateQueue(queue)
        audioService?.refreshNativeQueue()
    }

    fun addToQueueNext(song: SongItem) {
        invalidatePlaybackRestore()
        val queue = _songList.value
        val entry = listOf(song).retainQueueCredits(queue, _currentSong.value).single()
        val currentIdx = _currentSongIndex.value
        val insertIndex = queue.take((currentIdx + 1).coerceIn(0, queue.size)).count { !it.sameTrackAs(song) }
        val newList = queue.filterNot(song::sameTrackAs).toMutableList()
        newList.add(insertIndex, entry)
        _songList.value = newList
        _currentSongIndex.value = _currentSong.value?.let { newList.indexOfTrack(it, insertIndex - 1) } ?: -1
        audioService?.refreshNativeQueue()
    }

    fun removeFromQueue(index: Int) {
        val songs = _songList.value
        if (index !in songs.indices) return
        invalidatePlaybackRestore()
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_queue")
        val currentIdx = _currentSongIndex.value
        val newList = ArrayList(songs)
        radioTracks.remove(newList.removeAt(index))
        _songList.value = newList
        when {
            newList.isEmpty() -> {
                _currentSongIndex.value = -1
                pauseAudio()
            }
            index < currentIdx -> {
                _currentSongIndex.value = (currentIdx - 1).coerceAtLeast(0)
            }
            index == currentIdx -> {
                val nextIdx = index.coerceAtMost(newList.lastIndex)
                _currentSongIndex.value = nextIdx
                playSongAtIndex(nextIdx)
            }
        }
        audioService?.refreshNativeQueue()
    }

    fun clearQueue(keepCurrent: Boolean = true) =
        clearQueue(if (keepCurrent) QueueClearMode.UPCOMING else QueueClearMode.ENTIRE_QUEUE)

    fun clearQueue(mode: QueueClearMode) {
        val songs = _songList.value
        if (songs.isEmpty()) return
        val retained = mode.retainedSongs(songs, _currentSongIndex.value) ?: return
        invalidatePlaybackRestore()
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_queue")
        queueRevision++
        cancelRadioRequest()
        radioTracks.clear()
        radioContinuation = null
        radioSuppressed = true
        _songList.value = retained
        _currentSongIndex.value = retained.lastIndex
        if (retained.isEmpty()) pauseAudio() else savePlaybackState()
        audioService?.refreshNativeQueue()
    }

    // ========== UTILS ==========

    fun hasActiveEffects(): Boolean {
        return _is8DEnabled.value || _isBassEnabled.value || _isEqualizerEnabled.value || 
               _isLoudnessEnabled.value || _isReverbEnabled.value
    }

    fun setIsProcessing(processing: Boolean) { _isProcessing.value = processing }
    fun setProcessingProgress(progress: Int) { _processingProgress.value = progress }
    fun setHapticsEnabled(enabled: Boolean) {
        _isHapticsEnabled.value = enabled
        appContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).edit {
            putBoolean("haptics_enabled", enabled)
        }
        hapticManager?.setHapticsEnabled(enabled)
    }
    fun setShuffleEnabled(enabled: Boolean) {
        if (_isShuffleEnabled.value != enabled) {
            playedIds.clear()
            if (enabled) _currentSong.value?.let { playedIds.add(it.storageId) }
            _isShuffleEnabled.value = enabled
            audioService?.setShuffleModeEnabled(enabled)
        }
    }
    fun toggleShuffle() {
        setShuffleEnabled(!_isShuffleEnabled.value)
    }


    override fun onCleared() {
        onRequestAudioServiceBind = null
        if (!serviceOwned) audioService?.onPlayerUiCleared(this)
        cleanupBgScope()
        hapticManager?.release()
        hapticManager = null
        super.onCleared()
        audioService = null
        _audioServiceState.value = null
    }
}
