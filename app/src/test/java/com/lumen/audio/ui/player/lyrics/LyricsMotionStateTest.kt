package com.lumen.audio.ui.player.lyrics

import androidx.compose.ui.text.style.TextAlign
import com.lumen.audio.data.lyrics.LyricLine
import com.lumen.audio.data.lyrics.LyricWord
import com.lumen.audio.ui.player.forLyricsStudio
import com.lumen.audio.util.computeLyricsVideoClipWindow
import org.junit.Assert.*
import org.junit.Test

class LyricsMotionStateTest {
    @Test fun groupDoesNotConsumeASoloSlot() {
        val lines = listOf("v1000", "first", "second", "third", "first").mapIndexed { i, id ->
            LyricLine(i * 100L, "line", agent = id)
        }
        assertEquals(listOf(TextAlign.Center, TextAlign.Start, TextAlign.End, TextAlign.Center, TextAlign.Start),
            resolveSingerAlignments(lines))
        assertEquals(listOf(TextAlign.Center, TextAlign.End, TextAlign.Start, TextAlign.Center),
            resolveSingerAlignments(listOf("v3", "v2", "v1", "v1000").map { LyricLine(0L, "line", agent = it) }))
    }

    @Test fun overlapPreservesFocusAndInterruptsScrollFromItsCurrentPosition() {
        val lines = listOf(
            LyricLine(0L, "A", endTimeMs = 1_200L),
            LyricLine(1_000L, "B", endTimeMs = 1_300L),
            LyricLine(1_350L, "C")
        )
        val timeline = LyricsMotionTimeline(lines)
        assertEquals(-1, timeline.activeIndexAt(-1L))
        assertEquals(0, timeline.activeIndexAt(1_100L))
        assertTrue(timeline.isSweeping(1, 1_100L))
        assertEquals(1, timeline.activeIndexAt(1_200L))
        assertEquals(2, timeline.activeIndexAt(1_350L))
        fun scroll(position: Long) = timeline.scrollOffsetPxAt(position, floatArrayOf(0f, 120f, 240f), 0f, 185f)
        val interruption = scroll(1_350L)
        assertTrue(interruption > 0f && interruption < 120f)
        assertEquals(interruption, scroll(1_349L), 2f)
        assertEquals(185f, scroll(3_000L), 0.0001f)
        assertEquals(interruption, scroll(1_350L), 0f)
        assertEquals(0f, scroll(0L), 0f)
    }

    @Test fun backingKeepsItsOwnTimingDuringSeekAndOffset() {
        val nested = LyricLine(1_400L, "B", endTimeMs = 2_600L, isBackground = true)
        val lead = LyricLine(1_000L, "A", words = listOf(LyricWord("A", 1_100L, 400L)),
            isWordByWord = true, backgroundVocals = listOf(nested))
        val shifted = listOf(lead).forLyricsStudio(250L)
        val merged = mergeBackgroundVocalLines(shifted).single()
        assertEquals(750L, merged.startTimeMs)
        assertEquals(850L, merged.words.single().absoluteStartTimeMs)
        assertEquals("B", merged.backgroundContent)
        val parts = parseLyricLineParts(merged, merged.startTimeMs, 3_000L)
        assertEquals(1_150L, parts.bgStartMs)
        assertEquals(2_350L, parts.bgEndMs)
        val timeline = LyricsMotionTimeline(listOf(merged))
        val output = FloatArray(2)
        fun evaluate(position: Long): List<Float> {
            timeline.bgVocalStateAt(position, parts.bgStartMs, parts.bgEndMs, false, output)
            return output.toList()
        }
        assertEquals(listOf(0f, 0f), evaluate(700L))
        val entering = evaluate(880L)
        assertTrue(entering.all { it > 0f && it < 1f })
        assertEquals(listOf(1f, 1f), evaluate(1_800L))
        assertTrue(evaluate(2_850L).first() in 0.01f..0.99f)
        assertEquals(listOf(0f, 0f), evaluate(3_300L))
        assertEquals(entering, evaluate(880L))
        assertEquals(1_400L, lead.backgroundVocals.single().startTimeMs)
    }

    @Test fun clipHonorsLongBackingAndSongEnd() {
        val first = LyricLine(1_000L, "A", backgroundVocals = listOf(
            LyricLine(1_500L, "B", endTimeMs = 7_000L, isBackground = true)))
        val lines = listOf(first, LyricLine(2_000L, "C"))
        assertEquals(7_600L, computeLyricsVideoClipWindow(listOf(first), lines, 12_000L).endMs)
        assertEquals(1_100L, computeLyricsVideoClipWindow(listOf(first), lines, 1_100L).endMs)
    }
}
