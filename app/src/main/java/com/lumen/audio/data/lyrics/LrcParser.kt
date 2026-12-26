package com.lumen.audio.data.lyrics

import org.akanework.gramophone.logic.utils.LrcUtils
import org.akanework.gramophone.logic.utils.SemanticLyrics

/**
 * Parses lyrics content into a list of [LyricLine]s.
 * Delegate parsing to Gramophone's high-fidelity LrcUtils parser.
 */
object LrcParser {
    
    // Minimum gap (ms) between two lyric lines to insert an interlude marker
    private const val INTERLUDE_THRESHOLD_MS = 5000L

    // All formats and decoded offline snapshots pass through here before scoring or display.
    class ParsedLyrics(lines: List<LyricLine>, val isSynced: Boolean) {
        val lines = if (isSynced) cleanSyncedLines(lines) else lines
    }

    @JvmStatic
    fun parse(lrcContent: String?): List<LyricLine> = parseWithTiming(lrcContent).lines

    internal fun parseWithTiming(
        lrcContent: String?,
        parseSemantic: (String) -> SemanticLyrics? = { content ->
            LrcUtils.parseLyrics(content, null, PARSER_OPTIONS, null)
        }
    ): ParsedLyrics {
        if (lrcContent.isNullOrEmpty() || lrcContent.length > 1_048_576) {
            return ParsedLyrics(emptyList(), false)
        }

        val input = lrcContent.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (input.startsWith("{") || input.startsWith("[{")) {
            val payload = LyricsFileFormat.unwrapJson(input) ?: return ParsedLyrics(emptyList(), false)
            // Reject a second serialized envelope to keep malformed recursive input bounded.
            if (payload.trimStart().startsWith("{") || payload.trimStart().startsWith("[{")) return ParsedLyrics(emptyList(), false)
            return parseWithTiming(payload, parseSemantic)
        }
        LyricsFileFormat.subtitleLines(input)?.let { return ParsedLyrics(it, true) }
        if (TtmlParser.isTtml(lrcContent)) {
            val lines = TtmlParser.parse(lrcContent)
            return ParsedLyrics(lines, lines.any { it.startTimeMs > 0 || it.endTimeMs > 0 || it.words.isNotEmpty() })
        }
        if (QrcParser.isQrc(lrcContent)) {
            val lines = QrcParser.parse(lrcContent)
            return ParsedLyrics(lines, lines.isNotEmpty())
        }

        // Use Gramophone's robust parser options: trim=true, multiLine=true
        val semanticLyrics = try {
            parseSemantic(lrcContent)
        } catch (e: Exception) {
            null
        } ?: return ParsedLyrics(emptyList(), false)

        val parsedLines = mutableListOf<LyricLine>()
        if (semanticLyrics is SemanticLyrics.SyncedLyrics) {
            for (line in semanticLyrics.text) {
                val words = line.words?.map { word ->
                    val wordText = if (word.charRange.first in 0 until line.text.length &&
                        word.charRange.last in 0 until line.text.length &&
                        word.charRange.first <= word.charRange.last) {
                        line.text.substring(word.charRange)
                    } else {
                        ""
                    }
                    val duration = (word.endInclusive?.toLong()?.minus(word.begin.toLong()))?.coerceAtLeast(0L) ?: 0L
                    LyricWord(
                        text = wordText,
                        absoluteStartTimeMs = word.begin.toLong(),
                        durationMs = duration,
                        charRange = word.charRange
                    )
                } ?: emptyList()

                parsedLines.add(
                    LyricLine(
                        startTimeMs = line.start.toLong(),
                        content = line.text,
                        isInterlude = false,
                        isWordByWord = words.isNotEmpty(),
                        words = words,
                        agent = line.speaker?.let { speaker ->
                            when {
                                speaker.isVoice2 -> "v2"
                                speaker.isGroup -> "group"
                                else -> "v1"
                            }
                        },
                        isBackground = line.speaker?.isBackground == true,
                        endTimeMs = if (!line.endIsImplicit) line.end.toLong() else 0L
                    )
                )
            }
        } else if (semanticLyrics is SemanticLyrics.UnsyncedLyrics) {
            // Unsynced lyrics (plain lyrics)
            for (line in semanticLyrics.unsyncedText) {
                parsedLines.add(
                    LyricLine(
                        startTimeMs = 0L,
                        content = line.first,
                        isInterlude = false,
                        isWordByWord = false,
                        words = emptyList()
                    )
                )
            }
        }

        parsedLines.sort()

        // Insert interlude markers for instrumental gaps
        return ParsedLyrics(insertInterludes(parsedLines), semanticLyrics is SemanticLyrics.SyncedLyrics)
    }

    private val PARSER_OPTIONS = LrcUtils.LrcParserOptions(trim = true, multiLine = true, errorText = null)

    private fun insertInterludes(sorted: List<LyricLine>): List<LyricLine> {
        if (sorted.size < 2) return sorted

        val result = mutableListOf<LyricLine>()

        for (i in sorted.indices) {
            val current = sorted[i]

            // Skip empty lines (they're essentially interludes already in LRC)
            if (current.content.isEmpty() && i > 0) {
                val nextTime = if (i + 1 < sorted.size) sorted[i + 1].startTimeMs else current.startTimeMs
                val prevTime = sorted[i - 1].startTimeMs
                if (nextTime - prevTime > INTERLUDE_THRESHOLD_MS) {
                    result.add(LyricLine(current.startTimeMs, "♪", true))
                    continue
                }
                continue
            }

            result.add(current)

            // Check gap to next line
            if (i + 1 < sorted.size) {
                val gap = sorted[i + 1].startTimeMs - current.startTimeMs
                if (gap > INTERLUDE_THRESHOLD_MS && sorted[i + 1].content.isNotEmpty()) {
                    val padding = (gap / 3).coerceAtMost(3500)
                    val interludeTime = current.startTimeMs + padding
                    result.add(LyricLine(interludeTime, "♪", true))
                }
            }
        }

        return result
    }
}
