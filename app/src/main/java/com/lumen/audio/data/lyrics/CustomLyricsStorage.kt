package com.lumen.audio.data.lyrics

import android.content.Context
import java.io.File

class CustomLyricsStorage(file: File) : AutoCloseable {
    private val store = LyricsSnapshotStore(file, { value: String -> value }, { it.takeIf { text -> text.length <= MAX_LYRICS_LENGTH } })
    fun saveCustomLyrics(trackKey: String, lyrics: String) {
        require(lyrics.isNotBlank() && lyrics.length <= MAX_LYRICS_LENGTH)
        store.put(trackKey, lyrics)
    }
    fun loadCustomLyrics(trackKey: String): String? = store.values[trackKey]
    fun deleteCustomLyrics(trackKey: String) = store.put(trackKey, null)
    internal fun awaitLoaded() = store.awaitLoaded()
    internal fun awaitWrites() = store.awaitWrites()
    override fun close() = store.close()

    companion object {
        private const val MAX_LYRICS_LENGTH = LyricsFileFormat.MAX_CHARS
        private val sidecarExtensions = listOf("lrc", "qrc", "ttml", "xml", "txt", "srt", "vtt")

        /** Only probe a readable local file's siblings. Never turn a stream or content URI into a path. */
        internal fun findSidecarLyrics(path: String?): LyricsResult? {
            val audio = path?.let(::File)?.takeIf { it.isAbsolute } ?: return null
            val directory = audio.parentFile ?: return null
            try {
                if (!audio.isFile || !audio.canRead()) return null
            } catch (_: SecurityException) { return null }
            for (extension in sidecarExtensions) {
                if (Thread.currentThread().isInterrupted) return null
                val sidecar = File(directory, audio.nameWithoutExtension + "." + extension)
                try {
                    if (sidecar == audio || !sidecar.isFile || sidecar.length() !in 1L..(4L * MAX_LYRICS_LENGTH)) continue
                    val text = sidecar.bufferedReader(Charsets.UTF_8).use { reader ->
                        val buffer = CharArray(8192)
                        buildString {
                            while (length <= MAX_LYRICS_LENGTH) {
                                val count = reader.read(buffer)
                                if (count < 0) break
                                append(buffer, 0, count)
                            }
                        }
                    }.removePrefix("\uFEFF").trim()
                    if (text.isBlank() || text.length > MAX_LYRICS_LENGTH || '\u0000' in text) continue
                    val parsed = LrcParser.parseWithTiming(text)
                    if (!parsed.isSynced && extension != "txt" && parsed.lines.isEmpty()) continue
                    val result = LyricsResult(providerName = "Sidecar", confidence = 1f)
                    return if (parsed.isSynced) {
                        result.syncedLyrics = text
                        result.prepareParsedLines { parsed }
                    } else result.setPlainLyrics(text)
                } catch (_: java.io.IOException) {
                    // A scoped-storage grant can expose audio without exposing its sidecars.
                } catch (_: SecurityException) {
                    // Other sibling formats may still be accessible.
                }
            }
            return null
        }

        @Volatile private var instance: CustomLyricsStorage? = null
        @JvmStatic fun getInstance(context: Context): CustomLyricsStorage = instance ?: synchronized(this) {
            instance ?: CustomLyricsStorage(File(context.applicationContext.filesDir, "custom_lyrics.json")).also { instance = it }
        }
    }
}

