package com.lumen.audio.ui.player

import com.lumen.audio.data.lyrics.LyricWord
import com.lumen.audio.data.lyrics.LyricLine

/** Remove reading aids from video exports while preserving source lyrics and timing. */
internal fun List<LyricLine>.withoutRomanizationForVideoExport(): List<LyricLine> = map { line ->
    line.copy(
        backgroundVocals = line.backgroundVocals.withoutRomanizationForVideoExport(),
        romanizedContent = null,
        romanizedWords = emptyList()
    )
}

/** Convert the user's lyric clock to media time once for both preview and export. */
internal fun List<LyricLine>.forLyricsStudio(offsetMs: Long): List<LyricLine> {
    val offset = offsetMs.coerceIn(-5_000L, 5_000L)
    if (offset == 0L) return withoutRomanizationForVideoExport()
    fun shift(time: Long) = (time - offset).coerceAtLeast(0L)
    fun shiftWord(word: LyricWord): LyricWord {
        val start = shift(word.absoluteStartTimeMs)
        return word.copy(absoluteStartTimeMs = start,
            durationMs = (shift(word.absoluteStartTimeMs + word.durationMs) - start).coerceAtLeast(0L))
    }
    return map { line ->
        line.copy(
            startTimeMs = shift(line.startTimeMs),
            endTimeMs = if (line.endTimeMs > 0L) shift(line.endTimeMs) else 0L,
            words = line.words.map(::shiftWord),
            backgroundWords = line.backgroundWords.map(::shiftWord),
            backgroundVocals = line.backgroundVocals.forLyricsStudio(offset),
            romanizedContent = null,
            romanizedWords = emptyList()
        )
    }
}
