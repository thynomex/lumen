package com.lumen.audio.data.lyrics.providers

import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.data.lyrics.LyricsCompleteness
import com.lumen.audio.data.lyrics.TrackMetadata
import com.lumen.audio.data.lyrics.TtmlParser
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal object PublicLyricsPayload {
    fun string(value: JsonObject, vararg names: String): String? = names.firstNotNullOfOrNull { name -> value.get(name)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() } }
    fun number(value: JsonObject, vararg names: String): Double? = string(value, *names)?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
    private fun escape(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun parse(raw: String, provider: String, track: TrackMetadata): LyricsResult? = runCatching {
        if (raw.length > 1_048_576 || raw.contains("<html", true)) return null
        val trimmed = raw.trimStart()
        if (trimmed.startsWith("<") && TtmlParser.isTtml(raw) || Regex("^\\[\\d+(?::|,)").containsMatchIn(trimmed)) {
            return LyricsResult(syncedLyrics = raw, providerName = provider, matchedTitle = track.cleanedTitle, matchedArtist = track.cleanedArtist).prepareParsedLines()
        }
        fromJson(JsonParser.parseString(raw), provider, track, 0)
    }.getOrNull()

    private fun fromJson(element: JsonElement, provider: String, track: TrackMetadata, depth: Int): LyricsResult? {
        if (depth > 8) return null
        if (element.isJsonArray) {
            var best: LyricsResult? = null
            for (item in element.asJsonArray) {
                val candidate = fromJson(item, provider, track, depth + 1) ?: continue
                val current = best
                if (current == null || LyricsCompleteness.isStrictlyMoreComplete(candidate, current) ||
                    (!LyricsCompleteness.isStrictlyMoreComplete(current, candidate) && syncTier(candidate) > syncTier(current))) {
                    best = candidate
                }
            }
            return best
        }
        if (!element.isJsonObject) return null
        val value = element.asJsonObject
        if (value.get("success")?.takeIf { it.isJsonPrimitive }?.asString == "false") return null
        val nested = value.get("data") ?: value.get("result")
        if (nested != null && !nested.isJsonNull && (nested.isJsonObject || nested.isJsonArray)) fromJson(nested, provider, track, depth + 1)?.let { return it }
        var synced = string(value, "ttml", "richSyncLyrics", "syncedLyrics", "synced", "lrc", "qrc")
        var plain = string(value, "plainLyrics", "plainLyric", "plain")
        val lyrics = value.get("lyrics")
        if (synced == null && lyrics?.isJsonPrimitive == true) synced = lyrics.asString
        if (synced == null && lyrics?.isJsonArray == true) synced = structuredLyrics(value, lyrics.asJsonArray.toList())
        if (synced.isNullOrBlank() && plain.isNullOrBlank()) return null
        if (plain != null && TtmlParser.isTtml(plain)) { if (synced.isNullOrBlank()) synced = plain; plain = null }
        return LyricsResult(
            syncedLyrics = synced,
            plainLyrics = plain,
            providerName = provider,
            matchedTitle = string(value, "songTitle", "song", "title", "trackName") ?: track.cleanedTitle,
            matchedArtist = string(value, "artistName", "artist") ?: track.cleanedArtist,
            matchedAlbum = string(value, "albumName", "album") ?: track.album,
            matchedDuration = number(value, "durationSeconds", "duration")?.toFloat() ?: 0f
        ).prepareParsedLines().takeIf { it.parsedLines?.isNotEmpty() == true || !it.plainLyrics.isNullOrBlank() }
    }

    private fun syncTier(result: LyricsResult): Int =
        if (result.isWordByWord) 2 else if (result.isSynced) 1 else 0

    private fun structuredLyrics(root: JsonObject, elements: List<JsonElement>): String? {
        val type = string(root, "type")
        // YouLyPlus v2 uses milliseconds and nests syllables under each line.
        val grouped = elements.any { it.isJsonObject && it.asJsonObject.get("syllabus")?.isJsonArray == true }
        val flatWords = !grouped && (type.equals("Word", true) || type.equals("Syllable", true))
        return buildString {
            append("<tt><body><div>")
            var openLine = false
            for (element in elements) {
                if (!element.isJsonObject) continue
                val line = element.asJsonObject
                val text = string(line, "text", "words", "content") ?: ""
                val seconds = flatWords || line.has("startTime")
                val start = ((number(line, "time", "startTime", "start", "startTimeMs") ?: 0.0) * if (seconds) 1000 else 1).toLong()
                val end = number(line, "endTime", "end")?.let { (it * if (seconds) 1000 else 1).toLong() }
                    ?: (start + ((number(line, "duration", "durationMs") ?: 0.0) * if (seconds) 1000 else 1).toLong())
                val metadata = line.get("element")?.takeIf { it.isJsonObject }?.asJsonObject
                val agent = string(line, "agent", "speaker") ?: metadata?.let { string(it, "agent", "speaker") }
                val background = string(line, "isBackground") == "true" || metadata?.let { string(it, "isBackground", "background") } == "true"
                if (!flatWords || !openLine) {
                    append("<p begin=\"").append(start).append("ms\" end=\"").append(end).append("ms\"")
                    if (agent != null) append(" ttm:agent=\"").append(escape(agent)).append('"')
                    if (background) append(" ttm:role=\"x-bg\"")
                    append('>')
                    openLine = true
                }
                val syllables = (line.get("syllabus") ?: line.get("syllables") ?: line.get("words"))?.takeIf { it.isJsonArray }?.asJsonArray
                if (syllables != null && syllables.size() > 0) {
                    for (syllable in syllables) {
                        if (!syllable.isJsonObject) continue
                        val word = syllable.asJsonObject
                        val wordStart = ((number(word, "time", "startTime", "start") ?: 0.0) * if (seconds) 1000 else 1).toLong()
                        val wordEnd = number(word, "endTime", "end")?.let { (it * if (seconds) 1000 else 1).toLong() }
                            ?: wordStart + ((number(word, "duration") ?: 0.0) * if (seconds) 1000 else 1).toLong()
                        append("<span begin=\"").append(wordStart).append("ms\" end=\"").append(wordEnd).append("ms\">").append(escape(string(word, "text", "content") ?: "")).append("</span>")
                    }
                } else if (flatWords) {
                    append("<span begin=\"").append(start).append("ms\" end=\"").append(end).append("ms\">").append(escape(text)).append("</span>")
                } else append(escape(text))
                if (!flatWords || string(line, "isLineEnding") == "true") { append("</p>"); openLine = false }
            }
            if (openLine) append("</p>")
            append("</div></body></tt>")
        }
    }
}
