package com.lumen.audio.util

import java.io.EOFException
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.io.OutputStream

internal object DownloadTransfer {
    data class Publication(val format: DownloadFormat, val extension: String, val quality: String, val convert: Boolean) {
        val label: String get() = if (format == DownloadFormat.MP3 && quality == "High") "MP3 320 kbps" else extension.uppercase()
    }

    /** A FLAC request uses the completed file's audio stream, even after a cache hit or retry. */
    fun publication(request: DownloadFormat, mime: String, quality: String, verifiedFlac: Boolean): Publication {
        if (request == DownloadFormat.FLAC) return if (verifiedFlac) {
            Publication(DownloadFormat.FLAC, "flac", quality, false)
        } else {
            Publication(DownloadFormat.MP3, "mp3", "High", true)
        }
        val extension = request.extension ?: publicationExtensionFor(mime)
        return Publication(request, extension, quality, request == DownloadFormat.MP3 || extension != extensionFor(mime))
    }

    /** A second failed lossless source must still reach the normal audio fallback. */
    suspend fun <T : Any> losslessTransfer(
        resolve: suspend () -> T?, transfer: suspend (T) -> T,
        reject: (T) -> Unit, fallback: suspend () -> T
    ): T {
        repeat(2) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val candidate = try { resolve() } catch (_: java.io.IOException) { null } ?: return fallback()
            try {
                return transfer(candidate)
            } catch (error: java.io.IOException) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                reject(candidate)
            }
        }
        return fallback()
    }

    fun extensionFor(mimeType: String): String = when (mimeType.substringBefore(';').trim().lowercase()) {
        "audio/webm", "video/webm" -> "webm"
        "video/mp4" -> "mp4"
        "audio/ogg", "application/ogg" -> "ogg"
        "audio/opus" -> "opus"
        "audio/mpeg", "audio/mp3" -> "mp3"
        "audio/aac" -> "aac"
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/mp4", "audio/x-m4a" -> "m4a"
        else -> throw IllegalArgumentException("Unsupported audio format: $mimeType")
    }

    fun publicationExtensionFor(mimeType: String): String =
        when (val extension = extensionFor(mimeType)) {
            "webm" -> "ogg"
            "mp4" -> "m4a"
            else -> extension
        }

    /** Ogg accepts the Opus/Vorbis packets directly. No decoding, encoding or audio loss is needed. */
    fun oggRemuxArguments(inputPath: String, outputPath: String): Array<String> = arrayOf(
        "-nostdin", "-y", "-i", inputPath, "-map", "0:a:0", "-vn", "-c:a", "copy",
        "-f", "ogg", outputPath
    )

    /** MP4 fallback audio is copied into an audio-only M4A rather than publishing a music video. */
    fun audioRemuxArguments(inputPath: String, outputPath: String, mimeType: String): Array<String> =
        when (publicationExtensionFor(mimeType)) {
            "ogg" -> oggRemuxArguments(inputPath, outputPath)
            "m4a" -> arrayOf(
                "-nostdin", "-y", "-i", inputPath, "-map", "0:a:0", "-vn", "-c:a", "copy",
                "-f", "ipod", outputPath
            )
            else -> throw IllegalArgumentException("Unsupported audio remux format: $mimeType")
        }

    fun copy(
        input: InputStream,
        output: OutputStream,
        expectedBytes: Long,
        checkActive: () -> Unit = {},
        onProgress: (Int) -> Unit = {}
    ): Long {
        val buffer = ByteArray(128 * 1024)
        var copied = 0L
        var lastProgress = -1
        while (true) {
            checkActive()
            val count = input.read(buffer)
            if (count == -1) break
            if (count == 0) continue
            output.write(buffer, 0, count)
            copied += count
            if (expectedBytes > 0) {
                val progress = ((copied.toDouble() / expectedBytes) * 100).toInt().coerceIn(0, 99)
                if (progress != lastProgress) {
                    lastProgress = progress
                    onProgress(progress)
                }
            }
        }
        if (copied == 0L || expectedBytes > 0 && copied != expectedBytes) {
            throw EOFException("Incomplete audio download: $copied of $expectedBytes bytes")
        }
        return copied
    }
}

enum class DownloadFormat(val label: String, val extension: String?) {
    ORIGINAL("Original", null), OPUS("Opus", "opus"), MP3("MP3", "mp3"), FLAC("FLAC", "flac");

    internal fun encodeArguments(input: String, output: String, mimeType: String, quality: String): Array<String> {
        if (this == ORIGINAL) return DownloadTransfer.audioRemuxArguments(input, output, mimeType)
        val codec = when (this) {
            OPUS -> if (mimeType.contains("opus", ignoreCase = true)) listOf("-c:a", "copy")
                    else listOf("-c:a", "libopus", "-b:a", when (quality) { "Low" -> "64k"; "Medium" -> "96k"; else -> "160k" })
            MP3 -> listOf("-c:a", "libmp3lame", "-b:a", when (quality) { "Low" -> "96k"; "Medium" -> "160k"; else -> "320k" })
            FLAC -> listOf("-c:a", "flac")
            ORIGINAL -> error("Original audio uses stream copy")
        }
        return (listOf("-nostdin", "-y", "-i", input, "-map", "0:a:0", "-vn") + codec + output).toTypedArray()
    }

    companion object {
        fun fromPreference(value: String?): DownloadFormat = entries.firstOrNull { it.name.equals(value, true) } ?: OPUS
    }
}
