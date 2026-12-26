package com.lumen.audio.service

import com.lumen.audio.model.SongItem

internal class QueueTransitionTarget(val song: SongItem, private val index: Int) {
    fun indexIn(queue: List<SongItem>): Int {
        if (queue.getOrNull(index) === song) return index
        val moved = queue.indexOfFirst { it === song }
        if (moved >= 0) return moved
        val replacement = queue.getOrNull(index)
        return if (replacement?.id == song.id && replacement.videoId == song.videoId) index else -1
    }
}

/** State shared by a selection and all of its asynchronous playback work. */
internal class PlaybackRequestState(
    private val recoveryDelaysMs: List<Long> = listOf(1_000L, 2_000L, 4_000L)
) {
    var generation: Long = 0L
        private set
    var playWhenReady: Boolean = false
        private set
    private var recoveryAttempts = 0

    fun begin(playWhenReady: Boolean): Long {
        generation += 1
        this.playWhenReady = playWhenReady
        resetRecoveryBudget()
        return generation
    }

    fun setPlaybackIntent(playWhenReady: Boolean) {
        this.playWhenReady = playWhenReady
    }

    fun isCurrent(generation: Long): Boolean = this.generation == generation

    fun nextRecoveryDelayMs(retryable: Boolean): Long? {
        if (!retryable || !playWhenReady) return null
        return recoveryDelaysMs.getOrNull(recoveryAttempts)?.also { recoveryAttempts += 1 }
    }

    fun resetRecoveryBudget() {
        recoveryAttempts = 0
    }
}

internal enum class PlaybackFailureAction {
    RETRY_SAME_TRACK,
    SKIP_TRACK,
    PAUSE
}

internal data class PlaybackFailureDecision(
    val action: PlaybackFailureAction,
    val delayMs: Long = 0L,
    val tryAnotherHost: Boolean = false
)

/** Applies the legacy stream retry and consecutive-failure limits to service-owned playback. */
internal class PlaybackFailurePolicy {
    private var streamRetries = 0
    private var consecutiveFailures = 0

    fun onTrackSelected() {
        streamRetries = 0
    }

    fun onPlaybackReady(stable: Boolean = true) {
        if (stable) streamRetries = 0
        consecutiveFailures = 0
    }

    fun onStreamFailure(hasInternet: Boolean, failedMirror: Boolean = false): PlaybackFailureDecision {
        if (streamRetries < MAX_STREAM_RETRIES) {
            streamRetries += 1
            return PlaybackFailureDecision(
                PlaybackFailureAction.RETRY_SAME_TRACK,
                tryAnotherHost = failedMirror && streamRetries == 1
            )
        }
        streamRetries = 0
        consecutiveFailures += 1
        if (shouldPause(hasInternet, pauseAtThreeWhenOffline = true)) {
            return PlaybackFailureDecision(PlaybackFailureAction.PAUSE)
        }
        return PlaybackFailureDecision(PlaybackFailureAction.SKIP_TRACK, skipDelayMs())
    }

    fun onResolutionFailure(): PlaybackFailureDecision {
        consecutiveFailures += 1
        if (consecutiveFailures >= RESOLUTION_FAILURE_LIMIT) {
            return PlaybackFailureDecision(PlaybackFailureAction.PAUSE)
        }
        return PlaybackFailureDecision(PlaybackFailureAction.SKIP_TRACK, RESOLUTION_SKIP_DELAY_MS)
    }

    private fun shouldPause(hasInternet: Boolean, pauseAtThreeWhenOffline: Boolean): Boolean =
        consecutiveFailures >= PLAYBACK_FAILURE_LIMIT ||
            (pauseAtThreeWhenOffline && consecutiveFailures >= OFFLINE_FAILURE_LIMIT && !hasInternet)

    private fun skipDelayMs(): Long = (BASE_SKIP_DELAY_MS * consecutiveFailures).coerceIn(
        BASE_SKIP_DELAY_MS,
        MAX_SKIP_DELAY_MS
    )

    private companion object {
        const val MAX_STREAM_RETRIES = 2
        const val OFFLINE_FAILURE_LIMIT = 3
        const val PLAYBACK_FAILURE_LIMIT = 5
        const val RESOLUTION_FAILURE_LIMIT = 3
        const val BASE_SKIP_DELAY_MS = 400L
        const val MAX_SKIP_DELAY_MS = 2_000L
        const val RESOLUTION_SKIP_DELAY_MS = 600L
    }
}

/** Selection and queue entry captured before a suspend point. A metadata refresh may
 * replace the object in place. An unrelated append must not interrupt the active entry. */
internal class PlaybackLoadTarget(
    private val generation: Long,
    private val index: Int,
    private val entry: SongItem?,
    private val revision: Long
) {
    fun matches(currentGeneration: Long, currentIndex: Int, queue: List<SongItem>, currentRevision: Long): Boolean {
        if (generation != currentGeneration) return false
        val selected = entry ?: return true // Direct playback outside the queue.
        val current = queue.getOrNull(currentIndex) ?: return false
        if (currentIndex == index && current === selected) return true
        if (revision == currentRevision) return currentIndex == index && selected.sameTrackAs(current)
        // Follow a moved object only when its former slot no longer contains that same object.
        return current === selected && queue.getOrNull(index) !== selected
    }
}

internal object PlaybackPolicy {
    fun shouldResolveLosslessOnRetry(isRetry: Boolean): Boolean = !isRetry

    fun previousWarmupIndex(currentIndex: Int): Int? = (currentIndex - 1).takeIf { it >= 0 }

    fun mayWarmPreviousTrack(currentIndex: Int, unmetered: Boolean, offlineOnly: Boolean, dataSaver: Boolean): Boolean =
        currentIndex > 0 && unmetered && !offlineOnly && !dataSaver

    fun isCurrentPreparation(
        requestGeneration: Long,
        currentGeneration: Long,
        requestQueueGeneration: Long,
        currentQueueGeneration: Long,
        requestSongId: Long,
        currentSongId: Long?,
        nextSongStillQueued: Boolean
    ): Boolean = requestGeneration == currentGeneration &&
        requestQueueGeneration == currentQueueGeneration && requestSongId == currentSongId &&
        nextSongStillQueued

    fun mayPrepareNext(
        remote: Boolean,
        ready: Boolean,
        playWhenReady: Boolean,
        bufferedDurationMs: Long,
        remainingDurationMs: Long
    ): Boolean {
        if (!ready || !playWhenReady) return false
        if (!remote) return true
        val reserve = if (remainingDurationMs > 0) {
            minOf(15_000L, remainingDurationMs)
        } else {
            15_000L
        }
        return bufferedDurationMs >= reserve
    }

    fun canCrossfade(
        incomingReady: Boolean,
        bufferedDurationMs: Long,
        fadeDurationMs: Long,
        remainingIncomingMs: Long
    ): Boolean {
        if (!incomingReady || fadeDurationMs <= 0 || remainingIncomingMs == 0L) return false
        val reserve = (fadeDurationMs + 5_000L).coerceIn(5_000L, 12_500L)
        if (remainingIncomingMs < 0L) return bufferedDurationMs >= reserve
        return bufferedDurationMs >= reserve || bufferedDurationMs >= (remainingIncomingMs - 150L).coerceAtLeast(1L)
    }
}
