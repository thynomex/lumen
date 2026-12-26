@file:Suppress("DEPRECATION")

package com.lumen.audio.service

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.BassBoost
import android.media.audiofx.EnvironmentalReverb
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.media3.cast.RemoteCastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.lumen.audio.R
import com.lumen.audio.data.innertube.ResolvedStream
import com.lumen.audio.data.innertube.VideoStreamResolver
import com.lumen.audio.data.innertube.YouTubeMusic
import com.lumen.audio.data.sourcepool.HiFiStreams
import com.lumen.audio.crossmix.CrossmixAnalysisRepository
import com.lumen.audio.crossmix.CrossmixLength
import com.lumen.audio.crossmix.CrossmixMode
import com.lumen.audio.crossmix.CrossmixSettings
import com.lumen.audio.crossmix.CrossmixStyle
import com.lumen.audio.crossmix.CrossmixTempoMatch
import com.lumen.audio.crossmix.TransportEffect
import com.lumen.audio.crossmix.audio.CrossmixClockSink
import com.lumen.audio.crossmix.audio.CrossmixTransitionAudioProcessor
import com.lumen.audio.crossmix.playback.CrossmixDirector
import com.lumen.audio.crossmix.playback.TransportTransitions
import com.lumen.audio.model.SongItem
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.audio.dolby.SpatialAudioRouting
import com.lumen.audio.audio.dolby.AtmosPlaybackMode
import com.lumen.audio.audio.dolby.DolbyAtmosExtensions.isDolbyAtmos
import com.lumen.audio.data.lyrics.LyricsRepository
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.service.automix.*
import com.lumen.audio.service.cast.CastManager
import com.lumen.audio.service.cast.SpatialCastMediaItemConverter
import com.lumen.audio.service.dac.*
import com.lumen.audio.service.dsp.DspConfig
import com.lumen.audio.service.dsp.DspPreferences
import com.lumen.audio.service.dsp.FloatDspChainProcessor
import com.lumen.audio.service.dsp.ReplayGainMode
import com.lumen.audio.service.dsp.ReplayGainTagReader
import com.lumen.audio.service.dsp.ReplayGainTags
import com.lumen.audio.service.quality.QualityUpgradeManager
import com.lumen.audio.service.quality.QualityUpgradeUiState
import com.lumen.audio.service.sponsorblock.SponsorBlockAction
import com.lumen.audio.service.sponsorblock.SponsorBlockClient
import com.lumen.audio.service.sponsorblock.SponsorBlockEngine
import com.lumen.audio.service.sponsorblock.SponsorBlockUiState
import com.lumen.audio.service.sponsorblock.sponsorBlockVideoId
import com.lumen.audio.ui.SnackbarController
import com.lumen.audio.ui.SnackbarEvent
import com.lumen.audio.ui.widget.LumenWidgetProvider
import com.lumen.audio.util.PlaybackStateManager
import com.lumen.audio.util.LocalArtwork
import com.lumen.audio.util.WidgetProgressGate
import com.lumen.audio.util.currentLyricIndex
import com.lumen.audio.util.SongDownloader
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import com.lumen.audio.viewmodel.indexOfQueueEntry
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import android.media.AudioAttributes as LegacyAudioAttributes

@OptIn(UnstableApi::class)
@AndroidEntryPoint
class AudioPlaybackService : MediaSessionService() {

    companion object {
        private const val TAG = "AudioPlaybackService"
        
        const val ACTION_PLAY = "com.lumen.audio.ACTION_PLAY"
        const val ACTION_PAUSE = "com.lumen.audio.ACTION_PAUSE"
        const val ACTION_PREVIOUS = "com.lumen.audio.ACTION_PREVIOUS"
        const val ACTION_NEXT = "com.lumen.audio.ACTION_NEXT"
        const val ACTION_TOGGLE_LOOP = "com.lumen.audio.ACTION_TOGGLE_LOOP"
        const val ACTION_CYCLE_PLAYBACK_MODE = "com.lumen.audio.ACTION_CYCLE_PLAYBACK_MODE"
        const val ACTION_TOGGLE_FAV = "com.lumen.audio.ACTION_TOGGLE_FAV"
        const val ACTION_TEST_CROSSMIX = "com.lumen.audio.ACTION_TEST_CROSSMIX"

        fun testCrossmix(context: Context) {
            runCatching {
                context.startService(Intent(context, AudioPlaybackService::class.java).setAction(ACTION_TEST_CROSSMIX))
            }
        }

        private const val PREFS_NAME = "AppSettings"
        private const val KEY_CROSSFADE_DURATION = "crossfade_duration"
        private const val KEY_AUDIO_FOCUS = "audio_focus"
        private const val EXTRA_YOUTUBE_VIDEO_ID = "resolved_youtube_video_id"
        private const val STREAM_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
        private const val PREVIOUS_TRACK_WARMUP_BYTES = 512L * 1024L

        val CMD_TOGGLE_LOOP = SessionCommand(ACTION_TOGGLE_LOOP, Bundle.EMPTY)
        val CMD_CYCLE_PLAYBACK_MODE = SessionCommand(ACTION_CYCLE_PLAYBACK_MODE, Bundle.EMPTY)
        val CMD_TOGGLE_FAV = SessionCommand(ACTION_TOGGLE_FAV, Bundle.EMPTY)

        private var cache: SimpleCache? = null
        private val cacheInitLock = Any()
        @Volatile private var cacheReady: SimpleCache? = null

        @Synchronized
        fun getCache(context: Context): SimpleCache {
            if (cache == null) {
                val cacheDir = File(context.cacheDir, "media_cache")
                val maxMb = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).getInt("song_cache_max_size", 256)
                val evictor = LeastRecentlyUsedCacheEvictor(if (maxMb > 0) maxMb.toLong() * 1024 * 1024 else Long.MAX_VALUE)
                val databaseProvider = StandaloneDatabaseProvider(context)
                cache = SimpleCache(cacheDir, evictor, databaseProvider)
            }
            return cache!!
        }

        suspend fun initializeCache(context: Context): SimpleCache = withContext(Dispatchers.IO) {
            cacheReady ?: synchronized(cacheInitLock) {
                cacheReady ?: getCache(context.applicationContext).also { cacheReady = it }
            }
        }
    }

    private val binder: IBinder = LocalBinder()
    private val serviceScope = MainScope()
    private val backgroundModels = androidx.lifecycle.ViewModelStore()
    private var backgroundPlayer: PlayerSharedViewModel? = null
    private val listeningSession by lazy {
        ListeningSession(applicationContext, com.lumen.audio.data.db.MusicDatabase.getDatabase(applicationContext).playlistDao(), serviceScope)
    }
    internal lateinit var player: ExoPlayer
    private val _activePlayerFlow = MutableStateFlow<Player?>(null)
    val activePlayerFlow = _activePlayerFlow.asStateFlow()
    private var castPlayer: RemoteCastPlayer? = null
    var isCastSessionActive: Boolean = false
        private set
    private val activeCastPlayer get() = castPlayer?.takeIf { isCastSessionActive }
    internal val activeMediaPlayer: Player get() = activeCastPlayer ?: player
    private var castLoadJob: Job? = null
    private var castTrackLoaded = false
    private var castPositionMs = 0L
    private var crossmixOutgoing: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var viewModel: PlayerSharedViewModel? = null
    private lateinit var handler: Handler
    private lateinit var progressUpdateRunnable: Runnable
    private val effectsExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val effectsLock = Any()
    @Volatile private var serviceDestroyed = false

    private var currentSourceUri: Uri? = null
    private var currentSourceCacheKey: String? = null
    private var currentSourceBitrateBps: Int? = null
    private var currentSourceContentLengthBytes: Long? = null
    private var lastLocalSizedUri: Uri? = null
    private var lastLocalFileBytes: Long? = null
    private var lastLocalProbeAttemptUri: Uri? = null
    private var localSizeProbeJob: Job? = null
    private var localSizeProbeUri: Uri? = null
    private val nextPreparationAllowed = kotlinx.coroutines.flow.MutableStateFlow(false)
    private var originalSourceUri: Uri? = null
    private val selection = PlaybackSelection()
    internal val selectedSong: SongItem? get() = selection.song
    private var currentAlbumArt: Bitmap? = null
    private var is8DEnabled = false
    private var pendingSeekPos: Long = -1
    private var positionRevision = 0L
    private val playbackRequest = PlaybackRequestState()
    private val playbackFailurePolicy = PlaybackFailurePolicy()
    private val sponsorBlockClient by lazy { SponsorBlockClient(serviceScope) }
    private val sponsorBlockEngine = SponsorBlockEngine()
    private var sponsorBlockJob: Job? = null
    private var sponsorBlockPrefetchJob: Job? = null
    private var sponsorMarkerDuration = C.TIME_UNSET
    private var showSponsorBlockToast = true
    private var unresolvedManualSeekMs = -1L
    private var resolveJob: Job? = null
    private var recoveryJob: Job? = null
    private var previousWarmupJob: Job? = null
    private var previousWarmupVideoId: String? = null
    private var bufferWatchdog: Job? = null
    private var positionSyncJob: Job? = null
    private var nextPreparationJob: Job? = null
    private var nextPreparationRetryJob: Job? = null
    private var nextPreparationFailures = 0
    private var normalizationJob: Job? = null
    private var artworkJob: Job? = null
    private var currentArtworkData: ByteArray? = null
    private data class EncodedArtwork(val bitmap: Bitmap, val bytes: ByteArray)
    private val encodedArtwork = object : android.util.LruCache<String, EncodedArtwork>(8) {}
    private val widgetProgressGate = WidgetProgressGate()
    private var lastPositionSaveMs = 0L
    private var lastPersistedSongId: String? = null
    private var lastPersistedPosition = Long.MIN_VALUE
    private var telemetryGeneration = -1L
    private val viewModelJobs = mutableListOf<Job>()
    private var preparationGeneration = 0L
    private var nextTarget: QueueTransitionTarget? = null
    private var manualTransition = false
    val pendingQueueIndex: Int?
        get() = if (manualTransition) nextTarget?.let(::queueIndex)?.takeIf { it >= 0 } else null
    val preparedNextQueueIndex: Int?
        get() = if (manualTransition) null else nextTarget?.let(::queueIndex)?.takeIf { it >= 0 }
    private var preparedForSongId: Long? = null
    private var recoveryNeeded = false
    private var stablePlaybackSinceMs = 0L
    private var qualityUpgradeJob: Job? = null
    private var qualityUpgradeVideoId: String? = null
    private data class QualityUpgradeRollback(
        val videoId: String,
        val queueIndex: Int,
        val originalItem: MediaItem,
        val originalSourceUri: Uri?,
        val originalCacheKey: String?,
        val originalBitrateBps: Int?,
        val originalContentLengthBytes: Long?,
        val positionMs: Long,
        val wasPlaying: Boolean,
        val upgradeUri: Uri,
        val formatTag: String,
        val providerName: String,
        var completionPublished: Boolean = false
    )
    private var qualityUpgradeRollback: QualityUpgradeRollback? = null

    private lateinit var livePresence: com.lumen.audio.service.live.LumenLiveManager
    private lateinit var telemetryManager: com.lumen.audio.data.innertube.YouTubeTelemetryManager

    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var isPausedByFocusLoss = false
    private var audioFocusEnabled = true

    private var bassBoostEffect: BassBoost? = null
    private var equalizerEffect: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var reverbEffect: EnvironmentalReverb? = null
    private var lastEffectsSessionId = -1
    @Volatile private var effectsRevision = 0L
    private var mainProcessor = createBalanceProcessor()
    private var nextProcessor: StereoBalanceProcessor? = null
    private var dspMeterEnabled = false
    private var replayTrackGain = 0f
    @Volatile private var mainDspProcessor = FloatDspChainProcessor { UsbDacManager.bypass }
    private var nextDspProcessor: FloatDspChainProcessor? = null
    private var dspConfig = DspConfig()

    private var autoMix: AutoMixAnalyzer? = null
    private var mixPlan: AutoMixPlan? = null
    private var mainFilter = AutoMixFilterProcessor()
    private var nextFilter: AutoMixFilterProcessor? = null
    private val crossmixProcessors = java.util.IdentityHashMap<Player, CrossmixTransitionAudioProcessor>()
    private val spatialProcessors = java.util.IdentityHashMap<ExoPlayer, SpatialAudioProcessor>()
    private data class CrossmixDeck(
        val target: QueueTransitionTarget,
        val balance: StereoBalanceProcessor,
        val dsp: FloatDspChainProcessor,
        val filter: AutoMixFilterProcessor,
    )
    private val crossmixDecks = java.util.IdentityHashMap<ExoPlayer, CrossmixDeck>()
    private var crossmixMode = CrossmixMode.OFF
    private var crossmixLength = CrossmixLength.MEDIUM
    private var crossmixTempoMatch = CrossmixTempoMatch.OFF
    private var crossmixStyle: CrossmixStyle? = null
    private var crossmixAlwaysMix = false
    private var crossmixStunts = false
    private var crossfadeGapless = true
    private var softwareSpatialEnabled = false
    private var activeAtmosTrack = false
    private val crossmixAnalyses by lazy {
        CrossmixAnalysisRepository(applicationContext) {
            val http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
                com.lumen.audio.data.innertube.SharedHttpClients.streaming
            ).setUserAgent(STREAM_USER_AGENT)
            val deezer = com.lumen.audio.data.deezer.DeezerDecryptingDataSource.factory(
                androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
                    com.lumen.audio.data.innertube.SharedHttpClients.streaming
                ).setUserAgent(STREAM_USER_AGENT)
            )
            createCacheDataSourceFactory(http, deezer)
        }
    }
    private val crossmixDirector by lazy { CrossmixDirector(serviceScope, CrossmixHost(), crossmixAnalyses) }
    private val transportTransitions by lazy { TransportTransitions({ serviceScope }, TransportHost()) }
    private val audioPrefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }
    private val spatialRouting by lazy { SpatialAudioRouting(this, serviceScope) }
    private val fixedVolume by lazy {
        val audio = getSystemService(AudioManager::class.java)!!
        FixedLineOutVolumeManager(audioPrefs, audio::setStreamVolume, audio::getStreamVolume, audio::getStreamMaxVolume)
    }
    private var lastRoute: Pair<Int?, Boolean>? = null
    private var crossfadeDurationMs = 0
    private var crossfadeJob: Job? = null
    private val isCrossfading get() = crossfadeJob != null
    private var nextPlayer: ExoPlayer? = null
    
    private var currentBaseVolume = 1.0f
    private var focusVolume = 1f
    private var fadeProgress = 0f
    private var normalizationGeneration = 0L

    private var headsetResumeReceiver: HeadsetResumeReceiver? = null
    private val playbackQol by lazy { PlaybackQolPreferences(this) }

    private fun registerHeadsetResume() {
        val receiver = HeadsetResumeReceiver(
            enabled = { playbackQol.resumeOnConnect },
            loadedAndPaused = { player.currentMediaItem != null && !player.playWhenReady },
            resume = { play() },
            disconnected = {
                val action = audioPrefs.getString("disconnect_action", "pause")
                if (playbackRequest.playWhenReady && action != "none") {
                    pause()
                    if (action == "mute") {
                        runCatching {
                            (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
                                ?.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                        }
                    }
                }
            }
        )
        val filter = android.content.IntentFilter(Intent.ACTION_HEADSET_PLUG).apply {
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            addAction(android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
        }
        try {
            androidx.core.content.ContextCompat.registerReceiver(this, receiver, filter,
                androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            headsetResumeReceiver = receiver
        } catch (_: SecurityException) { }
    }

    private fun updateSkipSilence() {
        handler.post {
            if (!serviceDestroyed) {
                player.skipSilenceEnabled = playbackQol.skipSilenceEnabled
                nextPlayer?.skipSilenceEnabled = playbackQol.skipSilenceEnabled
            }
        }
    }

    private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private var nextPlayerListener: Player.Listener? = null

    private val mainPlayerListener = object : Player.Listener {
        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
            updateAudioDetails()
        }
        override fun onAudioSessionIdChanged(audioSessionId: Int) = updateAudioDetails()
        override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) = updateAudioDetails()
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            viewModel?.postIsPlaying(playbackRequest.playWhenReady)
            listeningSession.setPlaybackActive(isPlaying)
            if (isPlaying) livePresence.onPlaybackStarted() else livePresence.onPlaybackStopped()
            telemetryManager.onPlaybackStateChanged(isPlaying)
            if (isPlaying) {
                stablePlaybackSinceMs = SystemClock.elapsedRealtime()
                updateProgressTracking()
            } else {
                stablePlaybackSinceMs = 0L
                updateProgressTracking()
                persistPosition()
            }
            updateWidgetState(playbackRequest.playWhenReady)
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            viewModel?.let { vm ->
                if (vm.isShuffleEnabled.value != shuffleModeEnabled) {
                    vm.setShuffleEnabled(shuffleModeEnabled)
                }
            }
        }

        @RequiresApi(Build.VERSION_CODES.O)
        override fun onPlaybackStateChanged(state: Int) {
            updateBufferWatchdog()
            nextPreparationAllowed.value = canPrepareNext()
            viewModel?.postIsPlaying(playbackRequest.playWhenReady)
            viewModel?.setPlaybackReady(state == Player.STATE_READY)
            listeningSession.setPlaybackActive(player.isPlaying)
            updateProgressTracking()

            if (state == Player.STATE_READY) {
                playbackFailurePolicy.onPlaybackReady(stable = false)
                viewModel?.setPlaybackReady(true)
                if (pendingSeekPos >= 0) {
                    player.seekTo(pendingSeekPos)
                    pendingSeekPos = -1
                }
                initializeAudioEffectsSafe()
                updateAudioDetails()
                notifyTelemetryWhenReady()
                bindSponsorBlock(player.currentMediaItem)
                publishQualityUpgradeIfReady()
                scheduleQualityUpgrade()
                if (crossmixMode == CrossmixMode.CROSSMIX) crossmixDirector.schedule()
            }
            
            if (state == Player.STATE_ENDED) {
                handlePlaybackCompleted()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            updateBufferWatchdog()
            nextPreparationAllowed.value = canPrepareNext()
        }

        override fun onIsLoadingChanged(isLoading: Boolean) {
            nextPreparationAllowed.value = canPrepareNext()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "ExoPlayer error: ${error.message}", error)
            if (restoreOriginalAfterUpgradeFailure()) return
            if (manualTransition || isCrossfading) {
                if (!isCrossfading) startPendingTransition()
                return
            }
            if (recoveryNeeded) return
            if (pendingSeekPos < 0L) pendingSeekPos = player.currentPosition.coerceAtLeast(0L)
            val providerFailure = currentSourceUri?.toString()?.let(HiFiStreams::rejectIfResolved) == true
            if (currentSourceUri.isRemotePlaybackUri()) {
                handleStreamPlaybackFailure(providerFailure)
            } else {
                recoverSource(providerFailure || isRecoverablePlaybackError(error))
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && !isCrossfading) {
                mixPlan = null
                AutoMixUiState.transitionWindow.value = null
                if (crossmixMode == CrossmixMode.CROSSMIX) crossmixDirector.onUserSeek()
            }
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                Log.d(TAG, "Auto-transition detected natively")
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (crossmixMode == CrossmixMode.CROSSMIX) {
                crossmixDirector.onItemChanged()
            }
            if (mediaItem?.mediaId != qualityUpgradeRollback?.originalItem?.mediaId) {
                qualityUpgradeRollback = null
                qualityUpgradeVideoId = null
                qualityUpgradeJob?.cancel()
                qualityUpgradeJob = null
                QualityUpgradeManager.forgetLastSession()
            }
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) clearSponsorBlock()
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK && player.currentMediaItemIndex > 0)) {
                Log.d(TAG, "⚡ NATIVE GAPLESS TRANSITION COMPLETED! Resynchronizing UI.")
                
                // Sleep Timer Interception flags (only on automatic track-end transitions, never manual skips)
                val interceptForSleepTimer = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                    viewModel?.sleepAtTrackEnd() == true

                // Maintain a 2-item sliding window queue: 
                // Safely excise the deprecated previous item to purge expired URL reference and free heap memory.
                if (player.mediaItemCount > 1) {
                    player.removeMediaItem(0)
                }

                viewModel?.let { vm ->
                    val songs = vm.songList.value
                    val matchedIdx = vm.queueIndexOf(mediaItem)
                    val nextIdx = if (matchedIdx >= 0) matchedIdx else vm.getNextSongIndex()
                    if (nextIdx >= 0) {
                        adoptCurrentMediaItem()
                        vm.updateSongIndexOnly(nextIdx)
                        
                        songs.getOrNull(nextIdx)?.let { song ->
                            originalSourceUri = song.videoId?.let { "innertube://$it".toUri() } ?: song.contentUri
                            setSongMetadataForSong(song)
                            notifyTelemetryWhenReady()
                        }
                        
                        if (interceptForSleepTimer) {
                            pause()
                            vm.setSleepTimerMode(PlayerSharedViewModel.SleepTimerMode.OFF)
                        }

                        updateBaseVolume()
                        preloadNextSongIntoQueue()
                    }
                }
            }
            bindSponsorBlock(player.currentMediaItem)
        }
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (isCastSessionActive) return@OnAudioFocusChangeListener
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                focusVolume = 1f
                applyCurrentBaseVolume()
                if (isPausedByFocusLoss) {
                    play()
                    isPausedByFocusLoss = false
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                pauseImmediately()
                isPausedByFocusLoss = false
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (playbackRequest.playWhenReady) {
                    pauseImmediately()
                    isPausedByFocusLoss = true
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                focusVolume = 0.3f
                applyCurrentBaseVolume()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // No-op for behavior in older Media3 or if unresolved
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        handler = Handler(Looper.getMainLooper())

        livePresence = com.lumen.audio.service.live.LumenLiveManager(applicationContext)
        telemetryManager = com.lumen.audio.data.innertube.YouTubeTelemetryManager(
            applicationContext,
            httpClient = com.lumen.audio.data.innertube.InnerTubeClient.httpClient,
            clientProvider = { com.lumen.audio.data.innertube.InnerTubeClient }
        )
        
        dspConfig = DspPreferences.load(getSharedPreferences(PREFS_NAME, MODE_PRIVATE))
        UsbDacManager.settings = DacSettings.read(audioPrefs)
        loadAudioPreferences()
        serviceScope.launch(Dispatchers.IO) { initializeCache(applicationContext) }
        mainDspProcessor.setConfig(dspConfig)
        initializePlayer()
        spatialRouting.start()
        serviceScope.launch { SpatialAudioRouting.diagnostics.collect { applyCurrentBaseVolume() } }
        UsbDacManager.start(this, ::applyOutputRoute)
        applyOutputRoute()
        registerHeadsetResume()
        setupMediaSession()
        setupPreferenceListener()
        setupProgressTracking()
        initializeCast()

    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            when (action) {
                "com.lumen.audio.ACTION_DUMP_BIT_PERFECT_DIAGNOSTICS" ->
                    Log.i(TAG, UsbDacManager.state.value.toString())
                ACTION_TEST_CROSSMIX -> crossmixDirector.testMix()
                ACTION_PLAY -> play()
                ACTION_PAUSE -> pause()
                ACTION_PREVIOUS -> playPrevious()
                ACTION_NEXT -> playNext()
                ACTION_TOGGLE_LOOP -> {
                    viewModel?.toggleLoopMode()
                    updateWidgetState(player.isPlaying)
                }
                ACTION_CYCLE_PLAYBACK_MODE -> {
                    cycleNotificationPlaybackMode()
                }
                ACTION_TOGGLE_FAV -> {
                    viewModel?.toggleFavorite()
                }
            }
        }
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        return if (intent?.action == SERVICE_INTERFACE) super.onBind(intent) else binder
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (mediaSession?.player?.playWhenReady == false) stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    fun dismissService() {
        stop()
        player.clearMediaItems()
        abandonAudioFocus()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        headsetResumeReceiver?.let { receiver ->
            try { unregisterReceiver(receiver) } catch (_: IllegalArgumentException) { } catch (_: SecurityException) { }
        }
        headsetResumeReceiver = null
        persistPosition()
        listeningSession.setPlaybackActive(false)
        listeningSession.close()
        livePresence.release()
        telemetryManager.destroy()
        spatialRouting.close()
        autoMix?.close()
        AutoMixUiState.enabled.value = false
        AutoMixUiState.resetTransition()
        fixedVolume.restoreSavedVolume()
        serviceDestroyed = true
        handler.removeCallbacksAndMessages(null)
        effectsExecutor.shutdownNow()
        super.onDestroy()
        prefListener?.let {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(it)
        }
        handler.removeCallbacks(progressUpdateRunnable)
        cancelSelectionWork()
        cancelCrossfade()
        synchronized(effectsLock) { releaseAudioEffects() }
        releaseHapticManager()
        abandonAudioFocus()
        crossmixDirector.release()
        transportTransitions.cancel()
        castLoadJob?.cancel()
        castPlayer?.removeListener(castListener)
        castPlayer?.setSessionAvailabilityListener(null)
        castPlayer?.release()
        castPlayer = null
        isCastSessionActive = false
        _activePlayerFlow.value = null
        CastManager.attachRemotePlayer(null)
        
        viewModelJobs.forEach { it.cancel() }
        viewModelJobs.clear()
        if (viewModel?.audioService === this) viewModel?.setAudioServiceFromService(null)
        viewModel = null
        backgroundPlayer = null
        backgroundModels.clear()
        player.removeListener(mainPlayerListener)
        serviceScope.cancel()
        crossmixProcessors.keys.filterIsInstance<ExoPlayer>().toList().forEach(::releaseDeck)
        crossmixProcessors.clear()
        spatialProcessors.clear()
        crossmixAnalyses.close()
        mediaSession?.release()
        UsbDacManager.stop()
    }

    private fun initializePlayer() {
        player = buildExoPlayer(mainProcessor, mainDspProcessor, mainFilter, CrossmixTransitionAudioProcessor())
        player.addListener(mainPlayerListener)
        _activePlayerFlow.value = player
    }

    private fun buildExoPlayer(
        processor: StereoBalanceProcessor,
        dspProcessor: FloatDspChainProcessor,
        filter: AutoMixFilterProcessor,
        crossmixProcessor: CrossmixTransitionAudioProcessor
    ): ExoPlayer {
        val spatial = SpatialAudioProcessor().apply { enabled = softwareSpatialEnabled && !UsbDacManager.bypass }
        val renderersFactory = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            init { setEnableDecoderFallback(true) }
            override fun buildVideoRenderers(
                context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                enableDecoderFallback: Boolean, eventHandler: Handler, eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>
            ) = Unit

            override fun buildAudioRenderers(
                context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                enableDecoderFallback: Boolean, audioSink: androidx.media3.exoplayer.audio.AudioSink, eventHandler: Handler,
                eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>
            ) {
                val customAudioSink = androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(false)
                    .setAudioProcessors(arrayOf(dspProcessor, processor, spatial, filter, crossmixProcessor)).build()
                val routedSink = OboeAudioSink(customAudioSink) { dspProcessor === mainDspProcessor }
                dspProcessor.reconfiguration.bind(customAudioSink)
                val timestampedSink = CrossmixClockSink(routedSink, crossmixProcessor)
                super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, timestampedSink, eventHandler, eventListener, out)
            }
        }
        
        val httpDataSourceFactory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
            com.lumen.audio.data.innertube.SharedHttpClients.streaming
        )
            .setUserAgent(STREAM_USER_AGENT) // CRITICAL: Prevent ExoPlayer 403 blocks
            .setTransferListener(StreamingDiagnostics.transferListener)
            

        // Stream URLs are resolved before media enters the player. A scheme-routed factory keeps
        // encrypted deezer:// URIs streaming through in-memory Blowfish decryption.
        val deezerFactory = com.lumen.audio.data.deezer.DeezerDecryptingDataSource.factory(
            androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
                com.lumen.audio.data.innertube.SharedHttpClients.streaming
            ).setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
        )
        val routingFactory = createCacheDataSourceFactory(httpDataSourceFactory, deezerFactory)

        val mediaSourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(this)
            .setDataSourceFactory(routingFactory)
            .setLoadErrorHandlingPolicy(object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
                override fun getRetryDelayMsFor(
                    loadErrorInfo: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
                ): Long {
                    val response = loadErrorInfo.exception as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
                    // A rejected signed URL needs resolution again, not repeated reads of the same URL.
                    when (response?.responseCode) {
                        401, 403, 410 -> return C.TIME_UNSET
                    }
                    return super.getRetryDelayMsFor(loadErrorInfo)
                }
            })

        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                45_000,
                120_000,
                750,
                5_000
            )
            .setTargetBufferBytes(64 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        filter.isDspBypassed = autoMix == null || UsbDacManager.bypass
        return ExoPlayer.Builder(this)
            .setRenderersFactory(renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build().apply {
                setAudioAttributes(playbackAttributes(), false)
                setWakeMode(C.WAKE_MODE_NETWORK)
                setPreferredAudioDevice(UsbDacManager.preferredDevice ?: UsbDacManager.device.takeIf { UsbDacManager.settings?.direct == true })
                skipSilenceEnabled = playbackQol.skipSilenceEnabled
                val owner = this
                addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                    override fun onAudioInputFormatChanged(
                        eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                        format: androidx.media3.common.Format,
                        decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?
                    ) {
                        spatial.enabled = softwareSpatialEnabled && !UsbDacManager.bypass && !isAtmosFormat(format)
                        if (this@AudioPlaybackService::player.isInitialized && player === owner) updateAudioDetails(format)
                    }
                    override fun onLoadCompleted(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                        loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo, mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData) {
                        if (!this@AudioPlaybackService::player.isInitialized || player !== owner || mediaLoadData.dataType != C.DATA_TYPE_MEDIA) return
                        val uri = player.currentMediaItem?.localConfiguration?.uri ?: return
                        if (loadEventInfo.dataSpec.uri == uri) {
                            UsbDacManager.containerSize(uri, loadEventInfo.responseHeaders)
                            updateAudioDetails()
                        }
                    }
                })
                 StreamingDiagnostics.attachToPlayer(this) {
                     this@AudioPlaybackService::player.isInitialized && player === this@apply
                 }
            }.also {
                crossmixProcessors[it] = crossmixProcessor
                spatialProcessors[it] = spatial
            }
    }

    internal fun onPlayerUiCleared(owner: PlayerSharedViewModel) {
        if (serviceDestroyed || viewModel !== owner || backgroundPlayer != null ||
            (player.currentMediaItem == null && !playbackRequest.playWhenReady)) return
        val model = owner.newBackgroundPlayer()
        backgroundPlayer = model
        backgroundModels.put("playback", model)
        model.audioService = this
    }

    fun setViewModel(vm: PlayerSharedViewModel) {
        if (serviceDestroyed || viewModel === vm) return
        viewModelJobs.forEach { it.cancel() }
        viewModelJobs.clear()
        val oldVm = this.viewModel
        if (oldVm != null && oldVm !== vm) {
            // Transfer a live queue before disposing the previous owner's jobs.
            vm.restoreStateFrom(oldVm)
            oldVm.cleanupBgScope()
            oldVm.hapticManager?.release()
            oldVm.hapticManager = null
            if (oldVm.audioService === this) oldVm.setAudioServiceFromService(null)
            if (oldVm === backgroundPlayer) {
                backgroundPlayer = null
                backgroundModels.clear()
            }
        }
        this.viewModel = vm
        listeningSession.setPlaybackActive(player.isPlaying)
        viewModelJobs += serviceScope.launch {
            vm.currentSong.collect { listeningSession.select(it) }
        }
        if (player.playbackState == Player.STATE_READY) initializeHapticManager()
        setBalance(vm.balance.value)
        refreshHapticsProcessing()
        if (player.playbackState == Player.STATE_READY) notifyTelemetryWhenReady()

        player.shuffleModeEnabled = vm.isShuffleEnabled.value
        
        // Dynamic observations to trigger custom layout updates whenever loop/fav changes
        viewModelJobs += serviceScope.launch {
            vm.repeatMode.collect {
                updateMediaSessionCustomLayout()
                refreshNativeQueue()
            }
        }
        viewModelJobs += serviceScope.launch {
            vm.isCurrentSongFavorite.collect {
                updateMediaSessionCustomLayout()
            }
        }
        viewModelJobs += serviceScope.launch {
            vm.isShuffleEnabled.collect { enabled ->
                if (player.shuffleModeEnabled != enabled) {
                    setShuffleModeEnabled(enabled)
                }
                updateMediaSessionCustomLayout()
            }
        }
        viewModelJobs += serviceScope.launch {
            vm.sleepTimerMode.collect { refreshNativeQueue() }
        }
        updateWidgetState(player.isPlaying)
    }

    @JvmOverloads
    fun loadAudio(uri: Uri, startPosition: Long = -1, song: SongItem? = songForUri(uri)) {
        beginSelection(uri, startPosition, autoPlay = false, song)
    }

    @JvmOverloads
    fun loadAndPlay(uri: Uri, startPosition: Long = -1, song: SongItem? = songForUri(uri)) {
        beginSelection(uri, startPosition, autoPlay = true, song)
    }

    private fun songForUri(uri: Uri): SongItem? {
        fun matches(song: SongItem) = song.contentUri == uri || uri.scheme == "innertube" && song.videoId == uri.host
        return viewModel?.currentSong?.value?.takeIf(::matches) ?: selectedSong?.takeIf(::matches)
    }

    private fun beginSelection(uri: Uri, startPosition: Long, autoPlay: Boolean, song: SongItem?) {
        transportTransitions.cancel()
        crossmixDirector.onItemChanged()
        playbackRequest.begin(autoPlay)
        playbackFailurePolicy.onTrackSelected()
        positionRevision += 1
        cancelSelectionWork()
        invalidateNextPreparation()
        pendingSeekPos = startPosition
        recoveryNeeded = false
        originalSourceUri = uri
        currentSourceUri = null
        currentSourceCacheKey = null
        currentSourceBitrateBps = null
        currentSourceContentLengthBytes = null
        selection.select(song)
        currentAlbumArt = null
        currentArtworkData = null
        widgetProgressGate.reset()
        lastPositionSaveMs = SystemClock.elapsedRealtime()
        // Stop the old audio immediately, so a slow selection cannot play under the new title.
        player.pause()
        player.stop()
        player.clearMediaItems()
        viewModel?.setPlaybackReady(false)
        viewModel?.setIsPlaying(autoPlay)
        if (isCastSessionActive) {
            activeCastPlayer?.stop()
            castTrackLoaded = false
            loadCastTrack(uri, startPosition.coerceAtLeast(0L))
        } else {
            resolveAndLoad(uri)
        }
        selectedSong?.let(::refreshArtwork)
    }

    private fun cancelSelectionWork() {
        castLoadJob?.cancel()
        castLoadJob = null
        clearQualityUpgrade()
        bufferWatchdog?.cancel()
        viewModel?.cancelRadioRequest()
        clearSponsorBlock()
        unresolvedManualSeekMs = -1L
        resolveJob?.cancel()
        recoveryJob?.cancel()
        previousWarmupJob?.cancel()
        previousWarmupJob = null
        previousWarmupVideoId = null
        positionSyncJob?.cancel()
        normalizationJob?.cancel()
        artworkJob?.cancel()
    }

    private fun sponsorVideoId(item: MediaItem?): String? {
        val videoId = item?.mediaMetadata?.extras?.getString(EXTRA_YOUTUBE_VIDEO_ID) ?: return null
        val uri = item.localConfiguration?.uri ?: return null
        return sponsorBlockVideoId(playbackQol.sponsorBlockEnabled, playbackQol.offlineOnlyMode,
            videoId, uri.scheme, HiFiStreams.providerFor(uri.toString()))
    }

    private fun clearSponsorBlock() {
        sponsorBlockJob?.cancel()
        sponsorBlockJob = null
        sponsorBlockEngine.reset()
        sponsorMarkerDuration = C.TIME_UNSET
        SponsorBlockUiState.publish(emptyList(), 0L)
    }

    private fun bindSponsorBlock(item: MediaItem?, reload: Boolean = false) {
        if (serviceDestroyed) return
        val videoId = sponsorVideoId(item)
        if (videoId == null) {
            if (sponsorBlockEngine.videoId != null) clearSponsorBlock()
            return
        }
        if (sponsorBlockEngine.videoId == videoId && !reload) {
            evaluateSponsorBlock(player.currentPosition, player.duration)
            return
        }
        sponsorBlockJob?.cancel()
        if (sponsorBlockEngine.videoId != videoId) sponsorBlockEngine.reset(videoId)
        else sponsorBlockEngine.setSegments(emptyList())
        if (unresolvedManualSeekMs >= 0L) {
            sponsorBlockEngine.suppressAt(unresolvedManualSeekMs)
            unresolvedManualSeekMs = -1L
        }
        SponsorBlockUiState.publish(emptyList(), 0L)
        val generation = playbackRequest.generation
        val categories = playbackQol.sponsorBlockCategories
        // Install a warm hit within the transition callback. Cache misses suspend on the client's worker.
        sponsorBlockJob = serviceScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val segments = sponsorBlockClient.segments(videoId, categories)
            ensureActive()
            if (!playbackRequest.isCurrent(generation) || sponsorVideoId(player.currentMediaItem) != videoId) return@launch
            sponsorBlockEngine.setSegments(segments)
            sponsorMarkerDuration = C.TIME_UNSET
            evaluateSponsorBlock(player.currentPosition, player.duration)
        }
    }

    private fun prefetchSponsorBlock(item: MediaItem?) {
        val previous = sponsorBlockPrefetchJob
        val videoId = sponsorVideoId(item)
        sponsorBlockPrefetchJob = if (videoId == null) null else serviceScope.launch(start = CoroutineStart.UNDISPATCHED) {
            sponsorBlockClient.segments(videoId, playbackQol.sponsorBlockCategories)
        }
        // Attach the new reader first in case a rebuilt standby still needs the same request.
        previous?.cancel()
    }

    private fun evaluateSponsorBlock(positionMs: Long, durationMs: Long): Boolean {
        val videoId = sponsorBlockEngine.videoId ?: return false
        if (sponsorBlockEngine.segments.isEmpty()) return false
        if (durationMs != sponsorMarkerDuration) {
            SponsorBlockUiState.publish(sponsorBlockEngine.segments, durationMs)
            sponsorMarkerDuration = durationMs
        }
        if (isCrossfading || manualTransition || recoveryNeeded || pendingSeekPos >= 0 ||
            !playbackRequest.playWhenReady || !player.playWhenReady || player.playbackState != Player.STATE_READY) return false
        val action = sponsorBlockEngine.evaluate(positionMs, durationMs) ?: return false
        if (sponsorVideoId(player.currentMediaItem) != videoId) {
            clearSponsorBlock()
            return false
        }
        when (action) {
            SponsorBlockAction.SkipToNext -> handlePlaybackCompleted(skippedOutro = true)
            is SponsorBlockAction.SkipTo -> {
                val playback = sponsorBlockEngine.playbackNumber
                player.seekTo(action.targetMs)
                if (showSponsorBlockToast) {
                    // A queued snackbar can outlive the service when the player UI is closed.
                    val owner = WeakReference(this)
                    SnackbarController.sendEvent(SnackbarEvent(
                        message = "Skipped ${action.segment.category.label.lowercase()} section",
                        iconResId = R.drawable.ic_skip_next,
                        actionLabel = "Undo",
                        onActionClick = {
                            val service = owner.get()
                            if (service != null && !service.serviceDestroyed && service.sponsorBlockEngine.playbackNumber == playback &&
                                service.sponsorVideoId(service.player.currentMediaItem) == videoId) {
                                service.seekToPosition(positionMs)
                            }
                        }
                    ))
                }
            }
        }
        return true
    }

    private fun captureLoadTarget(): PlaybackLoadTarget {
        val vm = viewModel
        val index = vm?.currentSongIndex?.value ?: -1
        val entry = vm?.songList?.value?.getOrNull(index)?.takeIf { selectedSong?.sameTrackAs(it) == true }
        return PlaybackLoadTarget(playbackRequest.generation, index, entry, vm?.queueRevision ?: -1L)
    }

    private fun isCurrentLoad(target: PlaybackLoadTarget): Boolean {
        val vm = viewModel
        return !serviceDestroyed && !isCastSessionActive && target.matches(
            playbackRequest.generation, vm?.currentSongIndex?.value ?: -1,
            vm?.songList?.value.orEmpty(), vm?.queueRevision ?: -1L
        )
    }

    private fun resolveAndLoad(uri: Uri, isRetry: Boolean = false) {
        val target = captureLoadTarget()
        resolveJob?.cancel()
        val generation = playbackRequest.generation
        val positionVersion = positionRevision
        val song = selectedSong
        val allowPositionSync = pendingSeekPos < 0 && hasAuthenticatedSession()
        if (uri.scheme != "innertube") {
            loadAudioInternal(uri)
            return
        }
        val videoId = uri.host
        if (videoId.isNullOrBlank()) {
            handleResolutionFailure(generation)
            return
        }
        resolveJob = serviceScope.launch {
            try {
                val resolved = resolveStream(videoId, song, isRetry)
                ensureActive()
                if (!isCurrentLoad(target)) return@launch
                if (resolved == null) {
                    Log.w(TAG, "Unable to resolve selected track $videoId; retaining the selection")
                    handleResolutionFailure(generation)
                    return@launch
                }
                recoveryNeeded = false
                if (song != null && song.videoId == videoId) {
                    val current = selectedSong
                    if (current != null && current.sameTrackAs(song)) {
                        val credit = resolved.musicArtist.takeIf { resolved.youtubeVideoId == videoId }
                            ?: YouTubeMusic.knownMusicArtist(videoId)
                        selection.select(current.withRecoveredMetadata(credit))
                        viewModel?.applyArtistCredit(current, credit)
                    }
                }
                val resolvedUri = resolved.url.toUri()
                loadAudioInternal(resolvedUri, resolved)
                if (allowPositionSync && positionVersion == positionRevision && resolvedUri.isRemotePlaybackUri()) {
                    syncPlaybackPosition(videoId, generation, positionVersion)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (isCurrentLoad(target)) {
                    Log.w(TAG, "Unable to load selected stream", error)
                    handleResolutionFailure(generation)
                }
            }
        }
    }

    private suspend fun resolveStream(videoId: String, song: SongItem?, isRetry: Boolean = false): ResolvedStream? = withContext(Dispatchers.IO) {
        initializeCache(applicationContext)
        val selected = song?.takeIf { it.videoId == videoId }
        fun downloaded() = (selected?.let { SongDownloader.getDownloadedUri(applicationContext, it) }
            ?: SongDownloader.getDownloadedUri(applicationContext, videoId)
        )?.let { ResolvedStream(it.toString()) }
        downloaded()?.let { return@withContext it }
        if (playbackQol.offlineOnlyMode) return@withContext null
        val selectedSong = selected?.takeIf { PlaybackPolicy.shouldResolveLosslessOnRetry(isRetry) }
        selectedSong?.let { HiFiStreams.cachedStream(applicationContext, it) }?.let { cached ->
            return@withContext ResolvedStream(cached.url, cacheKey = HiFiStreams.cacheKey(selectedSong, cached),
                bitrateBps = cached.bitrate.takeIf { it > 0 }, contentLengthBytes = cached.contentLength?.takeIf { it > 0L })
        }
        val resolved = kotlinx.coroutines.coroutineScope {
            val hifi = selectedSong?.let { song -> async(Dispatchers.IO) { HiFiStreams.resolve(applicationContext, song) } }
            val youtube = async {
                delay(if (hifi == null) 0L else 400L)
                YouTubeMusic.getResolvedStream(videoId).getOrNull()?.takeIf { it.url.isNotBlank() }
            }
            try {
                var hifiResult: com.lumen.audio.data.innertube.StreamData? = null
                var youtubeResult: ResolvedStream? = null
                var hifiDone = hifi == null
                var youtubeDone = false
                while (!hifiDone || !youtubeDone) {
                    val result = kotlinx.coroutines.selects.select<Pair<Boolean, Any?>> {
                        hifi?.takeIf { !hifiDone }?.onAwait { true to it }
                        if (!youtubeDone) youtube.onAwait { false to it }
                    }
                    if (result.first) {
                        hifiDone = true
                        hifiResult = result.second as? com.lumen.audio.data.innertube.StreamData
                        if (hifiResult?.mimeType?.contains("flac", true) == true) {
                            return@coroutineScope ResolvedStream(hifiResult!!.url,
                                cacheKey = selectedSong?.let { HiFiStreams.cacheKey(it, hifiResult!!) },
                                bitrateBps = hifiResult!!.bitrate.takeIf { it > 0 },
                                contentLengthBytes = hifiResult!!.contentLength?.takeIf { it > 0L })
                        }
                    } else {
                        youtubeDone = true
                        youtubeResult = result.second as? ResolvedStream
                        if (youtubeResult != null && !hifiDone) {
                            val grace = kotlinx.coroutines.withTimeoutOrNull(450L) {
                                hifi!!.await()?.takeIf { it.mimeType.contains("flac", true) }
                            }
                            hifiDone = true
                            if (grace?.mimeType?.contains("flac", true) != true) return@coroutineScope youtubeResult
                            hifiResult = grace
                        }
                    }
                    if (hifiDone && hifiResult != null) {
                        return@coroutineScope ResolvedStream(hifiResult!!.url,
                            cacheKey = selectedSong?.let { HiFiStreams.cacheKey(it, hifiResult!!) },
                            bitrateBps = hifiResult!!.bitrate.takeIf { it > 0 },
                            contentLengthBytes = hifiResult!!.contentLength?.takeIf { it > 0L })
                    }
                    if (hifiDone && youtubeDone) return@coroutineScope youtubeResult
                }
                youtubeResult
            } finally {
                hifi?.cancel()
                youtube.cancel()
            }
        }
        if (playbackQol.offlineOnlyMode) downloaded() else resolved
    }

    private fun hasAuthenticatedSession(): Boolean =
        !com.lumen.audio.data.innertube.InnerTubeClient.cookie.isNullOrBlank()

    private suspend fun remoteResumePosition(videoId: String): Long? = kotlinx.coroutines.withTimeoutOrNull(2_000L) {
        withContext(Dispatchers.IO) { YouTubeMusic.getPlaybackPosition(videoId).getOrNull() }
    }?.takeIf { it > 2_000L }

    private fun notifyTelemetryWhenReady() {
        if (player.playbackState != Player.STATE_READY || telemetryGeneration == playbackRequest.generation) return
        val song = viewModel?.currentSong?.value ?: return
        telemetryGeneration = playbackRequest.generation
        val videoId = song.videoId
        if (videoId.isNullOrBlank() || !hasAuthenticatedSession()) telemetryManager.stopTelemetry()
        else telemetryManager.onSongChanged(videoId, song.duration)
        telemetryManager.onPlaybackStateChanged(player.isPlaying)
    }

    private fun syncPlaybackPosition(videoId: String, generation: Long, positionVersion: Long) {
        if (!hasAuthenticatedSession()) return
        positionSyncJob?.cancel()
        positionSyncJob = serviceScope.launch {
            val position = remoteResumePosition(videoId) ?: return@launch
            ensureActive()
            if (!playbackRequest.isCurrent(generation) || !playbackRequest.playWhenReady ||
                positionVersion != positionRevision) return@launch
            player.seekTo(position)
        }
    }

    private fun isRecoverablePlaybackError(error: PlaybackException): Boolean = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_TIMEOUT -> true
        else -> false
    }

    private fun updateBufferWatchdog() {
        bufferWatchdog?.cancel()
        if (serviceDestroyed || player.playbackState != Player.STATE_BUFFERING ||
            !player.playWhenReady || !playbackRequest.playWhenReady) return
        val target = captureLoadTarget()
        val source = currentSourceUri
        val owner = player
        bufferWatchdog = serviceScope.launch {
            delay(8_000L)
            if (!isCurrentLoad(target) || player !== owner || currentSourceUri != source ||
                recoveryNeeded || !playbackRequest.playWhenReady ||
                player.playbackState != Player.STATE_BUFFERING || !player.playWhenReady || manualTransition || isCrossfading) return@launch
            bufferWatchdog = null
            if (restoreOriginalAfterUpgradeFailure()) return@launch
            if (pendingSeekPos < 0L) pendingSeekPos = player.currentPosition.coerceAtLeast(0L)
            val failedMirror = source?.toString()?.let(HiFiStreams::rejectIfResolved) == true
            if (source.isRemotePlaybackUri()) {
                handleStreamPlaybackFailure(failedMirror)
            } else {
                player.stop()
                recoverSource(retryable = true, immediate = true)
            }
        }
    }

    /** A MediaStore row may outlive its URI. Only try the file path from this same local selection. */
    private fun recoverSource(retryable: Boolean, immediate: Boolean = false) {
        val uri = currentSourceUri
        val path = selectedSong?.path
        if (uri?.scheme != "content" || originalSourceUri != uri || path.isNullOrBlank() || !File(path).isAbsolute) {
            scheduleRecovery(retryable, immediate)
            return
        }
        recoveryJob?.cancel()
        val generation = playbackRequest.generation
        recoveryJob = serviceScope.launch {
            val local = withContext(Dispatchers.IO) {
                runCatching { File(path).takeIf { it.isFile && it.canRead() } }.getOrNull()
            }
            if (!playbackRequest.isCurrent(generation) || currentSourceUri != uri) return@launch
            recoveryJob = null
            if (local == null) {
                scheduleRecovery(retryable, immediate)
                return@launch
            }
            invalidateNextPreparation()
            loadAudioInternal(Uri.fromFile(local))
        }
    }

    private fun handleResolutionFailure(generation: Long) {
        if (!playbackRequest.isCurrent(generation)) return
        applyPlaybackFailureDecision(playbackFailurePolicy.onResolutionFailure(), generation)
    }

    private fun handleStreamPlaybackFailure(failedMirror: Boolean = false) {
        val generation = playbackRequest.generation
        val decision = playbackFailurePolicy.onStreamFailure(hasInternetConnection(), failedMirror)
        applyPlaybackFailureDecision(decision, generation)
    }

    private fun applyPlaybackFailureDecision(decision: PlaybackFailureDecision, generation: Long) {
        if (!playbackRequest.isCurrent(generation)) return
        recoveryJob?.cancel()
        positionSyncJob?.cancel()
        bufferWatchdog?.cancel()
        stablePlaybackSinceMs = 0L
        invalidateNextPreparation()
        viewModel?.setPlaybackReady(false)
        viewModel?.setIsPlaying(false)
        when (decision.action) {
            PlaybackFailureAction.RETRY_SAME_TRACK -> retryFailedTrack(decision.delayMs, decision.tryAnotherHost)
            PlaybackFailureAction.SKIP_TRACK -> skipFailedTrack(decision.delayMs)
            PlaybackFailureAction.PAUSE -> pauseAfterPlaybackFailures()
        }
    }

    private fun retryFailedTrack(delayMs: Long, tryAnotherHost: Boolean) {
        val target = captureLoadTarget()
        val uri = originalSourceUri ?: return pauseAfterPlaybackFailures()
        recoveryNeeded = true
        player.stop()
        player.clearMediaItems()
        recoveryJob = serviceScope.launch {
            if (delayMs > 0L) delay(delayMs)
            if (!isCurrentLoad(target) || !playbackRequest.playWhenReady) return@launch
            uri.takeIf { it.scheme == "innertube" }?.host?.let(YouTubeMusic::invalidateStream)
            resolveAndLoad(uri, isRetry = !tryAnotherHost)
        }
    }

    private fun skipFailedTrack(delayMs: Long) {
        val target = captureLoadTarget()
        recoveryNeeded = true
        player.stop()
        player.clearMediaItems()
        recoveryJob = serviceScope.launch {
            if (delayMs > 0L) delay(delayMs)
            if (!isCurrentLoad(target) || !playbackRequest.playWhenReady) return@launch
            recoveryJob = null
            viewModel?.playNextSong(force = true) ?: pauseAfterPlaybackFailures()
        }
    }

    private fun pauseAfterPlaybackFailures() {
        playbackRequest.setPlaybackIntent(false)
        player.pause()
        viewModel?.setIsPlaying(false)
        updateWidgetState(false)
        SnackbarController.showMessage(
            if (!hasInternetConnection()) "No internet connection" else "Playback paused: Unable to stream tracks"
        )
    }

    private fun hasInternetConnection(): Boolean {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = connectivity.activeNetwork ?: return false
        return connectivity.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private fun scheduleRecovery(retryable: Boolean, immediate: Boolean = false) {
        recoveryNeeded = true
        stablePlaybackSinceMs = 0L
        viewModel?.setPlaybackReady(false)
        invalidateNextPreparation()
        positionSyncJob?.cancel()
        recoveryJob?.cancel()
        val delayMs = playbackRequest.nextRecoveryDelayMs(retryable)
        if (delayMs == null) {
            playbackRequest.setPlaybackIntent(false)
            player.pause()
            viewModel?.setIsPlaying(false)
            updateWidgetState(false)
            return
        }
        val generation = playbackRequest.generation
        val uri = originalSourceUri ?: return
        recoveryJob = serviceScope.launch {
            if (!immediate) delay(delayMs)
            if (!playbackRequest.isCurrent(generation) || !playbackRequest.playWhenReady) return@launch
            uri.takeIf { it.scheme == "innertube" }?.host?.let(YouTubeMusic::invalidateStream)
            resolveAndLoad(uri)
        }
    }

    private fun invalidateNextPreparation() {
        crossmixDirector.onQueueChanged()
        preparationGeneration += 1
        nextPreparationJob?.cancel()
        nextPreparationJob = null
        nextPreparationRetryJob?.cancel()
        nextPreparationRetryJob = null
        nextPreparationFailures = 0
        nextTarget = null
        manualTransition = false
        preparedForSongId = null
        cancelCrossfade()
        mixPlan = null
        AutoMixUiState.transitionWindow.value = null
        nextPlayerListener?.let { nextPlayer?.removeListener(it) }
        nextPlayerListener = null
        nextPlayer?.let(::releaseDeck)
        nextPlayer = null
        nextProcessor = null
        nextDspProcessor = null
        nextFilter = null
        // The active item is not always index zero while a native transition is being dispatched.
        val activeIndex = player.currentMediaItemIndex
        if (activeIndex >= 0 && activeIndex + 1 < player.mediaItemCount) {
            player.removeMediaItems(activeIndex + 1, player.mediaItemCount)
        }
    }

    private fun queueIndex(target: QueueTransitionTarget): Int =
        viewModel?.songList?.value?.let(target::indexIn) ?: -1

    private val overlapEnabled get() = !UsbDacManager.bypass &&
        (crossmixMode == CrossmixMode.CROSSMIX || crossfadeDurationMs > 0 || autoMix != null)

    fun requestQueueTransition(index: Int): Boolean {
        val vm = viewModel ?: return false
        val song = vm.songList.value.getOrNull(index) ?: return false
        if (isCastSessionActive || !overlapEnabled || !playbackRequest.playWhenReady || vm.currentSong.value == null ||
            (!player.isPlaying && !manualTransition && !isCrossfading)) return false

        crossmixDirector.onItemChanged()
        positionSyncJob?.cancel()
        AutoMixUiState.transitionWindow.value = null
        if (index == vm.currentSongIndex.value && song.id == vm.currentSong.value?.id && player.playerError == null) {
            invalidateNextPreparation()
            seekTo(0)
            return true
        }

        val target = nextTarget
        if (target != null && queueIndex(target) == index && player.mediaItemCount == 1 &&
            (nextPlayer != null || nextPreparationJob?.isActive == true)) {
            manualTransition = true
            // Explicit skips must also wake a preparation already waiting on the remote reserve.
            nextPreparationAllowed.value = true
            startPendingTransition()
        } else {
            invalidateNextPreparation()
            manualTransition = true
            prepareQueueTarget(QueueTransitionTarget(song, index))
        }
        return true
    }

    private fun preloadNextSongIntoQueue() {
        if (isCastSessionActive) return
        val vm = viewModel ?: return
        val current = vm.currentSong.value ?: return
        if (canPrepareNext()) preloadPreviousSong(vm, current)
        if (manualTransition || preparedForSongId == current.id) return
        if (vm.sleepTimerMode.value == PlayerSharedViewModel.SleepTimerMode.END_OF_SONG ||
            (vm.sleepTimerMode.value == PlayerSharedViewModel.SleepTimerMode.END_OF_QUEUE &&
                vm.currentSongIndex.value == vm.songList.value.lastIndex)) return
        vm.prefetchRadioForQueueProgress()
        val nextIndex = vm.getNextSongIndex()
        val song = vm.songList.value.getOrNull(nextIndex)
        if (song == null) {
            preparedForSongId = current.id
        } else {
            prepareQueueTarget(QueueTransitionTarget(song, nextIndex))
        }
    }

    private fun preloadPreviousSong(vm: PlayerSharedViewModel, current: SongItem) {
        val previousIndex = PlaybackPolicy.previousWarmupIndex(vm.currentSongIndex.value) ?: return
        val previous = vm.songList.value.getOrNull(previousIndex) ?: return
        val videoId = previous.videoId?.takeIf { it.isNotBlank() } ?: return
        val settings = getSharedPreferences("AppSettings", MODE_PRIVATE)
        val dataSaver = settings.getBoolean("data_saver", false) ||
            settings.getString("audio_quality", "High").equals("Data Saver", ignoreCase = true)
        if (!PlaybackPolicy.mayWarmPreviousTrack(
                vm.currentSongIndex.value, isUnmeteredNetworkAvailable(), playbackQol.offlineOnlyMode, dataSaver
            )) return
        if (previousWarmupVideoId == videoId) return

        previousWarmupJob?.cancel()
        previousWarmupVideoId = videoId
        val selectionGeneration = playbackRequest.generation
        val queueRevision = vm.queueRevision
        previousWarmupJob = serviceScope.launch {
            var cached = false
            try {
                val source = HiFiStreams.cachedStream(applicationContext, previous)?.let { cached ->
                    ResolvedStream(cached.url, cacheKey = HiFiStreams.cacheKey(previous, cached),
                        bitrateBps = cached.bitrate.takeIf { it > 0 },
                        contentLengthBytes = cached.contentLength?.takeIf { it > 0L })
                } ?: resolveStream(videoId, previous) ?: return@launch
                val cache = initializeCache(applicationContext)
                ensureActive()
                if (!isCurrentPreviousWarmup(vm, current, previous, previousIndex, selectionGeneration, queueRevision)) {
                    return@launch
                }
                val specBuilder = androidx.media3.datasource.DataSpec.Builder()
                    .setUri(source.url)
                    .setLength(PREVIOUS_TRACK_WARMUP_BYTES)
                source.cacheKey?.let(specBuilder::setKey)
                val httpFactory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
                    com.lumen.audio.data.innertube.SharedHttpClients.streaming
                ).setUserAgent(STREAM_USER_AGENT)
                val upstreamFactory: DataSource.Factory =
                    if (com.lumen.audio.data.deezer.DeezerStreamUri.isStreamUri(source.url.toUri())) {
                        com.lumen.audio.data.deezer.DeezerDecryptingDataSource.factory(httpFactory)
                    } else {
                        chunkedHttpDataSourceFactory(httpFactory)
                    }
                val cacheDataSource = androidx.media3.datasource.cache.CacheDataSource.Factory()
                    .setCache(cache)
                    .setUpstreamDataSourceFactory(upstreamFactory)
                    .setFlags(androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                    .createDataSource()
                withContext(Dispatchers.IO) {
                    val coroutineContext = currentCoroutineContext()
                    androidx.media3.datasource.cache.CacheWriter(cacheDataSource, specBuilder.build(), null) { _, _, _ ->
                        coroutineContext.ensureActive()
                    }.cache()
                }
                cached = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.d(TAG, "Previous track warmup skipped for ${previous.id}", error)
            } finally {
                if (!cached && previousWarmupVideoId == videoId) previousWarmupVideoId = null
            }
        }
    }

    private fun isCurrentPreviousWarmup(
        vm: PlayerSharedViewModel,
        current: SongItem,
        previous: SongItem,
        previousIndex: Int,
        selectionGeneration: Long,
        queueRevision: Long
    ): Boolean = !serviceDestroyed && playbackRequest.isCurrent(selectionGeneration) &&
        vm.queueRevision == queueRevision && vm.currentSong.value?.sameTrackAs(current) == true &&
        vm.songList.value.getOrNull(previousIndex)?.sameTrackAs(previous) == true

    private fun createCacheDataSourceFactory(
        httpFactory: androidx.media3.datasource.okhttp.OkHttpDataSource.Factory,
        deezerFactory: DataSource.Factory? = null
    ): DataSource.Factory = DataSource.Factory {
        val cache = cacheReady
        val networkFactory = chunkedHttpDataSourceFactory(httpFactory)
        val httpCache = if (cache == null) networkFactory
            else androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache)
                .setUpstreamDataSourceFactory(networkFactory)
                .setFlags(androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val deezerUpstream = deezerFactory ?: DataSource.Factory { networkFactory.createDataSource() }
        val deezerCache = if (cache == null) deezerUpstream
            else androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache)
                .setUpstreamDataSourceFactory(deezerUpstream)
                .setFlags(androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        PlaybackDataSource(httpCache.createDataSource(), deezerUpstream.createDataSource(), deezerCache.createDataSource())
    }

    private fun chunkedHttpDataSourceFactory(
        httpFactory: androidx.media3.datasource.okhttp.OkHttpDataSource.Factory
    ): DataSource.Factory {
        val networkFactory = androidx.media3.datasource.DefaultDataSource.Factory(this, httpFactory)
        return com.lumen.audio.data.innertube.ChunkedRangeDataSource.Factory(
            upstreamFactory = networkFactory,
            chunkBytes = 256L * 1024L,
            streamRefresher = { uri ->
                com.lumen.audio.data.innertube.InnerTubeXResolver.refreshExpiredStreamSync(uri.toString())
            }
        )
    }

    internal fun tryAdvanceToQueueIndex(index: Int, song: SongItem): Boolean {
        if (isCastSessionActive || overlapEnabled || !player.hasNextMediaItem() || player.nextMediaItemIndex < 0) return false
        val next = player.getMediaItemAt(player.nextMediaItemIndex)
        val queuedIndex = next.localConfiguration?.tag as? Int
        val matches = if (queuedIndex != null) queuedIndex == index && next.mediaId == song.id.toString()
            else next.mediaId == song.id.toString() && next.localConfiguration?.uri == song.contentUri
        if (!matches) return false
        player.seekToNextMediaItem()
        if (!player.playWhenReady) play()
        return true
    }

    private fun isUnmeteredNetworkAvailable(): Boolean {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = connectivity.activeNetwork ?: return false
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun prepareQueueTarget(target: QueueTransitionTarget) {
        val current = viewModel?.currentSong?.value ?: return
        val selection = playbackRequest.generation
        val preparation = preparationGeneration
        val song = target.song
        nextTarget = target
        preparedForSongId = current.id
        autoMix?.retainTracks(current.mixId(), song.mixId())
        fun currentRequest() = PlaybackPolicy.isCurrentPreparation(
            selection, playbackRequest.generation, preparation, preparationGeneration,
            current.id, viewModel?.currentSong?.value?.id, nextTarget === target && queueIndex(target) >= 0
        )
        nextPreparationJob = serviceScope.launch {
            try {
                while (!manualTransition && !canPrepareNext()) {
                    nextPreparationAllowed.value = false
                    nextPreparationAllowed.first { it || canPrepareNext() }
                }
                if (!currentRequest()) return@launch
                val uri = song.contentUri
                val videoId = song.videoId?.takeIf { it.isNotBlank() } ?: uri.host.takeIf { uri.scheme == "innertube" }
                val source = if (videoId.isNullOrBlank()) ResolvedStream(uri.toString()) else
                    kotlinx.coroutines.withTimeoutOrNull(30_000L) { resolveStream(videoId, song) }
                ensureActive()
                if (!currentRequest()) return@launch
                check(source != null && source.url.isNotBlank()) { "No playable source for ${song.id}" }
                val resolved = source.url.toUri()
                check(resolved.scheme != "innertube") { "Unresolved standby URI" }
                val artist = source.musicArtist.takeIf { videoId != null && source.youtubeVideoId == videoId }
                    ?: YouTubeMusic.knownMusicArtist(videoId)
                viewModel?.applyArtistCredit(song, artist)
                val queuedSong = viewModel?.songList?.value?.getOrNull(queueIndex(target)) ?: song
                val item = buildMediaItem(resolved, queuedSong, source.cacheKey,
                    queueIndex(target), fromYouTube = !videoId.isNullOrBlank(), bitrateBps = source.bitrateBps,
                    contentLengthBytes = source.contentLengthBytes, youtubeVideoId = source.youtubeVideoId)
                prefetchSponsorBlock(item)
                val sameAlbum = !current.albumName.isNullOrBlank() && current.albumName.equals(song.albumName, true) ||
                    current.videoId == null && song.videoId == null && current.albumId > 0 && current.albumId == song.albumId
                if (overlapEnabled && (manualTransition || crossmixMode != CrossmixMode.CROSSMIX &&
                        (!crossfadeGapless || !sameAlbum))) {
                    installStandby(item, target)
                    autoMix?.let { analyzer ->
                        currentSourceUri?.let { analyzer.request(current.mixId(), it, player.duration.takeIf { ms -> ms > 0 } ?: current.duration) }
                        analyzer.request(song.mixId(), resolved, song.duration)
                    }
                    if (manualTransition) startPendingTransition()
                } else if (player.mediaItemCount == 1) {
                    player.addMediaItem(item)
                    if (crossmixMode == CrossmixMode.CROSSMIX && player.playbackState == Player.STATE_READY) {
                        crossmixDirector.schedule()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (currentRequest()) standbyFailed(target, error)
            }
        }
    }

    private fun installStandby(item: MediaItem, target: QueueTransitionTarget) {
        val processor = createBalanceProcessor().apply {
            setBalance((viewModel?.balance?.value ?: 0f) / 50f)
            setHapticsEnabled(viewModel?.hapticManager?.isHapticsEnabled == true)
        }
        val dsp = FloatDspChainProcessor { UsbDacManager.bypass }.apply { setConfig(effectiveDsp()) }
        val filter = AutoMixFilterProcessor()
        val crossmix = CrossmixTransitionAudioProcessor().apply { isDspBypassed = UsbDacManager.bypass }
        val incoming = buildExoPlayer(processor, dsp, filter, crossmix)
        nextProcessor = processor
        nextDspProcessor = dsp
        nextFilter = filter
        nextPlayer = incoming
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                handler.post {
                    if (!serviceDestroyed && nextPlayer === incoming && nextTarget === target) standbyFailed(target, error)
                }
            }
        }
        nextPlayerListener = listener
        incoming.addListener(listener)
        incoming.volume = 0f
        incoming.playWhenReady = false
        incoming.playbackParameters = player.playbackParameters
        incoming.setMediaItem(item)
        incoming.prepare()
    }

    private fun standbyFailed(target: QueueTransitionTarget, error: Throwable? = null) {
        if (nextTarget !== target) return
        Log.w(TAG, "Standby unavailable for ${target.song.id}", error)
        val vm = viewModel ?: return
        val index = queueIndex(target)
        val manual = manualTransition
        val failures = nextPreparationFailures + 1
        val outgoingEnded = player.playbackState == Player.STATE_ENDED || player.playerError != null
        if (error is PlaybackException) {
            nextPlayer?.currentMediaItem?.localConfiguration?.uri?.toString()?.let(HiFiStreams::rejectIfResolved)
            target.song.videoId?.let(YouTubeMusic::invalidateStream)
        }
        invalidateNextPreparation()
        if (index < 0) return
        if (outgoingEnded && playbackRequest.playWhenReady) {
            vm.playSongAtIndexDirect(index)
            return
        }
        preparedForSongId = vm.currentSong.value?.id
        if (failures > 2) {
            if (manual) android.widget.Toast.makeText(this, getString(R.string.cannot_play_track, target.song.title),
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        nextTarget = target
        manualTransition = manual
        nextPreparationFailures = failures
        val preparation = preparationGeneration
        nextPreparationRetryJob = serviceScope.launch {
            delay(failures * if (manual) 1_000L else 5_000L)
            if (preparation == preparationGeneration && nextTarget === target && queueIndex(target) >= 0) prepareQueueTarget(target)
        }
    }

    private fun canPrepareNext(): Boolean = PlaybackPolicy.mayPrepareNext(
        remote = currentSourceUri.isRemotePlaybackUri(),
        ready = player.playbackState == Player.STATE_READY && !recoveryNeeded,
        playWhenReady = playbackRequest.playWhenReady,
        bufferedDurationMs = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0L),
        remainingDurationMs = if (player.duration > 0) player.duration - player.currentPosition else 0L
    )

    fun refreshNativeQueue(rebuildStandby: Boolean = false) {
        if (isCastSessionActive) return
        if (manualTransition) {
            val target = nextTarget
            val index = pendingQueueIndex
            if (target != null && index != null && overlapEnabled) {
                if (rebuildStandby) {
                    invalidateNextPreparation()
                    manualTransition = true
                    prepareQueueTarget(target)
                }
                return
            }
            if (index != null && playbackRequest.playWhenReady) {
                viewModel?.playSongAtIndexDirect(index)
                return
            }
        }
        val vm = viewModel
        val previous = nextTarget
        val nextIndex = vm?.getNextSongIndex() ?: -1
        val nextSong = vm?.songList?.value?.getOrNull(nextIndex)
        if (!rebuildStandby && (previous == null && nextSong == null ||
                previous != null && nextSong != null && queueIndex(previous) == nextIndex && previous.song.sameTrackAs(nextSong))) return
        invalidateNextPreparation()
        preloadNextSongIntoQueue()
    }

    fun play() {
        playbackRequest.setPlaybackIntent(true)
        viewModel?.setIsPlaying(true)
        activeCastPlayer?.let { remote ->
            if (castTrackLoaded) {
                if (remote.playbackState == Player.STATE_ENDED) remote.seekTo(0L)
                if (remote.playbackState == Player.STATE_IDLE) remote.prepare()
                remote.play()
            } else if (castLoadJob?.isActive != true) {
                originalSourceUri?.let { loadCastTrack(it, castPositionMs) }
            }
            return
        }
        if (resolveJob?.isActive == true || recoveryJob?.isActive == true) return
        if (!manualTransition && (recoveryNeeded || player.playerError != null)) {
            playbackRequest.resetRecoveryBudget()
            originalSourceUri?.let { uri ->
                recoveryNeeded = false
                uri.takeIf { it.scheme == "innertube" }?.host?.let(YouTubeMusic::invalidateStream)
                resolveAndLoad(uri)
            }
            return
        }
        if (player.currentMediaItem == null) {
            val uri = originalSourceUri ?: viewModel?.songUri?.value
            if (uri != null) {
                val pos = pendingSeekPos.takeIf { it >= 0 } ?: viewModel?.currentPosition?.value?.toLong() ?: 0L
                loadAndPlay(uri, pos)
            }
            return
        }
        if (transportTransitions.enabled && player.currentMediaItem != null &&
            player.playbackState != Player.STATE_IDLE && TransportHost().canFade()) {
            transportTransitions.play()
        } else if (requestAudioFocus()) {
            if (player.playerError == null) {
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
            isPausedByFocusLoss = false
            focusVolume = 1f
            applyCurrentBaseVolume()
            if (manualTransition) startPendingTransition()
            preloadNextSongIntoQueue()
        } else {
            playbackRequest.setPlaybackIntent(false)
            viewModel?.setIsPlaying(false)
        }
    }

    fun pause() {
        if (transportTransitions.enabled && player.isPlaying && TransportHost().canFade()) {
            transportTransitions.pause()
        } else {
            pauseImmediately()
        }
    }

    private fun pauseImmediately() {
        bufferWatchdog?.cancel()
        viewModel?.cancelRadioRequest()
        playbackRequest.setPlaybackIntent(false)
        positionRevision += 1
        isPausedByFocusLoss = false
        recoveryJob?.cancel()
        positionSyncJob?.cancel()
        activeCastPlayer?.let { if (castTrackLoaded) it.pause() } ?: player.pause()
        crossmixOutgoing?.pause()
        if (isCrossfading) cancelCrossfade()
        viewModel?.setIsPlaying(false)
        updateWidgetState(false)
        persistPosition()
    }

    fun setShuffleModeEnabled(enabled: Boolean) {
        if (player.shuffleModeEnabled != enabled) {
            player.shuffleModeEnabled = enabled
            refreshNativeQueue()
        }
    }

    fun stop() {
        playbackRequest.begin(false)
        cancelSelectionWork()
        transportTransitions.cancel()
        crossmixDirector.onItemChanged()
        sponsorBlockPrefetchJob?.cancel()
        invalidateNextPreparation()
        activeCastPlayer?.stop()
        castTrackLoaded = false
        player.pause()
        player.stop()
        persistPosition()
        viewModel?.setIsPlaying(false)
        viewModel?.setPlaybackReady(false)
        abandonAudioFocus()
    }

    fun seekTo(position: Int) = seekToPosition(position.toLong())

    private fun seekToPosition(position: Long) {
        transportTransitions.cancel()
        activeCastPlayer?.let { remote ->
            castPositionMs = position.coerceAtLeast(0L)
            if (castTrackLoaded) remote.seekTo(castPositionMs)
            viewModel?.setCurrentPosition(castPositionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            return
        }
        if (sponsorBlockEngine.videoId != null) sponsorBlockEngine.suppressAt(position)
        else if (resolveJob?.isActive == true) unresolvedManualSeekMs = position
        positionRevision += 1
        positionSyncJob?.cancel()
        if (resolveJob?.isActive == true || recoveryNeeded) pendingSeekPos = position
        if (manualTransition) invalidateNextPreparation() else cancelCrossfade()
        mixPlan = null
        AutoMixUiState.transitionWindow.value = null
        player.seekTo(position)
        preloadNextSongIntoQueue()
    }

    fun playPrevious() {
        if (transportTransitions.enabled && TransportHost().canFade()) transportTransitions.skipPrevious()
        else viewModel?.playPreviousSong()
    }
    fun playNext() {
        if (transportTransitions.enabled && TransportHost().canFade()) transportTransitions.skipNext()
        else viewModel?.playNextSong(force = true)
    }

    private fun buildMediaItem(uri: Uri, youtubeVideoId: String?): MediaItem {
        val cacheKey = currentSourceCacheKey.takeIf { uri == currentSourceUri }
        val bitrateBps = currentSourceBitrateBps.takeIf { uri == currentSourceUri }
        val contentLengthBytes = currentSourceContentLengthBytes.takeIf { uri == currentSourceUri }
        return buildMediaItem(uri, selectedSong, cacheKey,
            bitrateBps = bitrateBps, contentLengthBytes = contentLengthBytes, youtubeVideoId = youtubeVideoId)
    }

    private fun PlayerSharedViewModel.queueIndexOf(item: MediaItem?): Int =
        songList.value.indexOfQueueEntry(item?.mediaId?.toLongOrNull(), item?.localConfiguration?.tag as? Int)

    private fun buildMediaItem(uri: Uri, song: SongItem?, cacheKey: String? = null,
        queueIndex: Int? = null, fromYouTube: Boolean = originalSourceUri?.scheme == "innertube",
        bitrateBps: Int? = null, contentLengthBytes: Long? = null, youtubeVideoId: String? = null): MediaItem {
        val metadataBuilder = androidx.media3.common.MediaMetadata.Builder()
            .setTitle(song?.title ?: "Lumen")
            .setArtist(ArtistCredit.display(song?.artist))
            .setExtras(Bundle().apply {
                val provider = HiFiStreams.providerFor(uri.toString()) ?: when (uri.scheme) {
                    "file", "content" -> "Local file"
                    "https", "http" -> if (fromYouTube) "YouTube Music" else "Network stream"
                    else -> "Audio"
                }
                putString("stream_provider", provider)
                youtubeVideoId?.let { putString(EXTRA_YOUTUBE_VIDEO_ID, it) }
                bitrateBps?.takeIf { it > 0 }?.let { putInt("stream_bitrate_bps", it) }
                contentLengthBytes?.takeIf { it > 0L }?.let { putLong("stream_content_length_bytes", it) }
            })
        
        if (song != null && selectedSong?.sameTrackAs(song) == true) {
            currentArtworkData?.let { metadataBuilder.setArtworkData(it, androidx.media3.common.MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
        }

        return MediaItem.Builder()
            .setUri(uri)
            .setTag(queueIndex)
            .setCustomCacheKey(cacheKey.takeIf { uri.scheme == "http" || uri.scheme == "https" })
            .setMediaId(song?.id?.toString().orEmpty())
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    private fun refreshArtwork(song: SongItem) {
        artworkJob?.cancel()
        val key = song.getArtworkCacheKey()
        encodedArtwork.get(key)?.let {
            publishArtwork(it)
            return
        }
        publishArtwork(null)
        val generation = playbackRequest.generation
        artworkJob = serviceScope.launch {
            val albumArt = LocalArtwork.loadBitmap(applicationContext, song.getArtworkModel(), 256) ?: return@launch
            val artwork = withContext(Dispatchers.Default) {
                val safeSource = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && albumArt.config == Bitmap.Config.HARDWARE) {
                    albumArt.copy(Bitmap.Config.ARGB_8888, false)
                } else albumArt
                if (safeSource == null || safeSource.isRecycled || safeSource.width <= 0 || safeSource.height <= 0) return@withContext null
                val size = min(safeSource.width, safeSource.height)
                val square = Bitmap.createBitmap(safeSource, (safeSource.width - size) / 2, (safeSource.height - size) / 2, size, size)
                val target = min(384, size)
                val bitmap = if (target < size) square.scale(target, target, true) else square
                val stream = java.io.ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream)
                EncodedArtwork(bitmap, stream.toByteArray())
            } ?: return@launch
            ensureActive()
            if (!playbackRequest.isCurrent(generation) || selectedSong?.sameTrackAs(song) != true) return@launch
            encodedArtwork.put(key, artwork)
            publishArtwork(artwork)
        }
    }

    private fun publishArtwork(artwork: EncodedArtwork?) {
        currentAlbumArt = artwork?.bitmap
        currentArtworkData = artwork?.bytes
        val item = player.currentMediaItem ?: return
        val index = player.currentMediaItemIndex
        if (item.mediaId != selection.mediaId || index !in 0 until player.mediaItemCount) return
        val metadata = item.mediaMetadata.buildUpon()
            .setArtworkUri(null)
            .setArtworkData(currentArtworkData, androidx.media3.common.MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
        if (metadata != item.mediaMetadata) player.replaceMediaItem(index, item.buildUpon().setMediaMetadata(metadata).build())
    }

    private fun publishTrackMetadata() {
        val item = player.currentMediaItem ?: return
        val index = player.currentMediaItemIndex
        if (index !in 0 until player.mediaItemCount || item.mediaId.isNotEmpty() && item.mediaId != selection.mediaId) return
        val metadata = item.mediaMetadata.buildUpon().setTitle(selection.title).setArtist(selection.artist).build()
        if (item.mediaId != selection.mediaId || metadata != item.mediaMetadata) {
            player.replaceMediaItem(index, item.buildUpon().setMediaId(selection.mediaId).setMediaMetadata(metadata).build())
        }
    }

    internal fun updateSelectedMetadata(song: SongItem) {
        val current = selectedSong?.takeIf(song::sameTrackAs) ?: return
        selection.select(current.withRecoveredMetadata(song.artist, song.artistId, song.title))
        publishTrackMetadata()
    }

    fun setSongMetadataForSong(song: SongItem) {
        if (selectedSong?.sameTrackAs(song) != true && originalSourceUri != song.contentUri &&
            !(originalSourceUri?.scheme == "innertube" && originalSourceUri?.host == song.videoId)) return
        selection.select(song)
        publishTrackMetadata()
        refreshArtwork(song)
    }

    fun set8DEnabled(enabled: Boolean) {
        is8DEnabled = enabled
        applyLiveDsp()
    }

    fun setBassEnabled(enabled: Boolean) = submitEffects { it.copy(bassEnabled = enabled) }

    fun setBassBoost(boostDb: Int) { executeEffects { applyBassBoostNow(boostDb) } }

    private fun applyBassBoostNow(boostDb: Int) {
        try {
            equalizerEffect?.let { eq ->
                val minLevel = eq.bandLevelRange[0].toInt()
                val maxLevel = eq.bandLevelRange[1].toInt()
                eq.setBandLevel(0, (boostDb * 100).coerceIn(minLevel, maxLevel).toShort())
                if (eq.numberOfBands > 1) eq.setBandLevel(1, (boostDb * 45).coerceIn(minLevel, maxLevel).toShort())
            }
            bassBoostEffect?.setStrength(((boostDb.coerceAtLeast(0) / 15f).pow(1.3f) * 1000).roundToInt().coerceIn(0, 1000).toShort())
        } catch (error: Exception) { Log.w(TAG, "Bass update failed", error) }
    }

    fun setReverbEnabled(enabled: Boolean) = submitEffects { it.copy(reverbEnabled = enabled) }

    fun setReverbPreset(preset: Short) { executeEffects { applyReverbPresetNow(preset) } }

    private fun applyReverbPresetNow(preset: Short) {
        try {
            reverbEffect?.let { effect ->
                when (preset.toInt()) {
                    0 -> { // None
                        effect.decayTime = 100
                        effect.reverbLevel = -9000
                    }
                    1 -> { // Small Room
                        effect.roomLevel = -1500
                        effect.roomHFLevel = -100
                        effect.decayTime = 4000
                        effect.decayHFRatio = 1200
                        effect.reflectionsLevel = 0
                        effect.reflectionsDelay = 50
                        effect.reverbLevel = 500
                        effect.reverbDelay = 40
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    2 -> { // Medium Room
                        effect.roomLevel = -1500
                        effect.roomHFLevel = 0
                        effect.decayTime = 6000
                        effect.decayHFRatio = 1400
                        effect.reflectionsLevel = 200
                        effect.reflectionsDelay = 80
                        effect.reverbLevel = 700
                        effect.reverbDelay = 60
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    3 -> { // Large Room
                        effect.roomLevel = -1500
                        effect.roomHFLevel = 0
                        effect.decayTime = 8000
                        effect.decayHFRatio = 1600
                        effect.reflectionsLevel = 400
                        effect.reflectionsDelay = 120
                        effect.reverbLevel = 900
                        effect.reverbDelay = 80
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    4 -> { // Medium Hall
                        effect.roomLevel = -1500
                        effect.roomHFLevel = 0
                        effect.decayTime = 12000
                        effect.decayHFRatio = 1800
                        effect.reflectionsLevel = 600
                        effect.reflectionsDelay = 160
                        effect.reverbLevel = 1100
                        effect.reverbDelay = 100
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    5 -> { // Large Hall
                        effect.roomLevel = -1500
                        effect.roomHFLevel = 0
                        effect.decayTime = 16000
                        effect.decayHFRatio = 1900
                        effect.reflectionsLevel = 800
                        effect.reflectionsDelay = 220
                        effect.reverbLevel = 1300
                        effect.reverbDelay = 100
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    6 -> { // Plate / Massive Echo
                        effect.roomLevel = -1500
                        effect.roomHFLevel = 0
                        effect.decayTime = 20000
                        effect.decayHFRatio = 2000
                        effect.reflectionsLevel = 1000
                        effect.reflectionsDelay = 300
                        effect.reverbLevel = 1600
                        effect.reverbDelay = 100
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    else -> {}
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Reverb preset update failed: ${e.message}")
        }
    }

    fun setEqualizerEnabled(enabled: Boolean) = submitEffects { it.copy(eqEnabled = enabled) }

    fun setEqBandGain(bandIndex: Int, gainDb: Int) {
        val bassEnabled = viewModel?.isBassEnabled?.value == true
        executeEffects { applyEqBandNow(bandIndex, gainDb, bassEnabled) }
    }

    private fun applyEqBandNow(index: Int, gainDb: Int, bassEnabled: Boolean) {
        if (index < 2 && bassEnabled) return
        try { equalizerEffect?.let { eq ->
            if (index in 0 until eq.numberOfBands) {
                eq.setBandLevel(index.toShort(), (gainDb * 100).coerceIn(eq.bandLevelRange[0].toInt(), eq.bandLevelRange[1].toInt()).toShort())
            }
        } } catch (error: Exception) { Log.w(TAG, "Equalizer update failed", error) }
    }

    fun setLoudnessEnabled(enabled: Boolean) = submitEffects { it.copy(loudnessEnabled = enabled) }

    fun setLoudnessGain(gainDb: Int) {
        executeEffects { try { loudnessEnhancer?.setTargetGain(gainDb * 1000) } catch (_: Exception) {} }
    }

    fun setBalance(balanceValue: Float) {
        val balance = if (UsbDacManager.bypass) 0f else balanceValue / 50f
        updateProcessor(mainProcessor, player) { it.setBalance(balance) }
        nextProcessor?.let { processor -> nextPlayer?.let { incoming ->
            updateProcessor(processor, incoming) { it.setBalance(balance) }
        } }
    }

    fun setDspConfig(config: DspConfig) {
        if (serviceDestroyed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { setDspConfig(config) }
            return
        }
        val safe = config.sanitized()
        if (safe == dspConfig) return
        val replayChanged = dspConfig.replayGain != safe.replayGain
        dspConfig = safe
        if (replayChanged) updateBaseVolume()
        applyLiveDsp()
    }

    private fun effectiveDsp(): DspConfig = when {
        UsbDacManager.bypass -> DspConfig()
        is8DEnabled -> dspConfig.copy(realtime8D = dspConfig.realtime8D.copy(enabled = true))
        else -> dspConfig
    }

    fun setDspMeterEnabled(enabled: Boolean) {
        if (serviceDestroyed || dspMeterEnabled == enabled) return
        dspMeterEnabled = enabled
        applyLiveDsp()
    }

    fun dspPeaks(): Pair<Float, Float> = mainDspProcessor.meter.peaks()

    private fun applyLiveDsp() {
        val safe = effectiveDsp()
        val gain = if (!UsbDacManager.bypass && safe.replayGain.mode != ReplayGainMode.OFF) replayTrackGain else 0f
        updateDspProcessor(mainDspProcessor, player, safe.copy(trackGainDb = gain))
        nextDspProcessor?.let { processor -> nextPlayer?.let { incoming ->
            updateDspProcessor(processor, incoming, safe)
        } }
    }

    private fun updateDspProcessor(processor: FloatDspChainProcessor, target: ExoPlayer, config: DspConfig) {
        val wasActive = processor.processingRequested || processor.meter.enabled
        processor.meter.enabled = processor === mainDspProcessor && dspMeterEnabled && !UsbDacManager.bypass
        processor.setConfig(config)
        if (wasActive != (processor.processingRequested || processor.meter.enabled) && target.currentMediaItem != null) {
            processor.reconfiguration.request(target)
        }
    }

    private fun updateProcessor(processor: StereoBalanceProcessor, target: ExoPlayer, update: (StereoBalanceProcessor) -> Unit) {
        val wasActive = processor.processingRequested
        update(processor)
        if (wasActive != processor.processingRequested && target.currentMediaItem != null) {
            // A seek flushes the sink and rebuilds the active processor list, preserving play intent.
            target.seekTo(target.currentPosition)
        }
    }

    private fun initializeHapticManager() {
        viewModel?.let { vm ->
            if (vm.hapticManager == null) vm.hapticManager = com.lumen.audio.util.PlayerHapticManager(applicationContext)
        }
    }

    private fun refreshHapticsProcessing() {
        val enabled = !UsbDacManager.bypass && viewModel?.hapticManager?.isHapticsEnabled == true
        updateProcessor(mainProcessor, player) { it.setHapticsEnabled(enabled) }
        nextProcessor?.let { processor -> nextPlayer?.let { incoming ->
            updateProcessor(processor, incoming) { it.setHapticsEnabled(enabled) }
        } }
    }

    fun setPlaybackSpeed(speed: Float, matchPitch: Boolean) {
        if (crossmixDirector.isTransitioning) crossmixDirector.onUserSeek()
        if (isCastSessionActive) CastManager.setPlaybackSpeed(speed)
        player.playbackParameters = if (UsbDacManager.bypass) PlaybackParameters.DEFAULT else PlaybackParameters(speed, if (matchPitch) 1.0f else speed)
        nextPlayer?.let { it.playbackParameters = player.playbackParameters.withSpeed(
            CrossfadePolicy.incomingSpeed(player.playbackParameters.speed, mixPlan.takeIf { isCrossfading })) }
    }

    fun isPlaying(): Boolean = activeMediaPlayer.isPlaying
    fun getActivePlaybackPositionMs(): Long = if (isCastSessionActive && !castTrackLoaded) castPositionMs
        else activeMediaPlayer.currentPosition.coerceAtLeast(0L)
    fun getActivePlaybackDurationMs(): Long = activeMediaPlayer.duration.coerceAtLeast(0L)
    fun getCurrentSourceUri(): Uri? = originalSourceUri ?: currentSourceUri

    private fun loadAudioInternal(uri: Uri, source: ResolvedStream? = null) {
        currentSourceUri = uri
        currentSourceCacheKey = source?.cacheKey
        currentSourceBitrateBps = source?.bitrateBps
        currentSourceContentLengthBytes = source?.contentLengthBytes
        StreamingDiagnostics.onTrackStarted(
            isOnline = uri.isRemotePlaybackUri(),
            label = HiFiStreams.providerFor(uri.toString()) ?: if (source?.youtubeVideoId != null) "YouTube Music" else "Network stream"
        )
        recoveryNeeded = false
        try {
            player.playWhenReady = false
            val mediaItem = buildMediaItem(uri, source?.youtubeVideoId)
            // Carry time, never byte offsets, across different encodings. Consume each seek once.
            val startMs = pendingSeekPos
            if (startMs >= 0L) {
                pendingSeekPos = -1L
                try {
                    player.setMediaItem(mediaItem, startMs)
                } catch (error: Exception) {
                    pendingSeekPos = startMs
                    throw error
                }
            } else player.setMediaItem(mediaItem)
            updateBaseVolume()
            player.prepare()
            if (playbackRequest.playWhenReady) {
                if (requestAudioFocus()) {
                    focusVolume = 1f
                    applyCurrentBaseVolume()
                    player.play()
                    isPausedByFocusLoss = false
                } else {
                    playbackRequest.setPlaybackIntent(false)
                    viewModel?.setIsPlaying(false)
                }
            }
            val vm = viewModel
            val live = selectedSong
            if (vm != null && live != null && vm.currentSong.value?.sameTrackAs(live) != true) {
                vm.adoptServiceSelection(this)
            }
            preloadNextSongIntoQueue()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e(TAG, "Failed to load audio", error)
            if (uri.isRemotePlaybackUri()) handleStreamPlaybackFailure()
            else recoverSource(retryable = false)
        }
    }

    fun requestQualityUpgrade() = scheduleQualityUpgrade(force = true)

    private fun scheduleQualityUpgrade(force: Boolean = false) {
        val song = selectedSong ?: return
        val videoId = song.videoId?.takeIf { it.isNotBlank() } ?: return
        if (!force && qualityUpgradeVideoId == videoId) return
        val format = player.audioFormat
        val mime = format?.sampleMimeType.orEmpty()
        val formatTag = when {
            mime.contains("flac", true) -> "FLAC"
            format?.sampleRate?.let { it > 48_000 } == true -> "HI-RES"
            else -> mime
        }
        if (force) {
            QualityUpgradeManager.askByHand(
                videoId, song.title, song.artist, song.duration.takeIf { it > 0L }?.div(1000L),
                formatTag, currentSourceUri?.toString()
            )
        } else if (!QualityUpgradeManager.settledForLess(
                videoId, song.title, song.artist, song.duration.takeIf { it > 0L }?.div(1000L),
                formatTag, currentSourceUri?.toString()
            )) return

        qualityUpgradeVideoId = videoId
        qualityUpgradeJob?.cancel()
        val generation = playbackRequest.generation
        qualityUpgradeJob = serviceScope.launch {
            val candidate = QualityUpgradeManager.lookAgain(
                videoId, song.duration.takeIf { it > 0L }?.div(1000L), applicationContext
            ) ?: return@launch
            if (!playbackRequest.isCurrent(generation) || selectedSong?.sameTrackAs(song) != true) return@launch
            val playable = probeUpgradeCandidate(candidate.url)
            currentCoroutineContext().ensureActive()
            if (!playbackRequest.isCurrent(generation) || selectedSong?.sameTrackAs(song) != true) return@launch
            if (!playable) {
                QualityUpgradeUiState.notifyUpgradeFailed("The lossless stream did not pass its playback check")
                QualityUpgradeManager.refuseUpgrades(videoId)
                return@launch
            }
            applyQualityUpgrade(candidate, song)
        }
    }

    private suspend fun probeUpgradeCandidate(url: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val request = okhttp3.Request.Builder().url(url).get().header("Range", "bytes=0-0").build()
            com.lumen.audio.data.innertube.SharedHttpClients.streaming.newCall(request).execute().use { response ->
                val type = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
                response.code in 200..206 && (type.isNullOrBlank() || type.startsWith("audio/") ||
                    type == "application/octet-stream")
            }
        }.getOrDefault(false)
    }

    private fun applyQualityUpgrade(candidate: QualityUpgradeManager.UpgradeCandidate, song: SongItem) {
        val index = player.currentMediaItemIndex
        val originalItem = player.currentMediaItem ?: return
        val uri = candidate.url.toUri()
        val snapshot = QualityUpgradeRollback(
            videoId = candidate.videoId,
            queueIndex = index,
            originalItem = originalItem,
            originalSourceUri = currentSourceUri,
            originalCacheKey = currentSourceCacheKey,
            originalBitrateBps = currentSourceBitrateBps,
            originalContentLengthBytes = currentSourceContentLengthBytes,
            positionMs = player.currentPosition.coerceAtLeast(0L),
            wasPlaying = player.playWhenReady,
            upgradeUri = uri,
            formatTag = candidate.formatTag,
            providerName = candidate.providerName
        )
        val upgradedItem = buildMediaItem(
            uri, song, cacheKey = null, queueIndex = originalItem.localConfiguration?.tag as? Int,
            fromYouTube = true, bitrateBps = candidate.bitrateBps,
            contentLengthBytes = candidate.contentLengthBytes, youtubeVideoId = candidate.videoId
        )
        qualityUpgradeRollback = snapshot
        currentSourceUri = uri
        currentSourceCacheKey = null
        currentSourceBitrateBps = candidate.bitrateBps
        currentSourceContentLengthBytes = candidate.contentLengthBytes
        StreamingDiagnostics.onTrackStarted(isOnline = true, label = candidate.providerName)
        try {
            player.replaceMediaItem(index, upgradedItem)
            player.seekTo(index, snapshot.positionMs)
            player.prepare()
            player.playWhenReady = snapshot.wasPlaying
        } catch (error: Exception) {
            Log.w(TAG, "Lossless stream swap failed before playback", error)
            restoreOriginalAfterUpgradeFailure()
        }
    }

    private fun publishQualityUpgradeIfReady() {
        val snapshot = qualityUpgradeRollback ?: return
        if (snapshot.completionPublished || currentSourceUri != snapshot.upgradeUri ||
            player.playbackState != Player.STATE_READY) return
        snapshot.completionPublished = true
        QualityUpgradeUiState.notifyUpgradeCompleted(snapshot.formatTag, snapshot.providerName)
    }

    private fun restoreOriginalAfterUpgradeFailure(): Boolean {
        val snapshot = qualityUpgradeRollback ?: return false
        if (currentSourceUri != snapshot.upgradeUri ||
            player.currentMediaItem?.mediaId != snapshot.originalItem.mediaId ||
            player.currentMediaItemIndex != snapshot.queueIndex ||
            snapshot.queueIndex !in 0 until player.mediaItemCount) return false
        HiFiStreams.rejectIfResolved(snapshot.upgradeUri.toString())
        val resumeMs = pendingSeekPos.takeIf { it >= 0L }
            ?: player.currentPosition.takeIf { it > 0L || snapshot.completionPublished }
            ?: snapshot.positionMs
        val resumePlaying = playbackRequest.playWhenReady
        qualityUpgradeRollback = null
        currentSourceUri = snapshot.originalSourceUri
        currentSourceCacheKey = snapshot.originalCacheKey
        currentSourceBitrateBps = snapshot.originalBitrateBps
        currentSourceContentLengthBytes = snapshot.originalContentLengthBytes
        StreamingDiagnostics.onTrackStarted(
            isOnline = snapshot.originalSourceUri.isRemotePlaybackUri(),
            label = "Restored original stream"
        )
        try {
            player.playWhenReady = false
            player.replaceMediaItem(snapshot.queueIndex, snapshot.originalItem)
            player.seekTo(snapshot.queueIndex, resumeMs)
            pendingSeekPos = -1L
            player.prepare()
            player.playWhenReady = resumePlaying
            if (resumePlaying && player.playbackState == Player.STATE_READY) player.play()
            QualityUpgradeUiState.notifyUpgradeFailed("Lossless CDN failed. Restored the original stream.")
            QualityUpgradeManager.refuseUpgrades(snapshot.videoId)
            return true
        } catch (restoreError: Exception) {
            Log.e(TAG, "Unable to restore original stream after quality upgrade failure", restoreError)
            return false
        }
    }

    /** Fence both submission and execution because callbacks can outlive service teardown. */
    private fun executeEffects(action: () -> Unit) {
        if (serviceDestroyed) return
        try {
            effectsExecutor.execute {
                synchronized(effectsLock) {
                    if (!serviceDestroyed) action()
                }
            }
        } catch (rejected: RejectedExecutionException) {
            if (!serviceDestroyed && !effectsExecutor.isShutdown) throw rejected
        }
    }

    private fun postEffectsCallback(delayMillis: Long = 0L, action: () -> Unit) {
        if (serviceDestroyed) return
        handler.postDelayed({ if (!serviceDestroyed) action() }, delayMillis)
    }

    private fun initializeAudioEffectsSafe() {
        if (serviceDestroyed) return
        initializeHapticManager()
        refreshHapticsProcessing()
        applyEffectsFromViewModelAsync()
    }

    private data class EffectsSettings(
        val eqEnabled: Boolean, val bassEnabled: Boolean, val loudnessEnabled: Boolean, val reverbEnabled: Boolean,
        val bands: List<Int>, val bass: Int, val loudness: Int, val reverb: Short
    )

    private fun effectsSettings(): EffectsSettings? = viewModel?.let { vm ->
        EffectsSettings(vm.isEqualizerEnabled.value, vm.isBassEnabled.value, vm.isLoudnessEnabled.value, vm.isReverbEnabled.value,
            listOf(vm.eqBand1.value, vm.eqBand2.value, vm.eqBand3.value, vm.eqBand4.value, vm.eqBand5.value),
            vm.bassBoost.value, vm.loudnessGain.value, vm.reverbPreset.value)
    }

    fun applyEffectsFromViewModelAsync() = submitEffects { it }

    private fun submitEffects(update: (EffectsSettings) -> EffectsSettings) {
        if (serviceDestroyed) return
        if (UsbDacManager.bypass) return
        val settings = effectsSettings()?.let(update) ?: return
        val sessionId = player.audioSessionId
        val revision = ++effectsRevision
        executeEffects {
            if (revision != effectsRevision) return@executeEffects
            if (sessionId != C.AUDIO_SESSION_ID_UNSET) {
                if (sessionId != lastEffectsSessionId) { releaseAudioEffects(); lastEffectsSessionId = sessionId }
                fun <T> create(factory: () -> T): T? = try { factory() } catch (error: Exception) {
                    Log.w(TAG, "Native effect unavailable", error); null
                }
                if (settings.eqEnabled || settings.bassEnabled) {
                    if (equalizerEffect == null) equalizerEffect = create { Equalizer(0, sessionId) }
                    try { equalizerEffect?.enabled = true } catch (_: Exception) {}
                } else { runCatching { equalizerEffect?.release() }; equalizerEffect = null }
                if (settings.bassEnabled) {
                    if (bassBoostEffect == null) bassBoostEffect = create { BassBoost(0, sessionId) }
                    try { bassBoostEffect?.enabled = true } catch (_: Exception) {}
                } else { runCatching { bassBoostEffect?.release() }; bassBoostEffect = null }
                settings.bands.forEachIndexed { index, gain -> applyEqBandNow(index, if (settings.eqEnabled) gain else 0, settings.bassEnabled) }
                if (settings.bassEnabled) applyBassBoostNow(settings.bass)
                if (settings.loudnessEnabled || settings.eqEnabled) {
                    if (loudnessEnhancer == null) loudnessEnhancer = create { LoudnessEnhancer(sessionId) }
                    try {
                        loudnessEnhancer?.setTargetGain(if (settings.loudnessEnabled) settings.loudness * 1000 else 600)
                        loudnessEnhancer?.enabled = true
                    } catch (_: Exception) {}
                } else { runCatching { loudnessEnhancer?.release() }; loudnessEnhancer = null }
                if (settings.reverbEnabled) {
                    if (reverbEffect == null) reverbEffect = create { EnvironmentalReverb(0, sessionId) }
                    try { reverbEffect?.enabled = true } catch (_: Exception) {}
                    applyReverbPresetNow(settings.reverb)
                } else { runCatching { reverbEffect?.release() }; reverbEffect = null }
            }
            val reverbId = reverbEffect?.id ?: 0
            postEffectsCallback {
                if (revision != effectsRevision) return@postEffectsCallback
                player.setAuxEffectInfo(androidx.media3.common.AuxEffectInfo(reverbId, if (reverbId == 0) 0f else 1f))
                viewModel?.let { vm ->
                    setBalance(vm.balance.value)
                    setPlaybackSpeed(vm.playbackSpeed.value, vm.isPitchMatched.value)
                }
            }
        }
    }

    private fun releaseAudioEffects() {
        runCatching { equalizerEffect?.release() }; equalizerEffect = null
        runCatching { bassBoostEffect?.release() }; bassBoostEffect = null
        runCatching { loudnessEnhancer?.release() }; loudnessEnhancer = null
        runCatching { reverbEffect?.release() }; reverbEffect = null
        lastEffectsSessionId = -1
    }

    private fun releaseHapticManager() {
        viewModel?.let { vm ->
            vm.hapticManager?.release()
            vm.hapticManager = null
        }
    }

    private fun setupProgressTracking() {
        progressUpdateRunnable = object : Runnable {
            override fun run() {
                if (serviceDestroyed || !player.isPlaying || player.playbackState != Player.STATE_READY) return
                val pos = player.currentPosition
                val dur = player.duration
                nextPreparationAllowed.value = canPrepareNext()
                if (evaluateSponsorBlock(pos, dur)) {
                    updateProgressTracking()
                    return
                }
                val now = SystemClock.elapsedRealtime()
                if (nextTarget?.let(::queueIndex) == -1) refreshNativeQueue()
                viewModel?.setCurrentPosition(pos.toInt())
                if (dur > 0) viewModel?.setDuration(dur.toInt())
                telemetryManager.updateProgress(pos, dur)
                if (now - lastPositionSaveMs >= 20_000L) persistPosition()
                if (widgetProgressGate.shouldCheck(LumenWidgetProvider.hasWidgets(this@AudioPlaybackService), now)) {
                    updateWidgetProgress(pos, dur)
                }
                if (dur > 0 && !manualTransition && !isCrossfading && crossmixMode == CrossmixMode.CROSSMIX) {
                    crossmixDirector.schedule()
                } else if (dur > 0 && !manualTransition && !isCrossfading && overlapEnabled) {
                    val plan = updateMixPlan(pos, dur)
                    if (plan != null) {
                        if (!plan.blocked && plan.fadeMs > 0 && pos >= plan.transitionStartMs) startCrossfadeOut(plan, plan.fadeMs)
                    } else if (autoMix == null && pos > 5_000L && pos > dur / 2) {
                        val window = CrossfadePolicy.automaticWindowMs(crossfadeDurationMs.toLong(), dur)
                        if (dur - pos <= window) startCrossfadeOut(null, window)
                    }
                }
                if (stablePlaybackSinceMs > 0 && now - stablePlaybackSinceMs >= 30_000L) {
                    playbackRequest.resetRecoveryBudget()
                    playbackFailurePolicy.onPlaybackReady()
                }
                handler.postDelayed(this, 250L)
            }
        }
        updateProgressTracking()
    }

    private fun updateProgressTracking() {
        if (!::progressUpdateRunnable.isInitialized) return
        handler.removeCallbacks(progressUpdateRunnable)
        if (!serviceDestroyed && player.isPlaying && player.playbackState == Player.STATE_READY) handler.post(progressUpdateRunnable)
    }

    private fun persistPosition() {
        if (!::player.isInitialized) return
        val item = player.currentMediaItem ?: return
        val selectedId = viewModel?.currentSong?.value?.id?.toString()
        if (selectedId != null && item.mediaId != selectedId) return
        val position = pendingSeekPos.takeIf { it >= 0 } ?: player.currentPosition
        if (item.mediaId != lastPersistedSongId || position != lastPersistedPosition) {
            PlaybackStateManager.savePosition(applicationContext, position)
            lastPersistedSongId = item.mediaId
            lastPersistedPosition = position
        }
        lastPositionSaveMs = SystemClock.elapsedRealtime()
    }

    private fun updateWidgetProgress(pos: Long, dur: Long) {
        if (!LumenWidgetProvider.hasWidgets(this)) return
        val lyrics = viewModel?.syncedLyrics?.value
        val index = currentLyricIndex(lyrics?.size ?: 0, pos) { lyrics!![it].startTimeMs }
        if (!widgetProgressGate.contentChanged(pos, dur, index)) return
        val text = lyrics?.getOrNull(index)?.content ?: "..."
        LumenWidgetProvider.updateAllWidgetsPartial(this, pos.toInt(), dur.toInt(), text)
    }

    fun updateWidgetState(isPlaying: Boolean) {
        val song = selectedSong
        val pos = player.currentPosition.toInt()
        val dur = player.duration.toInt()
        LumenWidgetProvider.rememberPlaybackState(song, isPlaying, pos, dur)
        if (!LumenWidgetProvider.hasWidgets(this)) return
        val lyrics = viewModel?.takeIf { song != null && it.currentSong.value?.sameTrackAs(song) == true }?.syncedLyrics?.value
        val index = currentLyricIndex(lyrics?.size ?: 0, pos.toLong()) { lyrics!![it].startTimeMs }
        widgetProgressGate.contentChanged(pos.toLong(), dur.toLong(), index)
        LumenWidgetProvider.updateAllWidgets(this, song, isPlaying, pos, dur, lyrics?.getOrNull(index)?.content ?: "...")
    }

    private fun setupMediaSession() {
        createNotificationChannel()
        val intent = Intent(this, com.lumen.audio.MainActivity::class.java)
        val pendingIntent = android.app.PendingIntent.getActivity(
            this, 0, intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )

        // Force standard commands to be available so buttons show in System UI
        val forwardingPlayer = sessionPlayer(player)
        val session = MediaSession.Builder(this, forwardingPlayer)
            .setId(TAG)
            .setCallback(mediaSessionCallback)
            .setSessionActivity(pendingIntent)
            .build()
            
        mediaSession = session
        addSession(session)

        setMediaNotificationProvider(CustomMediaNotificationProvider(this))
        updateMediaSessionCustomLayout()
    }

    private fun sessionPlayer(delegate: Player): Player = object : ForwardingPlayer(delegate) {
        override fun getPlayWhenReady(): Boolean = playbackRequest.playWhenReady
        override fun play() { this@AudioPlaybackService.play() }
        override fun pause() { this@AudioPlaybackService.pause() }
        override fun stop() { this@AudioPlaybackService.stop() }
        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (playWhenReady) this@AudioPlaybackService.play() else this@AudioPlaybackService.pause()
        }

        override fun getAvailableCommands(): Player.Commands {
            return super.getAvailableCommands().buildUpon()
                .add(COMMAND_SEEK_TO_NEXT)
                .add(COMMAND_SEEK_TO_PREVIOUS)
                .add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .add(COMMAND_SET_SHUFFLE_MODE)
                .build()
        }

        override fun isCommandAvailable(command: Int): Boolean {
            return when (command) {
                COMMAND_SEEK_TO_NEXT,
                COMMAND_SEEK_TO_PREVIOUS,
                COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                COMMAND_SET_SHUFFLE_MODE -> true
                else -> super.isCommandAvailable(command)
            }
        }

        override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
            this@AudioPlaybackService.setShuffleModeEnabled(shuffleModeEnabled)
            viewModel?.let { vm ->
                if (vm.isShuffleEnabled.value != shuffleModeEnabled) {
                    vm.setShuffleEnabled(shuffleModeEnabled)
                }
            }
        }

        override fun seekToNext() { playNext() }
        override fun seekToPrevious() { playPrevious() }
        override fun seekToNextMediaItem() {
            val vm = viewModel ?: return
            val index = vm.getNextSongIndex()
            val song = vm.songList.value.getOrNull(index)
            if (song != null && tryAdvanceToQueueIndex(index, song)) return
            vm.playNextSong(force = true)
        }
        override fun seekToPreviousMediaItem() { playPrevious() }
        override fun seekTo(positionMs: Long) { seekToPosition(positionMs) }
        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            if (mediaItemIndex == delegate.currentMediaItemIndex && positionMs != C.TIME_UNSET) seekToPosition(positionMs)
            else super.seekTo(mediaItemIndex, positionMs)
        }
    }

    private enum class NotificationPlaybackMode {
        SHUFFLE,
        LOOP_ONE,
        LOOP_ALL
    }

    private fun currentNotificationPlaybackMode(vm: PlayerSharedViewModel?): NotificationPlaybackMode {
        val repeatMode = vm?.repeatMode?.value ?: PlayerSharedViewModel.REPEAT_OFF
        val shuffleEnabled = vm?.isShuffleEnabled?.value == true
        return when {
            shuffleEnabled -> NotificationPlaybackMode.SHUFFLE
            repeatMode == PlayerSharedViewModel.REPEAT_ONE -> NotificationPlaybackMode.LOOP_ONE
            repeatMode == PlayerSharedViewModel.REPEAT_ALL -> NotificationPlaybackMode.LOOP_ALL
            else -> NotificationPlaybackMode.SHUFFLE
        }
    }

    private fun notificationPlaybackModeIcon(mode: NotificationPlaybackMode): Int {
        return when (mode) {
            NotificationPlaybackMode.SHUFFLE -> R.drawable.ic_shuffle_noti
            NotificationPlaybackMode.LOOP_ONE -> R.drawable.ic_repeat_one_noti
            NotificationPlaybackMode.LOOP_ALL -> R.drawable.ic_repeat_noti
        }
    }

    private fun cycleNotificationPlaybackMode() {
        val vm = viewModel ?: return
        val repeatMode = vm.repeatMode.value
        val shuffleEnabled = vm.isShuffleEnabled.value
        when {
            !shuffleEnabled && repeatMode == PlayerSharedViewModel.REPEAT_OFF -> {
                vm.setRepeatMode(PlayerSharedViewModel.REPEAT_OFF)
                vm.setShuffleEnabled(true)
            }
            shuffleEnabled -> {
                vm.setShuffleEnabled(false)
                vm.setRepeatMode(PlayerSharedViewModel.REPEAT_ONE)
            }
            repeatMode == PlayerSharedViewModel.REPEAT_ONE -> {
                vm.setShuffleEnabled(false)
                vm.setRepeatMode(PlayerSharedViewModel.REPEAT_ALL)
            }
            else -> {
                vm.setShuffleEnabled(false)
                vm.setRepeatMode(PlayerSharedViewModel.REPEAT_OFF)
            }
        }
        updateMediaSessionCustomLayout()
        updateWidgetState(player.isPlaying)
    }

    fun updateMediaSessionCustomLayout() {
        val session = mediaSession ?: return
        val vm = viewModel

        val mode = currentNotificationPlaybackMode(vm)
        val modeButton = CommandButton.Builder()
            .setDisplayName("Playback Mode")
            .setSessionCommand(CMD_CYCLE_PLAYBACK_MODE)
            .setIconResId(notificationPlaybackModeIcon(mode))
            .setEnabled(true)
            .build()
            
        val favIcon = if (vm?.isCurrentSongFavorite?.value == true) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        val favButton = CommandButton.Builder()
            .setDisplayName("Favorite")
            .setSessionCommand(CMD_TOGGLE_FAV)
            .setIconResId(favIcon)
            .setEnabled(true)
            .build()
            
        session.setCustomLayout(listOf(modeButton, favButton))
    }

    private val mediaSessionCallback = object : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .add(Player.COMMAND_PLAY_PAUSE)
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .build()

            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(CMD_TOGGLE_LOOP)
                .add(CMD_CYCLE_PLAYBACK_MODE)
                .add(CMD_TOGGLE_FAV)
                .build()

            return MediaSession.ConnectionResult.accept(sessionCommands, playerCommands)
        }

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_TOGGLE_LOOP -> {
                    viewModel?.toggleLoopMode()
                    updateWidgetState(player.isPlaying)
                }
                ACTION_CYCLE_PLAYBACK_MODE -> {
                    cycleNotificationPlaybackMode()
                }
                ACTION_TOGGLE_FAV -> viewModel?.toggleFavorite()
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private fun getActionIntent(action: String, requestCode: Int): android.app.PendingIntent {
        val intent = Intent(this, AudioPlaybackService::class.java).apply { this.action = action }
        return android.app.PendingIntent.getService(
            this, requestCode, intent, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = android.app.NotificationChannel(
                "audio_playback_channel", "Audio Playback", android.app.NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Shows currently playing audio"
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                enableVibration(false)
                setSound(null, null)
            }
            val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            manager.createNotificationChannel(channel)
        }
    }




    private fun requestAudioFocus(): Boolean {
        if (!audioFocusEnabled) return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val playbackAttrs = LegacyAudioAttributes.Builder()
                .setUsage(LegacyAudioAttributes.USAGE_MEDIA)
                .setContentType(LegacyAudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(playbackAttrs)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
            audioManager?.requestAudioFocus(audioFocusRequest!!) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager?.requestAudioFocus(audioFocusChangeListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager?.abandonAudioFocus(audioFocusChangeListener)
        }
    }

    private fun cancelCrossfade() {
        crossfadeJob?.cancel()
        crossfadeJob = null
        fadeProgress = 0f
        AutoMixUiState.mixing.value = false
        mainFilter.open()
        nextFilter?.open()
        nextPlayer?.let { incoming ->
            incoming.volume = 0f
            if (incoming.playWhenReady) {
                incoming.pause()
                incoming.seekTo(mixPlan?.incomingCueMs ?: 0L)
            }
        }
        applyCurrentBaseVolume()
    }

    private fun ExoPlayer.fadeDeckState() = FadeDeckState(
        ready = playbackState == Player.STATE_READY,
        playing = isPlaying,
        ended = playbackState == Player.STATE_ENDED,
        failed = playerError != null,
        positionMs = currentPosition,
        durationMs = duration,
        bufferedMs = totalBufferedDuration,
    )

    private fun startPendingTransition() {
        if (isCrossfading || nextPlayer == null || !playbackRequest.playWhenReady || !overlapEnabled) return
        val plan = updateMixPlan(player.currentPosition, player.duration)
        val duration = plan?.fadeMs ?: crossfadeDurationMs.toLong().takeIf { it > 0 }
            ?: if (manualTransition && crossmixMode == CrossmixMode.CROSSMIX) 750L else 0L
        startCrossfadeOut(plan, duration)
    }

    private fun startCrossfadeOut(plan: AutoMixPlan?, durationMs: Long) {
        val incoming = nextPlayer ?: return
        val target = nextTarget ?: return
        if (isCrossfading || durationMs <= 0L || !playbackRequest.playWhenReady || queueIndex(target) < 0) return
        val outgoing = player
        val generation = preparationGeneration
        incoming.volume = 0f
        incoming.playbackParameters = outgoing.playbackParameters.withSpeed(
            CrossfadePolicy.incomingSpeed(outgoing.playbackParameters.speed, plan))
        AutoMixUiState.mixing.value = true
        crossfadeJob = serviceScope.launch {
            val completed = try {
                val videoId = target.song.videoId
                if (manualTransition && !videoId.isNullOrBlank() && hasAuthenticatedSession() &&
                    (incoming.currentMediaItem?.localConfiguration?.uri).isRemotePlaybackUri()) {
                    val resume = remoteResumePosition(videoId)
                    ensureActive()
                    if (resume != null && (incoming.duration <= 0L || resume < incoming.duration)) incoming.seekTo(resume)
                }
                playCrossfade(durationMs, plan != null, { manualTransition }, { outgoing.fadeDeckState() },
                    { incoming.fadeDeckState() }, incoming::play, { progress ->
                        fadeProgress = progress
                        applyCurrentBaseVolume()
                        CrossfadePolicy.applyFilters(plan, progress, mainFilter, nextFilter)
                    }, SystemClock::elapsedRealtime)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Unable to blend standby", error)
                false
            }
            if (preparationGeneration != generation || nextPlayer !== incoming || nextTarget !== target) return@launch
            if (completed && playbackRequest.playWhenReady && queueIndex(target) >= 0) {
                completeCrossfadeHandoff(incoming, target)
            } else {
                standbyFailed(target)
            }
        }
    }

    private fun completeCrossfadeHandoff(incoming: ExoPlayer, target: QueueTransitionTarget) {
        val vm = viewModel ?: return
        val index = queueIndex(target)
        val manual = manualTransition
        val oldPlayer = player
        oldPlayer.removeListener(mainPlayerListener)
        nextPlayerListener?.let(incoming::removeListener)
        nextPlayerListener = null
        crossfadeJob = null
        player = incoming
        mainProcessor = checkNotNull(nextProcessor)
        mainDspProcessor = checkNotNull(nextDspProcessor)
        mainFilter = checkNotNull(nextFilter).also { it.open() }
        nextPlayer = null
        nextProcessor = null
        nextDspProcessor = null
        nextFilter = null
        incoming.playbackParameters = oldPlayer.playbackParameters
        incoming.shuffleModeEnabled = vm.isShuffleEnabled.value
        releaseDeck(oldPlayer)
        adoptCurrentMediaItem()
        if (manual) vm.commitQueueTransition(index, incoming.currentPosition) else vm.updateSongIndexOnly(index)
        val song = vm.songList.value[index]
        originalSourceUri = song.videoId?.let { "innertube://$it".toUri() } ?: song.contentUri
        AutoMixUiState.mixing.value = false
        fadeProgress = 0f
        vm.setPlaybackReady(true)
        player.addListener(mainPlayerListener)
        publishActivePlayer()
        setSongMetadataForSong(song)
        notifyTelemetryWhenReady()
        initializeAudioEffectsSafe()
        updateAudioDetails()
        updateBaseVolume()
        mainPlayerListener.onIsPlayingChanged(player.isPlaying)
        bindSponsorBlock(player.currentMediaItem)
        preloadNextSongIntoQueue()
    }

    private fun releaseDeck(deck: ExoPlayer) {
        crossmixDecks.remove(deck)
        spatialProcessors.remove(deck)
        if (crossmixProcessors.remove(deck) != null) deck.release()
    }

    private inner class CrossmixHost : CrossmixDirector.Host {
        override val currentPlayer get() = player
        override fun processorFor(player: Player) = crossmixProcessors[player]
        override fun currentIndex() = viewModel?.currentSongIndex?.value ?: C.INDEX_UNSET
        override fun nextIndex() = preparedNextQueueIndex ?: C.INDEX_UNSET
        override fun mediaItemAt(index: Int): MediaItem? {
            if (nextIndex() != index || player.nextMediaItemIndex == C.INDEX_UNSET) return null
            return player.getMediaItemAt(player.nextMediaItemIndex).takeIf {
                it.localConfiguration?.tag == index && it.mediaId == nextTarget?.song?.id?.toString()
            }
        }

        override fun createIncoming(index: Int, positionMs: Long, parameters: PlaybackParameters): ExoPlayer {
            val target = checkNotNull(nextTarget)
            val item = checkNotNull(mediaItemAt(index))
            val balance = createBalanceProcessor().apply {
                setBalance((viewModel?.balance?.value ?: 0f) / 50f)
                setHapticsEnabled(viewModel?.hapticManager?.isHapticsEnabled == true)
            }
            val dsp = FloatDspChainProcessor { UsbDacManager.bypass }.apply { setConfig(effectiveDsp()) }
            val filter = AutoMixFilterProcessor().apply { isDspBypassed = true }
            return buildExoPlayer(balance, dsp, filter, CrossmixTransitionAudioProcessor()).also { deck ->
                crossmixDecks[deck] = CrossmixDeck(target, balance, dsp, filter)
                deck.playbackParameters = parameters
                deck.volume = player.volume
                deck.setMediaItem(item, positionMs)
            }
        }

        override fun promote(incoming: ExoPlayer, outgoing: ExoPlayer) {
            val vm = checkNotNull(viewModel)
            val deck = checkNotNull(crossmixDecks.remove(incoming))
            val index = queueIndex(deck.target)
            val song = vm.songList.value[index]
            outgoing.removeListener(mainPlayerListener)
            val firstQueued = outgoing.currentMediaItemIndex + 1
            if (firstQueued in 1 until outgoing.mediaItemCount) {
                outgoing.removeMediaItems(firstQueued, outgoing.mediaItemCount)
            }
            crossmixOutgoing = outgoing
            player = incoming
            mainProcessor = deck.balance
            mainDspProcessor = deck.dsp
            mainFilter = deck.filter
            incoming.shuffleModeEnabled = vm.isShuffleEnabled.value
            incoming.repeatMode = Player.REPEAT_MODE_OFF
            adoptCurrentMediaItem(autoPlay = true)
            originalSourceUri = song.videoId?.let { "innertube://$it".toUri() } ?: song.contentUri
            vm.updateSongIndexOnly(index)
            vm.setPlaybackReady(true)
            setSongMetadataForSong(song)
            incoming.addListener(mainPlayerListener)
            publishActivePlayer()
            initializeAudioEffectsSafe()
            updateAudioDetails()
            updateBaseVolume()
            notifyTelemetryWhenReady()
            bindSponsorBlock(incoming.currentMediaItem)
            playbackFailurePolicy.onPlaybackReady()
            preloadNextSongIntoQueue()
        }

        override fun release(outgoing: ExoPlayer) {
            if (crossmixOutgoing === outgoing) crossmixOutgoing = null
            if (outgoing !== player) releaseDeck(outgoing)
        }

        override fun discard(incoming: ExoPlayer) {
            if (incoming !== player) releaseDeck(incoming)
        }

        override fun crossmixBlocker(): String? = when {
            serviceDestroyed || !playbackRequest.playWhenReady -> "Playback paused"
            isCastSessionActive -> "Casting to a remote device"
            crossmixMode != CrossmixMode.CROSSMIX -> "Crossmix disabled"
            UsbDacManager.bypass -> "Bit-Perfect mode active"
            activeAtmosTrack -> "Dolby Atmos track"
            viewModel?.sleepAtTrackEnd() == true -> "Sleep timer active"
            viewModel?.repeatMode?.value == PlayerSharedViewModel.REPEAT_ONE -> "Repeat one active"
            manualTransition || isCrossfading || transportTransitions.isFading -> "Another transition is active"
            else -> null
        }

        override fun albumOf(index: Int): String? = viewModel?.songList?.value?.getOrNull(index)
            ?.albumName?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { crossfadeGapless && it.isNotBlank() }

        override suspend fun lyrics(item: MediaItem): String? {
            val song = viewModel?.let { it.songList.value.getOrNull(it.queueIndexOf(item)) }
                ?: selectedSong?.takeIf { it.id.toString() == item.mediaId } ?: return null
            return withTimeoutOrNull(5_000L) {
                val result = CompletableDeferred<String?>()
                LyricsRepository.getInstance(applicationContext).fetchLyrics(
                    song.title, song.artist, song.albumName, song.duration, song.path,
                    object : LyricsRepository.ExtendedLyricsCallback {
                        override fun onLyricsFound(resultValue: LyricsResult) { result.complete(resultValue.syncedLyrics) }
                        override fun onLyricsUpgraded(betterResult: LyricsResult) { result.complete(betterResult.syncedLyrics) }
                        override fun onLyricsNotFound(reason: String) { result.complete(null) }
                        override fun onInstrumental() { result.complete(null) }
                        override fun onSearchStatus(message: String) = Unit
                    }, song.videoId
                )
                result.await()
            }
        }

        override fun baseParameters() = player.playbackParameters
        override fun onMixingChanged(mixing: Boolean) {
            if (mixing) AutoMixUiState.mixing.value = true else AutoMixUiState.resetTransition()
        }
        override fun onStatus(status: String) = Unit
        override fun onVisualTransitionStarting(nextIndex: Int) {
            AutoMixUiState.outgoingSong.value = selectedSong
            AutoMixUiState.incomingSong.value = viewModel?.songList?.value?.getOrNull(nextIndex)
            AutoMixUiState.mixProgress.value = 0f
            AutoMixUiState.mixing.value = true
        }
        override fun settings() = CrossmixSettings(crossmixLength, crossmixTempoMatch, crossmixStyle, crossmixStunts, crossmixAlwaysMix)
        override fun learnedStartLatencyMs() = audioPrefs.getFloat("crossmix_start_latency", 0f)
            .takeIf { it in 20f..250f }?.toDouble()
        override fun onStartLatencyLearned(ms: Double) {
            audioPrefs.edit().putFloat("crossmix_start_latency", ms.toFloat()).apply()
        }
    }

    private inner class TransportHost : TransportTransitions.Host {
        override val player get() = this@AudioPlaybackService.player
        override fun processorFor(player: ExoPlayer) = crossmixProcessors[player]
        override fun targetVolume() = playbackVolume()
        override fun canFade() = !isCastSessionActive && !UsbDacManager.bypass && !activeAtmosTrack &&
            !isCrossfading && !crossmixDirector.isTransitioning && !manualTransition
        override fun beatMsFor(mediaId: String?) = mediaId?.let { crossmixAnalyses.cached(it)?.bpm }
            ?.takeIf { it in 40f..240f }?.let { 60_000.0 / it }
        override fun onPlay(): Boolean {
            if (!requestAudioFocus()) return false
            isPausedByFocusLoss = false
            focusVolume = 1f
            playbackRequest.setPlaybackIntent(true)
            viewModel?.setIsPlaying(true)
            preloadNextSongIntoQueue()
            return true
        }
        override fun onPause() = pauseImmediately()
        override fun onSkip(previous: Boolean): Boolean {
            if (previous) viewModel?.playPreviousSong() else viewModel?.playNextSong(force = true)
            return viewModel != null
        }
    }

    private fun adoptCurrentMediaItem(autoPlay: Boolean = player.playWhenReady) {
        mixPlan = null
        AutoMixUiState.transitionWindow.value = null
        playbackRequest.begin(autoPlay)
        playbackFailurePolicy.onTrackSelected()
        clearQualityUpgrade()
        cancelSelectionWork()
        preparationGeneration += 1
        nextPreparationJob?.cancel()
        nextPreparationJob = null
        nextPreparationRetryJob?.cancel()
        nextPreparationRetryJob = null
        nextPreparationFailures = 0
        nextTarget = null
        manualTransition = false
        preparedForSongId = null
        pendingSeekPos = -1L
        recoveryNeeded = false
        currentSourceUri = player.currentMediaItem?.localConfiguration?.uri
        currentSourceCacheKey = player.currentMediaItem?.localConfiguration?.customCacheKey
        currentSourceBitrateBps = player.currentMediaItem?.mediaMetadata?.extras?.getInt("stream_bitrate_bps", 0)?.takeIf { it > 0 }
        currentSourceContentLengthBytes = player.currentMediaItem?.mediaMetadata?.extras?.getLong("stream_content_length_bytes", 0L)?.takeIf { it > 0L }
        currentAlbumArt = null
        currentArtworkData = null
        widgetProgressGate.reset()
        lastPositionSaveMs = SystemClock.elapsedRealtime()
    }

    private fun PlayerSharedViewModel.sleepAtTrackEnd(): Boolean =
        sleepTimerMode.value == PlayerSharedViewModel.SleepTimerMode.END_OF_SONG ||
            (sleepTimerMode.value == PlayerSharedViewModel.SleepTimerMode.END_OF_QUEUE && currentSongIndex.value == songList.value.lastIndex)

    private fun handlePlaybackCompleted(skippedOutro: Boolean = false) {
        if (nextTarget?.let(::queueIndex) == -1) invalidateNextPreparation()
        if (manualTransition || isCrossfading) {
            if (manualTransition) startPendingTransition()
            return
        }
        val generation = playbackRequest.generation
        val revision = positionRevision
        viewModel?.let { vm ->
            if (!skippedOutro) vm.setCurrentPosition(0)
            handler.post {
                if (!playbackRequest.isCurrent(generation) || !playbackRequest.playWhenReady || manualTransition || isCrossfading) return@post
                if (skippedOutro) {
                    if (positionRevision == revision && sponsorBlockEngine.videoId != null && player.playbackState == Player.STATE_READY) {
                        advanceFromSponsorOutro(vm)
                    }
                } else if (player.playbackState == Player.STATE_ENDED) {
                    if (overlapEnabled && nextPlayer != null && preparedNextQueueIndex != null) startPendingTransition()
                    else vm.playNextSong()
                }
            }
        }
    }

    private fun advanceFromSponsorOutro(vm: PlayerSharedViewModel) {
        if (vm.sleepAtTrackEnd()) {
            vm.playNextSong() // Consume the timer only on automatic completion.
            return
        }
        val repeatCurrent = vm.repeatMode.value == PlayerSharedViewModel.REPEAT_ONE ||
            (vm.repeatMode.value == PlayerSharedViewModel.REPEAT_ALL && vm.songList.value.size == 1)
        if (repeatCurrent) {
            if (!sponsorBlockEngine.restartForRepeat(player.duration)) return
            positionRevision++
            positionSyncJob?.cancel()
            player.seekTo(0L)
            return
        }
        val target = nextTarget
        if (target != null && queueIndex(target) >= 0) {
            if (player.nextMediaItemIndex == 1) {
                player.seekToNextMediaItem()
                return
            }
            val standby = nextPlayer
            if (standby != null && standby.playbackState == Player.STATE_READY) {
                standby.play()
                completeCrossfadeHandoff(standby, target)
                return
            }
        }
        // Silence the outgoing deck while the normal queue/related-track selection resolves.
        pause()
        vm.playNextSong()
    }

    private fun applyOutputRoute() {
        val old = UsbDacManager.settings
        val settings = DacSettings.read(audioPrefs)
        UsbDacManager.settings = settings
        val hardware = UsbDacManager.device
        val preferred = UsbDacManager.preferredDevice ?: hardware.takeIf { settings.direct }
        val route = preferred?.id to UsbDacManager.bypass
        val changed = lastRoute != route || settings.exclusive != old?.exclusive || settings.nativeRate != old?.nativeRate
        lastRoute = route
        if (hardware != null && settings.fixedVolume) fixedVolume.applyFixedVolume { player.volume = 1f }
        else fixedVolume.restoreSavedVolume()
        if (!changed) {
            if (settings.fixedVolume != old?.fixedVolume) updateBaseVolume()
            return
        }
        UsbDacManager.clearMixer()
        player.setPreferredAudioDevice(preferred)
        player.setAudioAttributes(playbackAttributes(), false)
        updateAudioDetails()
        val bypass = UsbDacManager.bypass
        crossmixDirector.onItemChanged()
        transportTransitions.cancel()
        cancelCrossfade()
        AutoMixUiState.enabled.value = (autoMix != null || crossmixMode == CrossmixMode.CROSSMIX) && !bypass
        crossmixProcessors.values.forEach { it.isDspBypassed = bypass }
        refreshSoftwareSpatial()
        mainFilter.isDspBypassed = bypass || autoMix == null
        if (bypass) {
            effectsRevision++
            executeEffects { releaseAudioEffects() }
            player.setAuxEffectInfo(androidx.media3.common.AuxEffectInfo(0, 0f))
        }
        applyLiveDsp()
        viewModel?.let { setBalance(it.balance.value); setPlaybackSpeed(it.playbackSpeed.value, it.isPitchMatched.value) }
        updateSkipSilence()
        refreshHapticsProcessing()
        updateBaseVolume()
        if (player.currentMediaItem != null && player.playbackState != Player.STATE_IDLE) {
            val position = player.currentPosition
            player.stop()
            player.seekTo(position)
            player.prepare()
        }
        refreshNativeQueue(rebuildStandby = true)
    }

    private fun com.lumen.audio.model.SongItem.mixId() = videoId ?: "local:$id:$artworkVersion"

    private fun playbackAttributes(format: androidx.media3.common.Format? = null) = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .setSpatializationBehavior(if (!softwareSpatialEnabled || isAtmosFormat(format)) {
            if (audioPrefs.getBoolean("dolby_atmos_enabled", true) && !UsbDacManager.bypass)
                C.SPATIALIZATION_BEHAVIOR_AUTO else C.SPATIALIZATION_BEHAVIOR_NEVER
        } else C.SPATIALIZATION_BEHAVIOR_NEVER).build()

    private fun isAtmosFormat(format: androidx.media3.common.Format?): Boolean = format.isDolbyAtmos()

    fun setSpatialAudioEnabled(enabled: Boolean) {
        audioPrefs.edit().putBoolean("spatial_audio_enabled", enabled).apply()
    }

    private fun refreshSoftwareSpatial() {
        spatialProcessors.forEach { (deck, spatial) ->
            spatial.enabled = softwareSpatialEnabled && !UsbDacManager.bypass && !isAtmosFormat(deck.audioFormat)
            deck.setAudioAttributes(playbackAttributes(deck.audioFormat), false)
        }
    }

    private fun resolveLocalFileBytes(uri: Uri?): Long? = uri?.takeIf { it == lastLocalSizedUri }?.let { lastLocalFileBytes }

    private fun updateAudioDetails(format: androidx.media3.common.Format? = player.audioFormat) {
        if (!::player.isInitialized || serviceDestroyed) return
        val item = player.currentMediaItem
        val durationMs = player.duration.takeIf { it > 0L } ?: viewModel?.currentSong?.value?.duration?.takeIf { it > 0L } ?: 0L
        val uri = item?.localConfiguration?.uri
        val localBytes = resolveLocalFileBytes(uri)
        if (uri != null && (uri.scheme == "file" || uri.scheme == "content") &&
            lastLocalSizedUri != uri && localSizeProbeUri != uri && lastLocalProbeAttemptUri != uri) {
            localSizeProbeJob?.cancel()
            localSizeProbeUri = uri
            lastLocalProbeAttemptUri = uri
            val mediaId = item.mediaId
            localSizeProbeJob = serviceScope.launch(Dispatchers.IO) {
                val bytes = probeLocalFileBytes(uri)
                withContext(Dispatchers.Main.immediate) {
                    if (player.currentMediaItem?.mediaId == mediaId && player.currentMediaItem?.localConfiguration?.uri == uri) {
                        lastLocalSizedUri = uri
                        lastLocalFileBytes = bytes
                        localSizeProbeUri = null
                        updateAudioDetails(format)
                    }
                }
            }
        }
        UsbDacManager.source(item, format, durationMs, localBytes)
        val atmos = isAtmosFormat(format)
        if (activeAtmosTrack != atmos) {
            activeAtmosTrack = atmos
            val attributes = playbackAttributes(format)
            if (player.audioAttributes != attributes) player.setAudioAttributes(attributes, false)
            applyCurrentBaseVolume()
        }
        spatialRouting.update(audioPrefs.getBoolean("dolby_atmos_enabled", true), UsbDacManager.bypass,
            player.audioSessionId, format)
    }

    private fun probeLocalFileBytes(uri: Uri): Long? = when (uri.scheme) {
        "file" -> uri.path?.let { runCatching { java.io.File(it).length() }.getOrNull()?.takeIf { len -> len > 0L } }
        "content" -> viewModel?.currentSong?.value?.path?.takeIf { it.isNotBlank() }
            ?.let { runCatching { java.io.File(it).takeIf(java.io.File::exists)?.length() }.getOrNull()?.takeIf { len -> len > 0L } }
            ?: runCatching { contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()?.takeIf { it > 0L }
        else -> null
    }

    private fun updateMixPlan(position: Long, duration: Long): AutoMixPlan? {
        val analyzer = autoMix ?: return null
        val incoming = nextPlayer ?: return null
        val current = viewModel?.currentSong?.value ?: return null
        val next = nextTarget?.song ?: return null
        val trackDuration = duration.takeIf { it > 0 } ?: current.duration.coerceAtLeast(0)
        val nextDuration = incoming.duration.takeIf { it > 0 } ?: next.duration.coerceAtLeast(0)
        val currentId = current.mixId()
        val nextId = next.mixId()
        if (!analyzer.isAnalysing(currentId)) currentSourceUri?.let { analyzer.request(currentId, it, trackDuration) }
        if (!analyzer.isAnalysing(nextId)) incoming.currentMediaItem?.localConfiguration?.uri?.let {
            analyzer.request(nextId, it, nextDuration)
        }
        fun state(id: String) = when {
            analyzer.isAnalysed(id) -> AutoMixAnalysisState.ANALYSED
            analyzer.isAnalysing(id) -> AutoMixAnalysisState.ANALYSING
            analyzer.hasFailed(id) -> AutoMixAnalysisState.FAILED
            else -> AutoMixAnalysisState.WAITING
        }
        val analyses = AutoMixAnalysisStates(state(currentId), state(nextId))
        if (mixPlan == null || analyses != AutoMixUiState.analysis.value) {
            AutoMixUiState.analysis.value = analyses
            val plan = AutoMixPlanner.plan(analyzer.analysisFor(currentId), analyzer.analysisFor(nextId),
                AutoMixTrackInfo(currentId, trackDuration, current.title, current.artist, current.albumName.orEmpty()),
                AutoMixTrackInfo(nextId, nextDuration, next.title, next.artist, next.albumName.orEmpty()),
                position, 6_000L, 2_500L, false)
            if (kotlin.math.abs(incoming.currentPosition - plan.incomingCueMs) > 20L) incoming.seekTo(plan.incomingCueMs)
            mixPlan = plan
            AutoMixUiState.transitionWindow.value = if (!manualTransition && trackDuration > 0 && plan.markerVisible && !plan.blocked)
                AutoMixTransitionWindow((plan.transitionStartMs.toFloat() / trackDuration).coerceIn(0f, 1f),
                    (plan.transitionEndMs.toFloat() / trackDuration).coerceIn(0f, 1f)) else null
        }
        return mixPlan
    }

    private fun loadAudioPreferences() {
        showSponsorBlockToast = playbackQol.sponsorBlockShowToast
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        crossmixMode = runCatching {
            CrossmixMode.valueOf(
                prefs.getString("crossmix_mode", null)
                    ?: if (prefs.getBoolean("automix_enabled", false)) CrossmixMode.CROSSMIX.name
                    else if (prefs.getBoolean("crossfade_enabled", false)) {
                        if (CrossfadePolicy.usesAutomaticDuration(prefs.getString("crossfade_mode", null), prefs.contains(KEY_CROSSFADE_DURATION)))
                            CrossmixMode.AUTO_CROSSFADE.name
                        else
                            CrossmixMode.MANUAL_CROSSFADE.name
                    } else CrossmixMode.OFF.name
            )
        }.getOrDefault(CrossmixMode.OFF)
        crossmixLength = runCatching {
            CrossmixLength.valueOf(prefs.getString("crossmix_length", CrossmixLength.MEDIUM.name) ?: CrossmixLength.MEDIUM.name)
        }.getOrDefault(CrossmixLength.MEDIUM)
        crossmixTempoMatch = runCatching {
            CrossmixTempoMatch.valueOf(prefs.getString("crossmix_tempo_match", CrossmixTempoMatch.OFF.name) ?: CrossmixTempoMatch.OFF.name)
        }.getOrDefault(CrossmixTempoMatch.OFF)
        val styleRaw = prefs.getString("crossmix_style", "auto") ?: "auto"
        crossmixStyle = if (styleRaw.equals("auto", ignoreCase = true)) null
            else CrossmixStyle.entries.firstOrNull { it.name.equals(styleRaw, ignoreCase = true) }
        crossmixAlwaysMix = prefs.getBoolean("crossmix_always_mix", false)
        crossmixStunts = prefs.getBoolean("crossmix_stunts", false)
        crossfadeGapless = prefs.getBoolean("crossfade_gapless", true)
        transportTransitions.effect = runCatching {
            TransportEffect.valueOf(prefs.getString("transport_effect", TransportEffect.OFF.name) ?: TransportEffect.OFF.name)
        }.getOrDefault(TransportEffect.OFF)

        val mixEnabled = crossmixMode == CrossmixMode.CROSSMIX || prefs.getBoolean("automix_enabled", false)
        crossfadeDurationMs = when {
            mixEnabled || !prefs.getBoolean("crossfade_enabled", false) -> 0
            CrossfadePolicy.usesAutomaticDuration(prefs.getString("crossfade_mode", null), prefs.contains(KEY_CROSSFADE_DURATION)) -> 4000
            else -> (prefs.getFloat(KEY_CROSSFADE_DURATION, 3f) * 1000).toInt().coerceIn(0, 12000)
        }
        if (mixEnabled && autoMix == null) autoMix = AutoMixAnalyzer(this)
        if (!mixEnabled) {
            autoMix?.close()
            autoMix = null
            AutoMixUiState.analysis.value = AutoMixAnalysisStates()
        }
        autoMix?.performanceMode = AutoMixPerformanceMode.entries.firstOrNull {
            it.name.equals(prefs.getString("automix_performance_mode", "BALANCED"), true)
        } ?: AutoMixPerformanceMode.BALANCED
        mainFilter.isDspBypassed = !mixEnabled || UsbDacManager.bypass
        AutoMixUiState.enabled.value = (mixEnabled || crossmixMode == CrossmixMode.CROSSMIX) && !UsbDacManager.bypass
        audioFocusEnabled = prefs.getBoolean(KEY_AUDIO_FOCUS, true)
    }

    private fun setupPreferenceListener() {
        prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "dolby_atmos_enabled") {
                val attributes = playbackAttributes()
                player.setAudioAttributes(attributes, false)
                nextPlayer?.setAudioAttributes(attributes, false)
                updateAudioDetails()
            }
            if (key == null || key == "autoplay_enabled" || key == "offline_only_mode") {
                viewModel?.refreshAutoplay()
            }
            if (key == null || key == "skip_silence_enabled") updateSkipSilence()
            if (key == null || key == PlaybackQolPreferences.KEY_SPONSOR_BLOCK_SHOW_TOAST) {
                showSponsorBlockToast = playbackQol.sponsorBlockShowToast
            }
            if (key == null || key == PlaybackQolPreferences.KEY_SPONSOR_BLOCK_ENABLED ||
                key == PlaybackQolPreferences.KEY_SPONSOR_BLOCK_CATEGORIES || key == "offline_only_mode") {
                val activeItem = player.currentMediaItem.takeUnless { player.playbackState == Player.STATE_IDLE }
                bindSponsorBlock(activeItem, reload = true)
                val queued = if (player.mediaItemCount > 1) player.getMediaItemAt(1) else null
                prefetchSponsorBlock(nextPlayer?.currentMediaItem ?: queued)
            }
            if (DspPreferences.isDspKey(key)) {
                setDspConfig(DspPreferences.load(getSharedPreferences(PREFS_NAME, MODE_PRIVATE)))
            }
            if (key == null || key in setOf("dac_direct_mode", "usb_exclusive_mode", "dac_bit_perfect", "native_sample_rate",
                    "dac_fixed_volume", "dac_connection_banner", "playback_mode", "native_dsp_mode")) applyOutputRoute()
            if (key in setOf(
                    KEY_CROSSFADE_DURATION, "crossfade_mode", "crossfade_enabled", "automix_enabled",
                    "automix_performance_mode", "crossmix_mode", "crossmix_style", "crossmix_length",
                    "crossmix_tempo_match", "crossmix_always_mix", "crossmix_stunts", "crossfade_gapless",
                    "transport_effect", KEY_AUDIO_FOCUS
                )) {
                loadAudioPreferences()
                if (key != KEY_AUDIO_FOCUS) {
                    mainDspProcessor.reconfiguration.request(player)
                    refreshNativeQueue(rebuildStandby = true)
                }
            }
            if (key == "haptics_enabled") {
                viewModel?.hapticManager?.loadSettingsFromPrefs()
                refreshHapticsProcessing()
            }
            if (com.lumen.audio.ui.SettingsViewModel.KEY_VOLUME_NORMALIZATION_ENABLED == key || 
                com.lumen.audio.ui.SettingsViewModel.KEY_TARGET_LUFS == key) {
                updateBaseVolume()
            }
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(prefListener)
    }

    fun getPlayerInstance(): ExoPlayer = player

    inner class LocalBinder : Binder() {
        fun getService(): AudioPlaybackService = this@AudioPlaybackService
    }

    private fun createBalanceProcessor() = StereoBalanceProcessor { subBass, bass, mid, high ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            viewModel?.hapticManager?.processPcmHaptics(subBass, bass, mid, high)
        }
    }

    @OptIn(UnstableApi::class)
    private inner class CustomMediaNotificationProvider(context: Context) : 
        DefaultMediaNotificationProvider(context) {
        
        override fun addNotificationActions(
            mediaSession: MediaSession,
            mediaButtons: com.google.common.collect.ImmutableList<CommandButton>,
            notificationBuilder: androidx.core.app.NotificationCompat.Builder,
            actionFactory: androidx.media3.session.MediaNotification.ActionFactory
        ): IntArray {
            val isPlaying = playbackRequest.playWhenReady
            Log.d(TAG, "Notification update: isPlaying=$isPlaying, song=${selection.title}")
            
            // Explicitly set channel and properties to match Java example exactly
            notificationBuilder.setSmallIcon(R.drawable.ic_music_note)
            notificationBuilder.setContentTitle(selection.title)
            notificationBuilder.setContentText(selection.artist)
            notificationBuilder.setSubText("Lumen")
            notificationBuilder.setChannelId("audio_playback_channel")
            notificationBuilder.setOngoing(isPlaying)
            notificationBuilder.setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            notificationBuilder.setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PUBLIC)
            notificationBuilder.setOnlyAlertOnce(true)
            notificationBuilder.setShowWhen(false)
            notificationBuilder.setCategory(androidx.core.app.NotificationCompat.CATEGORY_TRANSPORT)
            
            currentAlbumArt?.let {
                notificationBuilder.setLargeIcon(it)
            }

            // Order: Mode | Prev | Play | Next | Fav
            notificationBuilder.clearActions()
            
            // 0: Playback mode cycle: Shuffle -> Loop One -> Loop
            val mode = currentNotificationPlaybackMode(viewModel)
            notificationBuilder.addAction(
                notificationPlaybackModeIcon(mode),
                "Mode",
                getActionIntent(ACTION_CYCLE_PLAYBACK_MODE, 10)
            )
            
            // 1: Previous
            notificationBuilder.addAction(android.R.drawable.ic_media_previous, "Previous", getActionIntent(ACTION_PREVIOUS, 11))
            
            // 2: Play/Pause
            notificationBuilder.addAction(
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, 
                if (isPlaying) "Pause" else "Play", 
                if (isPlaying) getActionIntent(ACTION_PAUSE, 12) else getActionIntent(ACTION_PLAY, 13)
            )
            
            // 3: Next
            notificationBuilder.addAction(android.R.drawable.ic_media_next, "Next", getActionIntent(ACTION_NEXT, 14))
            
            // 4: Favorite
            val favIcon = if (viewModel?.isCurrentSongFavorite?.value == true) R.drawable.ic_favorite else R.drawable.ic_favorite_border
            notificationBuilder.addAction(favIcon, "Favorite", getActionIntent(ACTION_TOGGLE_FAV, 15))
            
            // Compact view indices (Prev, Play, Next)
            val style = androidx.media3.session.MediaStyleNotificationHelper.MediaStyle(mediaSession)
                .setShowActionsInCompactView(1, 2, 3)
            notificationBuilder.setStyle(style)

            return intArrayOf(1, 2, 3)
        }
    }

    private fun updateBaseVolume() {
        normalizationJob?.cancel()
        val normalization = ++normalizationGeneration
        val prefs = getSharedPreferences(com.lumen.audio.ui.SettingsViewModel.PREFS_NAME, MODE_PRIVATE)
        val enabledKey = com.lumen.audio.ui.SettingsViewModel.KEY_VOLUME_NORMALIZATION_ENABLED
        val targetKey = com.lumen.audio.ui.SettingsViewModel.KEY_TARGET_LUFS
        normalizationJob = serviceScope.launch {
            try {
                currentBaseVolume = 1.0f
                applyCurrentBaseVolume()
                replayTrackGain = 0f
                applyLiveDsp()
                if (UsbDacManager.bypass || UsbDacManager.settings?.fixedVolume == true && UsbDacManager.device != null) return@launch
                val replay = dspConfig.replayGain
                val song = viewModel?.currentSong?.value ?: return@launch
                val generation = playbackRequest.generation
                if (replay.mode != ReplayGainMode.OFF) {
                    val processor = mainDspProcessor
                    val source = player.currentMediaItem?.localConfiguration?.uri?.toString()
                    val path = if (source?.startsWith("content://") == true || source?.startsWith("file://") == true) source else song.path
                    val tags = withContext(Dispatchers.IO) {
                        ReplayGainTagReader.readLocal(applicationContext, path)
                    } ?: ReplayGainTags()
                    ensureActive()
                    if (normalization != normalizationGeneration || !playbackRequest.isCurrent(generation) ||
                        mainDspProcessor !== processor || viewModel?.currentSong?.value?.sameTrackAs(song) != true ||
                        replay != dspConfig.replayGain || UsbDacManager.bypass) return@launch
                    replayTrackGain = tags.resolveGainDb(replay.mode, replay.preampDb, replay.untaggedDb, replay.preventClipping)
                    applyLiveDsp()
                    // ReplayGain replaces LUFS normalization, including the untagged fallback.
                    return@launch
                }
                if (!prefs.getBoolean(enabledKey, false)) return@launch
                val targetLufs = prefs.getFloat(targetKey, -14f)
                song.lufs?.let { applyLufsGain(it, targetLufs); return@launch }
                val measured = if (!song.videoId.isNullOrEmpty()) {
                    // Loudness metadata must not compete with initial audio buffering.
                    while (!canPrepareNext()) nextPreparationAllowed.first { it || canPrepareNext() }
                    val loudnessDb = kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                        withContext(Dispatchers.IO) { YouTubeMusic.getLoudnessDb(song.videoId!!).getOrNull() }
                    }
                    loudnessDb?.let { -14f + it }
                } else if (!song.path.isNullOrEmpty() && !song.path!!.startsWith("http")) {
                    withContext(Dispatchers.IO) {
                        com.lumen.audio.player.LoudnessAnalyzer.analyzeLufsFast(song.path)
                    }
                } else null
                ensureActive()
                if (normalization != normalizationGeneration || !playbackRequest.isCurrent(generation) ||
                    viewModel?.currentSong?.value?.id != song.id || !prefs.getBoolean(enabledKey, false) ||
                    prefs.getFloat(targetKey, -14f) != targetLufs) return@launch
                if (measured != null) song.lufs = measured
                applyLufsGain(measured ?: -10f, targetLufs)
                if (measured != null && song.videoId.isNullOrEmpty()) {
                    withContext(Dispatchers.IO) {
                        com.lumen.audio.data.db.MusicDatabase.getDatabase(applicationContext)
                            .playlistDao().updateSongLufs(song.id.toString(), measured)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Volume analysis unavailable", error)
            }
        }
    }

    private fun applyLufsGain(lufs: Float, targetLufs: Float) {
        val gain = com.lumen.audio.player.VolumeNormalizer.calculateGain(lufs, targetLufs)
        val linearVolume = com.lumen.audio.player.VolumeNormalizer.dbToLinear(gain)
        
        // ExoPlayer's volume property is a multiplier from 0.0 to 1.0. It cannot amplify > 100%.
        // If linearVolume > 1.0, it means the target LUFS is louder than the song's intrinsic loudness.
        currentBaseVolume = linearVolume.coerceIn(0.0f, 1.0f)
        
        if (linearVolume > 1.0f) {
            Log.w(TAG, "Volume Normalization: Requested gain ($gain dB) requires volume > 100% ($linearVolume). Clamped to 1.0. Target LUFS ($targetLufs) may be set too high.")
        } else {
            Log.d(TAG, "Applied Volume Normalization: lufs=$lufs, target=$targetLufs, gain=$gain, baseVol=$currentBaseVolume")
        }
        
        applyCurrentBaseVolume()
    }

    private fun applyCurrentBaseVolume() {
        val base = playbackVolume()
        player.volume = if (isCrossfading) CrossfadePolicy.outgoingVolume(fadeProgress, base) else base
        if (isCrossfading) nextPlayer?.volume = CrossfadePolicy.incomingVolume(fadeProgress, base, mixPlan)
    }

    private fun playbackVolume(): Float {
        val headroom = if (!UsbDacManager.bypass && activeAtmosTrack &&
            SpatialAudioRouting.diagnostics.value.currentMode == AtmosPlaybackMode.ACTIVE_ATMOS) 0.78f else 1f
        return currentBaseVolume * focusVolume * headroom
    }

    private fun clearQualityUpgrade() {
        qualityUpgradeJob?.cancel()
        qualityUpgradeJob = null
        qualityUpgradeVideoId?.let(QualityUpgradeManager::forget)
        qualityUpgradeVideoId = null
        qualityUpgradeRollback = null
        QualityUpgradeUiState.reset()
    }

    private fun publishActivePlayer() {
        val active = activeMediaPlayer
        _activePlayerFlow.value = active
        mediaSession?.player = active
    }

    private val castListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isCastSessionActive) return
            viewModel?.setIsPlaying(isPlaying)
            CastManager.updateRemotePlaybackTelemetry(
                isPlaying = isPlaying,
                isBuffering = castPlayer?.playbackState == Player.STATE_BUFFERING
            )
            updateWidgetState(isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!isCastSessionActive) return
            val remote = castPlayer ?: return
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    CastManager.updateRemotePlaybackTelemetry(isBuffering = true)
                }
                Player.STATE_READY -> {
                    castTrackLoaded = true
                    viewModel?.setPlaybackReady(true)
                    val dur = remote.duration
                    if (dur > 0 && dur != C.TIME_UNSET) {
                        viewModel?.setDuration(dur.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    }
                    CastManager.updateRemotePlaybackTelemetry(
                        isPlaying = remote.isPlaying,
                        isBuffering = false
                    )
                }
                Player.STATE_ENDED -> {
                    castTrackLoaded = false
                    CastManager.updateRemotePlaybackTelemetry(isPlaying = false, isBuffering = false)
                    viewModel?.playNextSong()
                }
                Player.STATE_IDLE -> {
                    CastManager.updateRemotePlaybackTelemetry(isBuffering = false)
                }
            }
        }
    }

    private fun initializeCast() {
        val converter = SpatialCastMediaItemConverter(
            resolvedStreamUriProvider = { _ -> currentSourceUri },
            resolvedArtworkUriProvider = { _ ->
                selectedSong?.thumbnailUrl?.takeIf { it.isNotBlank() }?.toUri()
            }
        )
        val remote = CastManager.createRemoteCastPlayerSafely(applicationContext, converter) ?: return
        castPlayer = remote
        CastManager.attachRemotePlayer(remote)
        remote.addListener(castListener)
        remote.setSessionAvailabilityListener(object : androidx.media3.cast.SessionAvailabilityListener {
            override fun onCastSessionAvailable() {
                if (serviceDestroyed) return
                val position = player.currentPosition.coerceAtLeast(0L)
                val shouldPlay = player.playWhenReady || playbackRequest.playWhenReady
                isCastSessionActive = true
                castTrackLoaded = false
                castPositionMs = position
                player.pause()
                abandonAudioFocus()
                publishActivePlayer()
                val uri = originalSourceUri ?: currentSourceUri
                if (uri != null) {
                    playbackRequest.setPlaybackIntent(shouldPlay)
                    loadCastTrack(uri, position)
                }
            }

            override fun onCastSessionUnavailable() {
                if (serviceDestroyed) return
                val resumePosition = (castPlayer?.currentPosition?.takeIf { it >= 0L } ?: castPositionMs).coerceAtLeast(0L)
                val shouldPlay = castPlayer?.playWhenReady == true || playbackRequest.playWhenReady
                castLoadJob?.cancel()
                castLoadJob = null
                isCastSessionActive = false
                castTrackLoaded = false
                publishActivePlayer()
                val uri = originalSourceUri ?: currentSourceUri
                if (uri != null) {
                    beginSelection(uri, resumePosition, autoPlay = shouldPlay, song = selectedSong)
                }
            }
        })
        if (remote.isCastSessionAvailable) {
            isCastSessionActive = true
            publishActivePlayer()
        }
    }

    fun onCastVideoModeChanged(enabled: Boolean) {
        if (!isCastSessionActive) return
        val uri = originalSourceUri ?: currentSourceUri ?: return
        val pos = getActivePlaybackPositionMs().coerceAtLeast(0L)
        loadCastTrack(uri, pos, preferVideo = enabled)
    }

    private fun loadCastTrack(uri: Uri, startPositionMs: Long, preferVideo: Boolean = viewModel?.isVideoModeEnabled?.value == true) {
        val remote = activeCastPlayer ?: return
        val song = selectedSong
        val generation = playbackRequest.generation
        castLoadJob?.cancel()
        castPositionMs = startPositionMs.coerceAtLeast(0L)
        CastManager.updateRemotePlaybackTelemetry(
            isBuffering = true,
            title = song?.title,
            artist = ArtistCredit.display(song?.artist),
            artworkUrl = song?.thumbnailUrl,
            isTrackCastable = true,
            warningMessage = null
        )
        castLoadJob = serviceScope.launch {
            val videoId = uri.takeIf { it.scheme == "innertube" }?.host ?: song?.videoId
            val resolvedUri: Uri?
            var mimeType: String? = null
            var isVideo = false
            if (preferVideo && !videoId.isNullOrBlank() && CastManager.liveState.value.hasVideoOutCapability) {
                val videoResult = withContext(Dispatchers.IO) {
                    runCatching { VideoStreamResolver.resolveCastMuxedVideoStream(videoId) }.getOrNull()
                }
                if (videoResult != null && videoResult.streamUrl.startsWith("http", ignoreCase = true)) {
                    resolvedUri = videoResult.streamUrl.toUri()
                    mimeType = videoResult.mimeType
                    isVideo = true
                } else {
                    resolvedUri = resolveCastAudioUri(uri, videoId, song)
                }
            } else {
                resolvedUri = resolveCastAudioUri(uri, videoId, song)
            }

            if (serviceDestroyed || !isCastSessionActive || !playbackRequest.isCurrent(generation)) return@launch

            if (resolvedUri == null || !SpatialCastMediaItemConverter.isCastableUri(resolvedUri)) {
                castTrackLoaded = false
                CastManager.updateRemotePlaybackTelemetry(
                    isPlaying = false,
                    isBuffering = false,
                    isTrackCastable = false,
                    warningMessage = "Local or protected files cannot be cast directly"
                )
                return@launch
            }

            currentSourceUri = resolvedUri
            val metadata = androidx.media3.common.MediaMetadata.Builder()
                .setTitle(song?.title ?: "Lumen")
                .setArtist(ArtistCredit.display(song?.artist))
                .setArtworkUri(song?.thumbnailUrl?.takeIf { it.isNotBlank() }?.toUri())
                .setMediaType(
                    if (isVideo) androidx.media3.common.MediaMetadata.MEDIA_TYPE_VIDEO
                    else androidx.media3.common.MediaMetadata.MEDIA_TYPE_MUSIC
                )
                .build()
            val itemBuilder = MediaItem.Builder()
                .setUri(resolvedUri)
                .setMediaId(song?.id?.toString().orEmpty())
                .setMediaMetadata(metadata)
            if (!mimeType.isNullOrBlank()) {
                itemBuilder.setMimeType(mimeType)
            }
            remote.setMediaItem(itemBuilder.build(), startPositionMs.coerceAtLeast(0L))
            remote.prepare()
            remote.playWhenReady = playbackRequest.playWhenReady
            castTrackLoaded = true
        }
    }

    private suspend fun resolveCastAudioUri(uri: Uri, videoId: String?, song: SongItem?): Uri? {
        if (SpatialCastMediaItemConverter.isCastableUri(uri)) return uri
        if (videoId.isNullOrBlank()) return null
        val resolved = resolveStream(videoId, song) ?: return null
        return resolved.url.takeIf { it.isNotBlank() }?.toUri()
    }
}
