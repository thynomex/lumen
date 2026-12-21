package com.lumen.audio.data.innertube

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import java.io.InterruptedIOException
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Synchronous NewPipe requests remain cancellable through response-body consumption. */
class NewPipeDownloader internal constructor(private val client: Call.Factory) : Downloader() {
    private val requestContext = ThreadLocal<ExtractionRequest>()
    private val workers = ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(4), { task -> Thread(task, "StreamExtractor").apply { isDaemon = true } })
    private val backgroundWorkers = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(2), { task -> Thread(task, "StreamMetadata").apply { isDaemon = true } })

    internal suspend fun <T> runExtraction(timeoutMs: Long, background: Boolean = false, extract: () -> T): T =
        suspendCancellableCoroutine { continuation ->
            val executor = if (background) backgroundWorkers else workers
            val context = ExtractionRequest(timeoutMs)
            val work = FutureTask<Unit> {
                requestContext.set(context)
                try {
                    context.checkActive()
                    continuation.resumeWith(Result.success(extract()))
                } catch (error: Throwable) {
                    continuation.resumeWith(Result.failure(error))
                } finally {
                    requestContext.remove()
                }
            }
            continuation.invokeOnCancellation {
                context.cancel()
                work.cancel(true)
                executor.remove(work)
            }
            if (!work.isCancelled) {
                try {
                    executor.execute(work)
                } catch (busy: RejectedExecutionException) {
                    continuation.resumeWith(Result.failure(InterruptedIOException("Stream extractor is busy")))
                }
            }
        }

    override fun execute(request: Request): Response {
        val context = requestContext.get()
        context?.checkActive()
        val requestBuilder = okhttp3.Request.Builder()
            .url(request.url())
            .method(request.httpMethod(), request.dataToSend()?.toRequestBody())
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0")

        request.headers().forEach { (key, values) ->
            values.forEach { value -> requestBuilder.addHeader(key, value) }
        }
        val call = client.newCall(requestBuilder.build())
        context?.register(call)
        try {
            // Each fallback request shares the extraction deadline, including its body read.
            context?.let { call.timeout().timeout(it.remainingMillis(), TimeUnit.MILLISECONDS) }
            return call.execute().use { response ->
                val responseHeaders = response.headers.names().associateWith { response.headers.values(it) }
                val body = response.body.string()
                context?.checkActive()
                Response(response.code, response.message, responseHeaders, body, response.request.url.toString())
            }
        } finally {
            context?.unregister(call)
        }
    }

    private class ExtractionRequest(timeoutMs: Long) {
        private val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        private val lock = Any()
        private var cancelled = false
        private val calls = mutableSetOf<Call>()

        fun remainingMillis(): Long {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) throw InterruptedIOException("Stream extraction deadline exceeded")
            return TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1)
        }

        fun checkActive() {
            synchronized(lock) {
                if (cancelled || Thread.currentThread().isInterrupted) {
                    throw InterruptedIOException("Stream extraction cancelled")
                }
            }
            remainingMillis()
        }

        fun register(call: Call) {
            synchronized(lock) {
                checkActive()
                calls.add(call)
            }
        }

        fun unregister(call: Call) = synchronized(lock) { calls.remove(call) }

        fun cancel() {
            val active = synchronized(lock) {
                cancelled = true
                calls.toList()
            }
            active.forEach { it.cancel() }
        }
    }

    companion object {
        private val sharedDownloader by lazy {
            NewPipeDownloader(SharedHttpClients.extraction)
        }

        @JvmStatic
        fun getInstance(): NewPipeDownloader = sharedDownloader
    }
}
