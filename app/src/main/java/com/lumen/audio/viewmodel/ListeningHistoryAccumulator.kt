package com.lumen.audio.viewmodel

/** Monotonic listening time excludes pauses, buffering and seeks. No database work on each tick. */
internal class ListeningHistoryAccumulator(
    private val minimumMs: Long = 2_000L,
    private val flushIntervalMs: Long = 30_000L
) {
    private var playingSince: Long? = null
    private var elapsedMs = 0L
    private var persistedMs = 0L

    @Synchronized fun setPlaying(playing: Boolean, nowMs: Long) {
        playingSince?.let { elapsedMs += (nowMs - it).coerceAtLeast(0L) }
        playingSince = nowMs.takeIf { playing }
    }

    @Synchronized fun totalElapsedMs(nowMs: Long): Long =
        elapsedMs + (playingSince?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L)

    @Synchronized fun pendingDuration(nowMs: Long, force: Boolean = false): Long? {
        val total = totalElapsedMs(nowMs)
        return total.takeIf {
            it >= minimumMs && it > persistedMs && (force || it - persistedMs >= flushIntervalMs)
        }
    }

    @Synchronized fun markPersisted(durationMs: Long) { persistedMs = durationMs }
}
