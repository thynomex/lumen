package com.lumen.audio.data.lyrics

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale

internal enum class LyricsFileFormat(val label: String, val extension: String) {
    LRC("LRC", "lrc"), TTML("TTML", "ttml"), SRT("SRT", "srt"), VTT("WebVTT", "vtt"),
    TXT("Plain text", "txt"), TXT_TIMED("Plain text + timestamps", "txt"),
    JSON("JSON", "json"), QRC("QRC", "qrc");

    fun encode(source: String, parsed: LrcParser.ParsedLyrics): String {
        if (this == JSON) return JsonObject().apply { addProperty("lyrics", source) }.toString()
        val lines = parsed.lines.filterNot { it.isInterlude }
        if (this == TXT) return lines.joinToString("\n") { it.content }
        require(parsed.isSynced && lines.isNotEmpty()) { "This format requires timed lyrics" }
        fun end(index: Int): Long {
            val line = lines[index]
            return line.endTimeMs.takeIf { it > line.startTimeMs }
                ?: lines.getOrNull(index + 1)?.startTimeMs?.takeIf { it > line.startTimeMs }
                ?: line.words.maxOfOrNull { it.absoluteStartTimeMs + it.durationMs }?.takeIf { it > line.startTimeMs }
                ?: (line.startTimeMs + 5_000)
        }
        return when (this) {
            TXT_TIMED -> lines.joinToString("\n") { line ->
                val seconds = line.startTimeMs.coerceAtLeast(0) / 1000
                "[%02d:%02d] %s".format(Locale.ROOT, seconds / 60, seconds % 60, line.content)
            }
            TTML -> buildString {
                append("<tt xmlns=\"http://www.w3.org/ns/ttml\" xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\"><body><div>\n")
                lines.forEachIndexed { i, line ->
                    append("<p begin=\"").append(line.startTimeMs).append("ms\" end=\"").append(end(i)).append("ms\"")
                    line.agent?.let { append(" ttm:agent=\"").append(xml(it)).append('"') }
                    if (line.isBackground) append(" ttm:role=\"x-bg\"")
                    append('>').append(timedText(line) { word -> "<span begin=\"${word.absoluteStartTimeMs}ms\" end=\"${word.absoluteStartTimeMs + word.durationMs}ms\">${xml(word.text)}</span>" })
                    for (bg in line.backgroundVocals) {
                        append("<span ttm:role=\"x-bg\" begin=\"").append(bg.startTimeMs).append("ms\" end=\"").append(bg.endTimeMs).append("ms\">")
                        append(timedText(bg) { word -> "<span begin=\"${word.absoluteStartTimeMs}ms\" end=\"${word.absoluteStartTimeMs + word.durationMs}ms\">${xml(word.text)}</span>" })
                        append("</span>")
                    }
                    append("</p>\n")
                }
                append("</div></body></tt>")
            }
            SRT, VTT -> (if (this == VTT) "WEBVTT\n\n" else "") +
                lines.mapIndexed { i, line ->
                    val decimal = if (this == VTT) '.' else ','
                    "${i + 1}\n${clock(line.startTimeMs, decimal)} --> ${clock(end(i), decimal)}\n${line.content}"
                }.joinToString("\n\n")
            LRC -> lines.joinToString("\n") { line ->
                "[${lrcTime(line.startTimeMs)}]" + timedText(line, escape = false) { word -> "<${lrcTime(word.absoluteStartTimeMs)}>${word.text}" }
            }
            QRC -> lines.mapIndexed { i, line ->
                "[${line.startTimeMs},${end(i) - line.startTimeMs}]" +
                    timedText(line, escape = false) { word -> "${word.text}(${word.absoluteStartTimeMs},${word.durationMs})" }
            }.joinToString("\n")
        }
    }

    private fun timedText(line: LyricLine, escape: Boolean = true, format: (LyricWord) -> String): String = buildString {
        var cursor = 0
        fun literal(value: String) = if (escape) xml(value) else value
        for (word in line.words) {
            val range = word.charRange
            if (range.first < cursor || range.last !in range.first until line.content.length) continue
            append(literal(line.content.substring(cursor, range.first))).append(format(word))
            cursor = range.last + 1
        }
        append(literal(line.content.substring(cursor)))
    }

    companion object {
        const val MAX_CHARS = 524_288
        fun exportOptions(isSynced: Boolean): List<LyricsFileFormat> = if (isSynced) {
            entries.toList()
        } else {
            listOf(TXT, JSON)
        }

        private val cue = Regex("""(?m)^\s*((?:\d+:)?\d{2}:\d{2}[.,]\d{3})\s+-->\s+((?:\d+:)?\d{2}:\d{2}[.,]\d{3})[^\n]*\n""")
        private fun xml(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        private fun lrcTime(ms: Long) = "%02d:%02d.%03d".format(Locale.ROOT, ms / 60_000, ms / 1000 % 60, ms % 1000)
        private fun clock(ms: Long, decimal: Char) = "%02d:%02d:%02d%c%03d".format(Locale.ROOT, ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, decimal, ms % 1000)

        fun unwrapJson(raw: String): String? {
            fun lyric(element: JsonElement, depth: Int): String? {
                if (depth > 8) return null
                if (element.isJsonPrimitive && element.asJsonPrimitive.isString) return element.asString
                if (element.isJsonArray) return element.asJsonArray.firstNotNullOfOrNull { lyric(it, depth + 1) }
                if (!element.isJsonObject) return null
                val obj = element.asJsonObject
                return sequenceOf("ttml", "richSyncLyrics", "syncedLyrics", "lyrics", "lrc", "qrc", "plainLyrics", "data", "result")
                    .firstNotNullOfOrNull { key -> obj.get(key)?.let { lyric(it, depth + 1) } }
            }
            return runCatching { lyric(JsonParser.parseString(raw), 0) }.getOrNull()
        }

        fun subtitleLines(raw: String): List<LyricLine>? {
            if ("-->" !in raw) return null
            val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
            fun ms(time: String): Long = time.replace(',', '.').split(':').fold(0.0) { acc, part -> acc * 60 + part.toDouble() }.times(1000).let(Math::round)
            val lines = normalized.split(Regex("\n[ \t]*\n")).mapNotNull { block ->
                val match = cue.find(block) ?: return@mapNotNull null
                val content = block.substring(match.range.last + 1).replace(Regex("<[^>]+>"), "").trim()
                if (content.isEmpty()) return@mapNotNull null
                val start = ms(match.groupValues[1])
                val finish = ms(match.groupValues[2])
                if (finish <= start) null else LyricLine(start, content, endTimeMs = finish)
            }.sortedBy { it.startTimeMs }
            return lines.takeIf { it.isNotEmpty() }
        }
    }
}
