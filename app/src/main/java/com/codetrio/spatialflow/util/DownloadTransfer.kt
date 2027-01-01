package com.codetrio.spatialflow.util

import com.codetrio.spatialflow.data.innertube.ChunkedRangeDataSource
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection

/** One file writer, retained across pause/resume only after the previous job has finished. */
internal class DownloadTransfer {
    @Volatile var connection: HttpURLConnection? = null
        private set

    private var sourceKey: String? = null
    private var totalBytes: Long? = null

    suspend fun download(
        file: File,
        first: HttpURLConnection,
        reopen: (() -> HttpURLConnection)?,
        headers: Map<String, String>,
        onProgress: (Int) -> Unit
    ) {
        val url = first.url
        val googleVideo = ChunkedRangeDataSource.shouldUseChunkedRange(url.host)
        val media = if (googleVideo) url.toHttpUrlOrNull() else null
        val chunkSize = if (googleVideo) {
            ChunkedRangeDataSource.resolveChunkSize(
                url.host, media?.queryParameter("c"), ChunkedRangeDataSource.DEFAULT_CHUNK_SIZE
            )
        } else null
        // Signed URLs can rotate on resume. Never splice two renditions of the same song.
        val length = media?.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0 }
        val itag = media?.queryParameter("itag")
        val key = if (itag != null && length != null) {
            "googlevideo/$itag/$length/${media.queryParameter("lmt")}"
        } else url.toString()
        var offset = if (key == sourceKey) file.length() else 0L
        var total = if (offset > 0) totalBytes else length
        if (total != null && offset > total) offset = 0
        if (offset > 0 && offset == total) {
            onProgress(100)
            return
        }

        val context = currentCoroutineContext()
        val buffer = ByteArray(16 * 1024)
        var request = first
        while (true) {
            connection = request
            try {
                context.ensureActive()
                request.connectTimeout = 15_000
                request.readTimeout = 30_000
                // GoogleVideo can pace whole-file requests at playback speed, even on resume.
                val end = chunkSize?.let { minOf(offset + it, total ?: Long.MAX_VALUE) - 1 }
                if (end != null) {
                    headers.forEach { (name, value) -> request.setRequestProperty(name, value) }
                    request.setRequestProperty("Accept-Encoding", "identity")
                    request.setRequestProperty("Range", "bytes=$offset-$end")
                } else if (offset > 0) {
                    request.setRequestProperty("Range", "bytes=$offset-")
                }
                context.ensureActive()
                request.connect()
                val status = request.responseCode
                context.ensureActive()
                if (status != HttpURLConnection.HTTP_OK && status != HttpURLConnection.HTTP_PARTIAL) {
                    throw IOException("HTTP $status")
                }
                val size = request.contentLengthLong.takeIf { it >= 0 }
                // A server that ignores Range sends the full body from zero, even on resume.
                if (status == HttpURLConnection.HTTP_OK) offset = 0
                val range = if (status == HttpURLConnection.HTTP_PARTIAL) request.getHeaderField("Content-Range") else null
                val expectedEnd = if (range != null || (googleVideo && status == HttpURLConnection.HTTP_PARTIAL)) {
                    val part = parseRange(range, offset, end, total, size)
                    total = part.total
                    part.endExclusive
                } else {
                    if (total != null && size != null && size != total - offset) {
                        throw IOException("Inconsistent audio download length")
                    }
                    total = total ?: size?.plus(offset)
                    total
                }

                request.inputStream.use { input ->
                    context.ensureActive()
                    if (offset > 0 && file.length() != offset) throw IOException("Partial audio file changed")
                    FileOutputStream(file, offset > 0).use { output ->
                        sourceKey = key
                        totalBytes = total
                        while (true) {
                            context.ensureActive()
                            val count = input.read(buffer)
                            context.ensureActive()
                            if (count < 0) break
                            if (expectedEnd != null && count > expectedEnd - offset) {
                                throw IOException("Download exceeded the requested range")
                            }
                            output.write(buffer, 0, count)
                            offset += count
                            if (total != null && total > 0) onProgress((offset * 100 / total).toInt())
                        }
                    }
                }
                if (offset == 0L || file.length() != offset || (expectedEnd != null && offset != expectedEnd)) {
                    throw IOException("Incomplete audio download")
                }
                if (total == null || offset == total) return
            } finally {
                connection = null
                request.disconnect()
            }
            context.ensureActive()
            request = reopen?.invoke() ?: url.openConnection() as HttpURLConnection
        }
    }

    private data class Part(val endExclusive: Long, val total: Long)

    private fun parseRange(
        header: String?,
        offset: Long,
        requestedEnd: Long?,
        knownTotal: Long?,
        size: Long?
    ): Part {
        val fields = CONTENT_RANGE.matchEntire(header.orEmpty().trim())?.groupValues
        val start = fields?.get(1)?.toLongOrNull()
        val end = fields?.get(2)?.toLongOrNull()
        val total = fields?.get(3)?.toLongOrNull()
        if (start != offset || end == null || total == null || end < offset || end >= total ||
            (requestedEnd != null && end > requestedEnd) || (knownTotal != null && total != knownTotal) ||
            (size != null && size != end - offset + 1)
        ) throw IOException("Invalid audio download range")
        return Part(end + 1, total)
    }

    private companion object {
        val CONTENT_RANGE = Regex("""bytes\s+(\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)
    }
}
