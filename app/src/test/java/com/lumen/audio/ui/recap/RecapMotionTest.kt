package com.lumen.audio.ui.recap

import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

class RecapMotionTest {
    @Test fun exactTimelineAndFrameBoundaries() {
        val expectedDurations = listOf(3000L, 1800L, 3800L, 6800L, 6000L, 2600L, 4800L, 6200L, 2000L, 4600L, 4400L, 4800L, 4700L)
        assertEquals(expectedDurations, RecapScene.entries.map { it.lengthMs })
        assertEquals(13, RecapScene.entries.size)
        assertEquals(55500L, RecapMotion.durationMs)
        assertEquals(3330, RecapMotion.frames)
        assertEquals(55_500_000_000L, RecapMotion.ptsNs(3330))
        for (scene in RecapScene.entries) {
            assertEquals(scene, RecapMotion.at(scene.startMs))
            assertEquals(scene, RecapMotion.at(scene.startMs + scene.lengthMs - 1))
        }
    }
    @Test fun localYearsMeetWithoutOverlapAndSummerTimeIsOneDay() {
        val zone = TimeZone.getTimeZone("America/New_York")
        assertEquals(RecapMotion.yearBounds(2026,zone).second, RecapMotion.yearBounds(2027,zone).first)
        val start = java.util.Calendar.getInstance(zone).apply { clear(); set(2026,2,7,12,0) }
        val times = List(3) { start.timeInMillis.also { start.add(java.util.Calendar.DAY_OF_YEAR,1) } }
        assertEquals(3, longestRecapStreak(times,zone))
    }
}
