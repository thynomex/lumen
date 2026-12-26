package com.lumen.audio.data.lyrics

import java.text.Normalizer

// Allow small rounding differences between copies of a cue. Compare with the first kept start.
private const val DUPLICATE_WINDOW_MS = 20L
private val invisible = Regex("[\u200B\u2060\uFEFF]")
private val spaces = Regex("[\\p{Zs}\\t]+")

private fun comparisonText(text: String): String = Normalizer.normalize(
    spaces.replace(invisible.replace(text, ""), " ").trim(), Normalizer.Form.NFC
)

/** Input is in playback order. Preserve original spelling and all timed word ranges. */
internal fun cleanSyncedLines(lines: List<LyricLine>): List<LyricLine> {
    if (lines.isEmpty()) return lines
    val output = ArrayList<LyricLine>(lines.size)
    val lastIndex = HashMap<LyricLine, Int>()
    var changed = false
    for (source in lines) {
        if (source.isInterlude || source.isWordByWord || source.words.isNotEmpty() || source.content.isBlank()) {
            output.add(source)
            continue
        }
        var line = source
        // An untimed echo directly below a timed LRC cue becomes part of its multiline text.
        if ('\n' in source.content) {
            var previous: String? = null
            val text = source.content.lineSequence().filter { part ->
                val key = comparisonText(part)
                val keep = key.isEmpty() || key != previous
                previous = key
                keep
            }.joinToString("\n")
            if (text != source.content) {
                line = source.copy(content = text)
                changed = true
            }
        }
        // Include speaker, role, backing vocals and romanization in the identity. Translations
        // can separate duplicate rows, so adjacent comparisons alone are insufficient.
        val key = line.copy(startTimeMs = 0, endTimeMs = 0, content = comparisonText(line.content))
        val index = lastIndex[key]
        if (index != null && line.startTimeMs - output[index].startTimeMs in 0L..DUPLICATE_WINDOW_MS) {
            val first = output[index]
            if (line.endTimeMs > line.startTimeMs && line.endTimeMs > first.endTimeMs) {
                output[index] = first.copy(endTimeMs = line.endTimeMs)
            }
            changed = true
        } else {
            lastIndex[key] = output.size
            output.add(line)
        }
    }
    return if (changed) output else lines
}
