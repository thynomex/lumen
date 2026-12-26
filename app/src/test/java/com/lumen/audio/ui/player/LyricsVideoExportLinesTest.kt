package com.lumen.audio.ui.player

import com.lumen.audio.data.lyrics.LyricLine
import com.lumen.audio.data.lyrics.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsVideoExportLinesTest {
    @Test fun removesRomanizationRecursivelyAndKeepsLyricsAndTiming() {
        val word = LyricWord("hello", 120L, 300L, 0..4)
        val backing = LyricLine(
            startTimeMs = 500L,
            content = "backing",
            romanizedContent = "bakking",
            romanizedWords = listOf(word)
        )
        val source = LyricLine(
            startTimeMs = 100L,
            content = "原文",
            isWordByWord = true,
            words = listOf(word),
            endTimeMs = 450L,
            romanizedContent = "genbun",
            romanizedWords = listOf(word),
            backgroundVocals = listOf(backing)
        )

        val exported = listOf(source).withoutRomanizationForVideoExport().single()

        assertEquals(source.content, exported.content)
        assertEquals(source.startTimeMs, exported.startTimeMs)
        assertEquals(source.endTimeMs, exported.endTimeMs)
        assertEquals(source.words, exported.words)
        assertEquals(null, exported.romanizedContent)
        assertEquals(emptyList<LyricWord>(), exported.romanizedWords)
        assertEquals(null, exported.backgroundVocals.single().romanizedContent)
        assertEquals(emptyList<LyricWord>(), exported.backgroundVocals.single().romanizedWords)
    }
}
