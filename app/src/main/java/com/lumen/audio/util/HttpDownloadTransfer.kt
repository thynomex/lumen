package com.lumen.audio.util

import com.lumen.audio.data.innertube.InnerTubeHttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private const val PARALLEL_CHUNK_BYTES = 512 * 1024L
private const val PARALLEL_THRESHOLD_BYTES = 512 * 1024L
private const val MAX_PARALLEL_CHUNKS = 6
private const val MAX_CHUNK_RETRIES = 2

/** Cancellation owns the call until the entire file has been copied, including blocking reads. */
internal suspend fun Call.awaitAudioDownload(
    target: File,
    expectedBytes: Long?,
    onProgress: (Int) -> Unit = {}
): Long = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel(); target.delete() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            target.delete()
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            var copied = false
            val result = try {
                val count = response.use {
                    if (!continuation.isActive) return
                    if (it.code != 200) throw InnerTubeHttpException(it.code)
                    val body = it.body
                    val length = expectedBytes?.takeIf { size -> size > 0 } ?: body.contentLength()
                    body.byteStream().use { input ->
                        target.outputStream().use { output ->
                            DownloadTransfer.copy(input, output, length, {
                                if (!continuation.isActive) throw CancellationException("Download cancelled")
                            }, onProgress)
                        }
                    }
                }
                copied = true
                Result.success(count)
            } catch (error: Exception) {
                Result.failure(error)
            } finally {
                if (!copied || !continuation.isActive) target.delete()
            }
            if (continuation.isActive) continuation.resumeWith(result)
        }
    })
}

/**
 * Multi-connection chunked HTTP Range downloader.
 *
 * YouTube CDN throttles single un-ranged streams near 1x playback bitrate; fetching 512 KiB
 * ranges across 6 concurrent connections keeps each request inside the unthrottled burst window
 * and writes directly to non-overlapping offsets via positional FileChannel.write.
 */
internal suspend fun OkHttpClient.awaitParallelAudioDownload(
    url: String,
    userAgent: String,
    target: File,
    expectedBytes: Long?,
    chunkSizeBytes: Long = PARALLEL_CHUNK_BYTES,
    parallelism: Int = MAX_PARALLEL_CHUNKS,
    extraHeaders: Map<String, String> = emptyMap(),
    onProgress: (Int) -> Unit = {}
): Long {
    val totalBytes = expectedBytes?.takeIf { it > 0L } ?: probeTotalBytes(url, userAgent, extraHeaders)
    if (totalBytes == null || totalBytes < PARALLEL_THRESHOLD_BYTES) {
        val req = buildDownloadRequest(url, userAgent, extraHeaders)
        return newCall(req).awaitAudioDownload(target, totalBytes, onProgress)
    }

    val chunkSize = chunkSizeBytes.coerceAtLeast(64 * 1024L)
    val ranges = buildList {
        var start = 0L
        while (start < totalBytes) {
            val end = minOf(start + chunkSize - 1L, totalBytes - 1L)
            add(start to end)
            start = end + 1L
        }
    }

    val downloadedBytes = AtomicLong(0L)
    val lastReportedProgress = AtomicInteger(-1)
    var success = false

    fun reportProgress(delta: Long) {
        val totalDone = downloadedBytes.addAndGet(delta)
        val pct = ((totalDone.toDouble() / totalBytes) * 100.0).toInt().coerceIn(0, 99)
        while (true) {
            val prev = lastReportedProgress.get()
            if (pct <= prev) break
            if (lastReportedProgress.compareAndSet(prev, pct)) {
                onProgress(pct)
                break
            }
        }
    }

    try {
        RandomAccessFile(target, "rw").use { raf ->
            raf.setLength(totalBytes)
            val channel = raf.channel
            val slots = Semaphore(parallelism.coerceIn(1, 8))
            coroutineScope {
                ranges.map { (start, end) ->
                    async(Dispatchers.IO) {
                        slots.withPermit {
                            downloadChunkWithRetry(
                                url = url,
                                userAgent = userAgent,
                                extraHeaders = extraHeaders,
                                channel = channel,
                                start = start,
                                end = end,
                                onBytes = ::reportProgress
                            )
                        }
                    }
                }.awaitAll()
            }
        }
        val actualLength = target.length()
        if (actualLength != totalBytes) {
            throw EOFException("Incomplete parallel audio download: $actualLength of $totalBytes bytes")
        }
        success = true
        return totalBytes
    } catch (fallback: RangeUnsupportedException) {
        target.delete()
        val req = buildDownloadRequest(url, userAgent, extraHeaders)
        return newCall(req).awaitAudioDownload(target, totalBytes, onProgress)
    } catch (error: Throwable) {
        if (!success) target.delete()
        throw error
    }
}

private fun buildDownloadRequest(
    url: String,
    fallbackUserAgent: String,
    extraHeaders: Map<String, String>,
    rangeHeader: String? = null
): Request {
    val builder = Request.Builder().url(url)
    var hasUserAgent = false
    for ((name, value) in extraHeaders) {
        if (name.equals("Range", ignoreCase = true)) continue
        if (name.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
        builder.header(name, value)
    }
    if (!hasUserAgent) {
        builder.header("User-Agent", fallbackUserAgent)
    }
    if (rangeHeader != null) {
        builder.header("Range", rangeHeader)
    }
    return builder.build()
}

private class RangeUnsupportedException : IOException("Server does not support HTTP Range")

private suspend fun OkHttpClient.probeTotalBytes(
    url: String,
    userAgent: String,
    extraHeaders: Map<String, String> = emptyMap()
): Long? {
    val req = buildDownloadRequest(url, userAgent, extraHeaders, rangeHeader = "bytes=0-0")
    return try {
        newCall(req).awaitResponseForRange { response ->
            when (response.code) {
                206 -> parseTotalFromContentRange(response.header("Content-Range"))
                200 -> response.body.contentLength().takeIf { it > 0L }
                401, 403, 410 -> throw InnerTubeHttpException(response.code)
                else -> null
            }
        }
    } catch (http: InnerTubeHttpException) {
        throw http
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

internal fun parseTotalFromContentRange(header: String?): Long? {
    if (header.isNullOrBlank()) return null
    val totalStr = header.substringAfter('/', missingDelimiterValue = "").trim()
    return totalStr.toLongOrNull()?.takeIf { it > 0L }
}

private suspend fun OkHttpClient.downloadChunkWithRetry(
    url: String,
    userAgent: String,
    extraHeaders: Map<String, String>,
    channel: FileChannel,
    start: Long,
    end: Long,
    onBytes: (Long) -> Unit
) {
    val expectedChunkLen = end - start + 1L
    var lastError: Throwable? = null
    for (attempt in 0..MAX_CHUNK_RETRIES) {
        currentCoroutineContext().ensureActive()
        var reportedForAttempt = 0L
        try {
            val req = buildDownloadRequest(url, userAgent, extraHeaders, rangeHeader = "bytes=$start-$end")
            newCall(req).awaitResponseForRange { response ->
                when (response.code) {
                    206 -> Unit
                    200 -> {
                        // Server ignored Range header; trigger clean single-stream fallback.
                        if (start == 0L && response.body.contentLength() == expectedChunkLen) Unit
                        else throw RangeUnsupportedException()
                    }
                    else -> throw InnerTubeHttpException(response.code)
                }
                val stream = response.body.byteStream()
                val raw = ByteArray(64 * 1024)
                var writePos = start
                var copied = 0L
                while (true) {
                    val read = stream.read(raw)
                    if (read == -1) break
                    if (read == 0) continue
                    val toWrite = minOf(read.toLong(), expectedChunkLen - copied).toInt()
                    if (toWrite <= 0) break
                    val buf = ByteBuffer.wrap(raw, 0, toWrite)
                    while (buf.hasRemaining()) {
                        val written = channel.write(buf, writePos)
                        writePos += written
                    }
                    copied += toWrite
                    reportedForAttempt += toWrite
                    onBytes(toWrite.toLong())
                }
                if (copied != expectedChunkLen) {
                    throw EOFException("Incomplete range [$start..$end]: $copied of $expectedChunkLen bytes")
                }
            }
            return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unsupported: RangeUnsupportedException) {
            throw unsupported
        } catch (http: InnerTubeHttpException) {
            if (http.statusCode in listOf(401, 403, 410)) throw http
            lastError = http
            if (reportedForAttempt > 0L) onBytes(-reportedForAttempt)
            if (attempt == MAX_CHUNK_RETRIES) throw http
        } catch (error: IOException) {
            lastError = error
            if (reportedForAttempt > 0L) onBytes(-reportedForAttempt)
            if (attempt == MAX_CHUNK_RETRIES) throw error
        }
    }
    throw lastError ?: IOException("Chunk download failed [$start..$end]")
}

private suspend fun <T> Call.awaitResponseForRange(block: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val outcome = try {
                    response.use {
                        if (!continuation.isActive) return
                        Result.success(block(it))
                    }
                } catch (error: Throwable) {
                    Result.failure(error)
                }
                if (continuation.isActive) continuation.resumeWith(outcome)
            }
        })
    }
