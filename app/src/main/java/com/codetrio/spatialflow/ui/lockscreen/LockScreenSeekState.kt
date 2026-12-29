package com.codetrio.spatialflow.ui.lockscreen

/**
 * Decides which progress fraction the lock screen seek bar shows.
 *
 * While the user drags, playback progress is ignored. After release the bar keeps the requested
 * target until playback reports a position near it (or [settleTimeoutMs] passes), so late progress
 * updates from before the seek cannot pull the thumb back.
 */
class LockScreenSeekState(
    private val settleToleranceMs: Long = 1_500L,
    private val settleTimeoutMs: Long = 1_200L,
) {
    var isDragging: Boolean = false
        private set

    private var dragFraction = 0f
    private var pendingTargetMs = NO_TARGET
    private var pendingSinceMs = 0L

    fun startDrag(fraction: Float) {
        isDragging = true
        dragFraction = fraction.coerceIn(0f, 1f)
        pendingTargetMs = NO_TARGET
    }

    fun drag(fraction: Float) {
        if (isDragging) dragFraction = fraction.coerceIn(0f, 1f)
    }

    /** Ends the gesture and returns the position to seek to, or null when the duration is unknown. */
    fun endDrag(durationMs: Long, nowMs: Long): Long? {
        if (!isDragging) return null
        isDragging = false
        if (durationMs <= 0L) return null
        val target = (dragFraction * durationMs).toLong().coerceIn(0L, durationMs)
        pendingTargetMs = target
        pendingSinceMs = nowMs
        return target
    }

    fun cancelDrag() {
        isDragging = false
    }

    fun displayFraction(positionMs: Long, durationMs: Long, nowMs: Long): Float {
        if (isDragging) return dragFraction
        if (durationMs <= 0L) return 0f
        if (pendingTargetMs != NO_TARGET) {
            val landed = kotlin.math.abs(positionMs - pendingTargetMs) <= settleToleranceMs
            val expired = nowMs - pendingSinceMs >= settleTimeoutMs
            if (landed || expired) {
                pendingTargetMs = NO_TARGET
            } else {
                return (pendingTargetMs.toFloat() / durationMs).coerceIn(0f, 1f)
            }
        }
        return (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    }

    private companion object {
        const val NO_TARGET = -1L
    }
}

/** Formats a playback position as `m:ss` or `h:mm:ss`. */
fun formatLockScreenTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    val ss = seconds.toString().padStart(2, '0')
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:$ss"
    } else {
        "$minutes:$ss"
    }
}
