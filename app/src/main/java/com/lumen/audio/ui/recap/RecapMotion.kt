// Scene lengths adapted for Lumen from SpatialFlow 1.8.4 RecapMotion.kt (Apache 2.0).
package com.lumen.audio.ui.recap

import java.util.Calendar
import java.util.TimeZone

internal enum class RecapScene(val lengthMs: Long) {
    Opening(3000),
    Time(1800),
    Plays(3800),
    Tracks(6800),
    Discovery(6000),
    TopSong(2600),
    Countdown(4800),
    TopArtist(6200),
    Artists(2000),
    Albums(4600),
    Peak(4400),
    Streak(4800),
    Summary(4700);

    val startMs: Long get() = RecapMotion.starts[ordinal]
}

internal object RecapMotion {
    const val fps = 60
    val starts = LongArray(RecapScene.entries.size)
    val durationMs = RecapScene.entries.fold(0L) { at, scene ->
        starts[scene.ordinal] = at
        at + scene.lengthMs
    }
    val frames = (durationMs * fps / 1000).toInt()
    fun at(ms: Long) = RecapScene.entries.last { ms.coerceAtLeast(0) >= it.startMs }
    fun ptsNs(frame: Int) = frame * 1_000_000_000L / fps
    fun yearBounds(year: Int, zone: TimeZone): Pair<Long, Long> {
        val date = Calendar.getInstance(zone).apply { clear(); set(year, Calendar.JANUARY, 1) }
        val start = date.timeInMillis
        date.add(Calendar.YEAR, 1)
        return start to date.timeInMillis
    }
}
