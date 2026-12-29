package com.codetrio.spatialflow.viewmodel

import android.app.Application
import android.content.ComponentName
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.codetrio.spatialflow.data.innertube.AccountManager
import com.codetrio.spatialflow.service.AudioPlaybackService
import com.codetrio.spatialflow.ui.player.ExtractedPaletteColors
import com.codetrio.spatialflow.ui.player.PlayerColorExtractor
import com.codetrio.spatialflow.util.PlayerHapticManager
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/** Artwork reference for the lock screen player. Equality uses a cheap key, not the image bytes. */
@Immutable
class LockScreenArtwork(val uri: Uri?, val bytes: ByteArray?) {
    val key: String = uri?.toString() ?: "bytes:${bytes?.contentHashCode() ?: 0}:${bytes?.size ?: 0}"

    /** Coil model: the URI when present (it reflects the current track), the embedded bytes otherwise. */
    val model: Any? get() = uri ?: bytes

    override fun equals(other: Any?): Boolean = other is LockScreenArtwork && other.key == key
    override fun hashCode(): Int = key.hashCode()
}

@Immutable
data class LockScreenTrack(
    val title: String,
    val artist: String,
    val artwork: LockScreenArtwork?,
) {
    /** Changes whenever the visible track changes, including metadata-only updates during skips. */
    val key: String get() = "$title\u0000$artist\u0000${artwork?.key}"
}

@Immutable
data class LockScreenPlayerUiState(
    val isConnected: Boolean = false,
    val track: LockScreenTrack? = null,
    /** True while audio is audible; drives the waveform. */
    val isPlaying: Boolean = false,
    /** True when the primary button should offer Pause. */
    val showPause: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val isFavorite: Boolean = false,
    val canPlayPause: Boolean = false,
    val canSkipPrevious: Boolean = false,
    val canSkipNext: Boolean = false,
    val canSeek: Boolean = false,
    val canShuffle: Boolean = false,
    val canFavorite: Boolean = false,
)

sealed interface LockScreenPlayerEvent {
    data object SessionUnavailable : LockScreenPlayerEvent
    data object FavoriteNeedsSignIn : LockScreenPlayerEvent
}

/**
 * Lock screen player state, read from Lumen's own media session through a Media3 [MediaController].
 *
 * The controller is a client of the existing [AudioPlaybackService] session, the same way System UI,
 * Bluetooth and Android Auto are. It owns no queue or playback state of its own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LockScreenPlayerViewModel(application: Application) : AndroidViewModel(application) {

    private val app: Application get() = getApplication()

    private val _uiState = MutableStateFlow(LockScreenPlayerUiState())
    val uiState: StateFlow<LockScreenPlayerUiState> = _uiState.asStateFlow()

    private val eventChannel = Channel<LockScreenPlayerEvent>(Channel.BUFFERED)
    val events: Flow<LockScreenPlayerEvent> = eventChannel.receiveAsFlow()

    private var controller: MediaController? = null
    private val controllerFuture: ListenableFuture<MediaController>

    /** Optimistic favorite value shown until the session extras confirm it. */
    private var favoriteOverride: FavoriteOverride? = null

    private data class FavoriteOverride(val trackKey: String, val value: Boolean, val sinceMs: Long)

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    private val controllerListener = object : MediaController.Listener {
        override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
            favoriteOverride = null
            refresh()
        }

        override fun onAvailableSessionCommandsChanged(
            controller: MediaController,
            commands: androidx.media3.session.SessionCommands,
        ) = refresh()

        override fun onDisconnected(controller: MediaController) {
            this@LockScreenPlayerViewModel.controller = null
            _uiState.value = LockScreenPlayerUiState(isConnected = false)
            eventChannel.trySend(LockScreenPlayerEvent.SessionUnavailable)
        }
    }

    /**
     * Artwork palette for the ambient background. [mapLatest] drops extractions for tracks that were
     * skipped before their artwork finished loading.
     */
    val ambientPalette: StateFlow<ExtractedPaletteColors?> = _uiState
        .map { it.track?.artwork }
        .distinctUntilChanged()
        .mapLatest { artwork -> artwork?.let { extractPalette(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)

    init {
        val token = SessionToken(app, ComponentName(app, AudioPlaybackService::class.java))
        controllerFuture = MediaController.Builder(app, token)
            .setListener(controllerListener)
            .buildAsync()
        controllerFuture.addListener({
            val connected = try {
                controllerFuture.get()
            } catch (e: Exception) {
                if (e is CancellationException) return@addListener
                null
            }
            if (connected == null) {
                eventChannel.trySend(LockScreenPlayerEvent.SessionUnavailable)
                return@addListener
            }
            controller = connected
            connected.addListener(playerListener)
            refresh()
        }, ContextCompat.getMainExecutor(app))
    }

    /** Playback position, sampled often while playing. Collect it only where progress is drawn. */
    val positionMs: Flow<Long> = flow {
        while (true) {
            val c = controller
            emit(c?.currentPosition?.coerceAtLeast(0L) ?: 0L)
            delay(if (c?.isPlaying == true) POSITION_TICK_PLAYING_MS else POSITION_TICK_IDLE_MS)
        }
    }.distinctUntilChanged()

    private fun refresh() {
        val c = controller ?: return
        val metadata = c.mediaMetadata
        val title = metadata.title?.toString()?.trim().orEmpty()
        val artist = (metadata.artist ?: metadata.albumArtist)?.toString()?.trim().orEmpty()
        val artwork = if (metadata.artworkUri != null || metadata.artworkData != null) {
            LockScreenArtwork(metadata.artworkUri, metadata.artworkData)
        } else null
        val hasItem = c.currentMediaItem != null || title.isNotEmpty()
        val track = if (hasItem) LockScreenTrack(title, artist, artwork) else null

        val state = c.playbackState
        val showPause = c.playWhenReady && state != Player.STATE_ENDED
        val buffering = c.playWhenReady && c.playerError == null &&
            (state == Player.STATE_BUFFERING || (state == Player.STATE_IDLE && hasItem))
        val duration = c.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L

        val canFavoriteCommand = c.isSessionCommandAvailable(AudioPlaybackService.CMD_TOGGLE_FAV)
        val sessionFavorite = c.sessionExtras.getBoolean(AudioPlaybackService.SESSION_EXTRA_IS_FAVORITE, false)
        val override = favoriteOverride?.takeIf {
            it.trackKey == track?.key && SystemClock.elapsedRealtime() - it.sinceMs < FAVORITE_OVERRIDE_MS
        }
        if (override == null) favoriteOverride = null

        _uiState.value = LockScreenPlayerUiState(
            isConnected = true,
            track = track,
            isPlaying = c.isPlaying,
            showPause = showPause,
            isBuffering = buffering,
            durationMs = duration,
            shuffleEnabled = c.shuffleModeEnabled,
            isFavorite = override?.value ?: sessionFavorite,
            canPlayPause = c.isCommandAvailable(Player.COMMAND_PLAY_PAUSE) && hasItem,
            canSkipPrevious = c.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS) && hasItem,
            canSkipNext = c.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT) && hasItem,
            canSeek = c.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) && duration > 0L,
            canShuffle = c.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE) && hasItem,
            canFavorite = canFavoriteCommand && hasItem,
        )
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (_uiState.value.showPause) c.pause() else c.play()
        PlayerHapticManager.triggerInteractionHaptic(app, "haptic_play_pause")
    }

    fun skipNext() {
        controller?.seekToNext()
    }

    fun skipPrevious() {
        controller?.seekToPrevious()
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun toggleShuffle() {
        val c = controller ?: return
        c.shuffleModeEnabled = !c.shuffleModeEnabled
        refresh()
    }

    fun toggleFavorite() {
        val c = controller ?: return
        val current = _uiState.value
        val track = current.track ?: return
        // Same guard as the Now Playing heart: guest likes need a Lumen account.
        if (!AccountManager.isLoggedIn(app)) {
            eventChannel.trySend(LockScreenPlayerEvent.FavoriteNeedsSignIn)
            return
        }
        favoriteOverride = FavoriteOverride(track.key, !current.isFavorite, SystemClock.elapsedRealtime())
        c.sendCustomCommand(AudioPlaybackService.CMD_TOGGLE_FAV, Bundle.EMPTY)
        refresh()
    }

    private suspend fun extractPalette(artwork: LockScreenArtwork): ExtractedPaletteColors? {
        val model = artwork.model ?: return null
        val cacheKey = "lockscreen:${artwork.key}"
        PlayerColorExtractor.getCached(cacheKey)?.let { return it }
        return try {
            val request = ImageRequest.Builder(app)
                .data(model)
                .size(PALETTE_SAMPLE_PX)
                .allowHardware(false)
                .build()
            val result = app.imageLoader.execute(request) as? SuccessResult ?: return null
            val bitmap = (result.drawable as? BitmapDrawable)?.bitmap
                ?: result.drawable.toBitmap(PALETTE_SAMPLE_PX, PALETTE_SAMPLE_PX)
            withContext(Dispatchers.Default) { PlayerColorExtractor.extractFromBitmap(cacheKey, bitmap) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    override fun onCleared() {
        controller?.removeListener(playerListener)
        MediaController.releaseFuture(controllerFuture)
        controller = null
        super.onCleared()
    }

    private companion object {
        const val POSITION_TICK_PLAYING_MS = 100L
        const val POSITION_TICK_IDLE_MS = 500L
        const val FAVORITE_OVERRIDE_MS = 2_500L
        const val PALETTE_SAMPLE_PX = 128
    }
}
