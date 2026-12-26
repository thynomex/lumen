package com.lumen.audio.data.lyrics

import android.content.Context
import androidx.annotation.Keep
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

object OfflineLyricsStorage {
    private const val MAX_BYTES = 8_388_608
    @Keep
    private data class Snapshot(
        @SerializedName("version") val version: Int = 1,
        @SerializedName("result") val result: LyricsResult,
        @SerializedName("lines") val lines: JsonArray
    )
    private val gson = com.lumen.audio.util.SharedJson.gson
    private val WHITESPACE_REGEX = Regex("\\s+")
    fun trackKey(videoId: String?, artist: String, title: String): String =
        videoId?.trim()?.takeIf { it.isNotEmpty() }?.let { "video:$it" }
            ?: listOf(artist, title).joinToString("|") {
                Normalizer.normalize(it.trim().lowercase(Locale.ROOT), Normalizer.Form.NFC).replace(WHITESPACE_REGEX, " ")
            }
    internal fun filename(trackKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(trackKey.toByteArray(Charsets.UTF_8))
        val hex = "0123456789abcdef"
        return buildString(69) {
            digest.forEach { byte -> val value = byte.toInt() and 255; append(hex[value ushr 4]); append(hex[value and 15]) }
            append(".json")
        }
    }

    suspend fun saveForOffline(context: Context, trackKey: String, result: LyricsResult) = withContext(Dispatchers.IO) {
        save(File(context.applicationContext.filesDir, "offline_lyrics"), trackKey, result)
    }
    fun loadOffline(context: Context, trackKey: String): LyricsResult? =
        load(File(context.applicationContext.filesDir, "offline_lyrics"), trackKey)

    @Synchronized internal fun save(directory: File, key: String, result: LyricsResult) {
        if (!result.hasLyrics()) return
        directory.mkdirs()
        val target = File(directory, filename(key))
        val temp = File.createTempFile("snapshot-", ".tmp", directory)
        try {
            val lines = result.prepareParsedLines().parsedLines.orEmpty()
            val bytes = gson.toJson(Snapshot(result = result, lines = encodeLines(lines))).toByteArray(Charsets.UTF_8)
            if (bytes.size > MAX_BYTES) return
            // A cache hit should not rewrite and fsync the same snapshot on every lyrics request.
            if (target.isFile && target.length() == bytes.size.toLong()) {
                val existing = target.inputStream().use { it.readBytes() }
                if (existing.contentEquals(bytes)) return
            }
            FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }
    @Synchronized internal fun load(directory: File, key: String): LyricsResult? = try {
        val file = File(directory, filename(key))
        if (!file.isFile || file.length() > MAX_BYTES) null else {
            val snapshot = gson.fromJson(file.readText(), Snapshot::class.java)
            snapshot?.takeIf { it.version == 1 }?.result?.takeIf { it.hasLyrics() }?.prepareParsedLines { raw ->
                // Older snapshots can include untimed head paragraphs or lack LRC speaker tags.
                // Recover this information from the saved source before comparing the rows.
                if (raw != null && !snapshot.result.isWordByWord && legacyMarkup.containsMatchIn(raw)) {
                    val parsed = LrcParser.parseWithTiming(raw)
                    if (parsed.isSynced && parsed.lines.isNotEmpty()) return@prepareParsedLines parsed
                }
                LrcParser.ParsedLyrics(decodeLines(snapshot.lines), snapshot.result.isSynced)
            }
        }
    } catch (_: Exception) { null }

    private val legacyMarkup = Regex("""<(?:[\w.-]+:)?(?:head|metadata)\b|]\s*v[12]:|\[bg:""")

    private fun encodeLines(lines: List<LyricLine>): JsonArray = JsonArray().apply {
        lines.forEach { line -> add(JsonObject().apply {
            addProperty("start", line.startTimeMs); addProperty("end", line.endTimeMs); addProperty("text", line.content)
            addProperty("interlude", line.isInterlude); addProperty("wordByWord", line.isWordByWord)
            addProperty("background", line.isBackground); addProperty("agent", line.agent); addProperty("romanized", line.romanizedContent)
            add("backgroundVocals", encodeLines(line.backgroundVocals))
            add("words", JsonArray().apply { line.words.forEach { word -> add(JsonObject().apply {
                addProperty("text", word.text); addProperty("start", word.absoluteStartTimeMs); addProperty("duration", word.durationMs)
                addProperty("first", word.charRange.first); addProperty("last", word.charRange.last)
            }) } })
        }) }
    }
    private fun decodeLines(lines: JsonArray): List<LyricLine> = lines.map { element ->
        val line = element.asJsonObject
        fun optional(key: String) = line[key]?.takeUnless { it.isJsonNull }?.asString
        LyricLine(line["start"].asLong, line["text"].asString, line["interlude"].asBoolean, line["wordByWord"].asBoolean,
            line.getAsJsonArray("words").map { it.asJsonObject.let { w -> LyricWord(w["text"].asString, w["start"].asLong,
                w["duration"].asLong, w["first"].asInt..w["last"].asInt) } }, line["end"].asLong,
            line["background"].asBoolean, optional("agent"), decodeLines(line.getAsJsonArray("backgroundVocals")), optional("romanized"))
    }
}
