package com.lumen.audio.util

import com.lumen.audio.data.innertube.InnerTubeHttpException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.Timeout
import okio.buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class HttpDownloadTransferTest {
    @get:Rule val temporary = TemporaryFolder()

    private class FakeCall : Call by OkHttpClient().newCall(Request.Builder().url("http://localhost/").build()) {
        private val request = Request.Builder().url("http://localhost/").build()
        lateinit var callback: Callback
        @Volatile var cancelled = false
        val enqueued = CountDownLatch(1)
        val release = CountDownLatch(1)
        override fun request() = request
        override fun execute(): Response = error("Downloads must enqueue cancellable calls")
        override fun enqueue(responseCallback: Callback) { callback = responseCallback; enqueued.countDown() }
        override fun cancel() { cancelled = true; release.countDown() }
        override fun isCanceled() = cancelled
        override fun timeout() = Timeout.NONE
        override fun clone(): Call = FakeCall()
        fun respond(body: ResponseBody, code: Int = 200) {
            callback.onResponse(this, Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("test").body(body).build())
        }
    }

    private class TrackingBody(text: String, private val onRead: () -> Unit = {}) : ResponseBody() {
        @Volatile var closed = false
        private val length = text.toByteArray().size.toLong()
        private val source = object : ForwardingSource(Buffer().writeUtf8(text)) {
            override fun read(sink: Buffer, byteCount: Long): Long { onRead(); return super.read(sink, byteCount) }
            override fun close() { closed = true; super.close() }
        }.buffer()
        override fun contentLength() = length
        override fun contentType(): MediaType? = null
        override fun source(): BufferedSource = source
    }

    @Test fun completeDownloadClosesBodyAndCopiesExactBytes() = runTest {
        val file = File(temporary.root, "audio.part")
        val call = FakeCall()
        val progress = mutableListOf<Int>()
        val task = async { call.awaitAudioDownload(file, 7, progress::add) }
        runCurrent()
        val body = TrackingBody("encoded")
        call.respond(body)
        assertEquals(7L, task.await())
        assertEquals("encoded", file.readText())
        assertEquals(listOf(99), progress)
        assertTrue(body.closed)
        assertFalse(call.cancelled)
    }

    @Test fun cancellingBeforeHeadersCancelsCallAndClosesLateResponse() = runTest {
        val file = temporary.newFile("audio.part")
        val call = FakeCall()
        val task = async { call.awaitAudioDownload(file, 7) }
        runCurrent()
        task.cancelAndJoin()
        assertTrue(call.cancelled)
        assertFalse(file.exists())
        val body = TrackingBody("encoded")
        call.respond(body)
        assertTrue(body.closed)
        assertFalse(file.exists())
    }

    @Test fun cancellationInterruptsBlockedBodyReadAndRemovesPartialFile() = runBlocking {
        withTimeout(10_000L) {
            val file = File(temporary.root, "audio.part")
            val entered = CountDownLatch(1)
            val call = FakeCall()
            val task = async(Dispatchers.Default) { call.awaitAudioDownload(file, 7) }
            withContext(Dispatchers.IO) { assertTrue(call.enqueued.await(3, TimeUnit.SECONDS)) }
            val body = TrackingBody("encoded") {
                entered.countDown()
                if (!call.release.await(5, TimeUnit.SECONDS)) throw IOException("Download was never cancelled")
                throw IOException("Read cancelled")
            }
            val response = async(Dispatchers.IO) { call.respond(body) }
            withContext(Dispatchers.IO) { assertTrue(entered.await(3, TimeUnit.SECONDS)) }
            task.cancelAndJoin()
            response.await()
            assertTrue(call.cancelled)
            assertTrue(body.closed)
            assertFalse(file.exists())
        }
    }

    @Test fun truncatedAudioIsNotPublishedAndPartialFileIsDeleted() = runTest {
        val file = File(temporary.root, "audio.part")
        val call = FakeCall()
        val task = async { runCatching { call.awaitAudioDownload(file, 100) } }
        runCurrent()
        val body = TrackingBody("short")
        call.respond(body)
        assertTrue(task.await().exceptionOrNull() is EOFException)
        assertFalse(file.exists())
        assertTrue(body.closed)
    }

    @Test fun expiredSignedUrlRemainsAnHttpFailureWithoutWritingAudio() = runTest {
        val file = File(temporary.root, "audio.part")
        val call = FakeCall()
        val task = async { runCatching { call.awaitAudioDownload(file, null) } }
        runCurrent()
        val body = TrackingBody("access denied")
        call.respond(body, 403)
        assertEquals(403, (task.await().exceptionOrNull() as InnerTubeHttpException).statusCode)
        assertFalse(file.exists())
        assertTrue(body.closed)
    }

    @Test fun failureBeforeHeadersDeletesTheStagingFile() = runTest {
        val file = temporary.newFile("audio.part")
        val call = FakeCall()
        val task = async { runCatching { call.awaitAudioDownload(file, null) } }
        runCurrent()
        call.callback.onFailure(call, IOException("Disconnected"))
        assertTrue(task.await().exceptionOrNull() is IOException)
        assertFalse(file.exists())
    }

    @Test fun parallelRangeDownloadAssemblesExactBytesAcrossConcurrentChunksAndRetriesTransientError() = runBlocking {
        val total = 1_500_000
        val payload = ByteArray(total) { i -> ((i * 31 + 17) and 0xFF).toByte() }
        val transientFailedOnce = java.util.concurrent.atomic.AtomicBoolean(false)
        val rangeCalls = java.util.concurrent.atomic.AtomicInteger(0)

        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val rangeHeader = req.header("Range")
            if (rangeHeader == null) {
                return@addInterceptor Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(okhttp3.ResponseBody.create(null, payload)).build()
            }
            rangeCalls.incrementAndGet()
            val bounds = rangeHeader.removePrefix("bytes=").split("-")
            val start = bounds[0].toInt()
            val end = bounds[1].toInt().coerceAtMost(total - 1)
            if (start > 0 && transientFailedOnce.compareAndSet(false, true)) {
                throw IOException("Simulated transient chunk hiccup")
            }
            val slice = payload.copyOfRange(start, end + 1)
            Response.Builder()
                .request(req).protocol(Protocol.HTTP_1_1).code(206).message("Partial Content")
                .header("Content-Range", "bytes $start-$end/$total")
                .body(okhttp3.ResponseBody.create(null, slice)).build()
        }.build()

        val target = File(temporary.root, "parallel.part")
        val progressSeen = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val written = client.awaitParallelAudioDownload(
            url = "https://cdn.example/audio.webm",
            userAgent = "TestAgent",
            target = target,
            expectedBytes = null, // exercises 1-byte Range probe too!
            chunkSizeBytes = 256 * 1024L,
            parallelism = 4,
            onProgress = { progressSeen += it }
        )

        assertEquals(total.toLong(), written)
        assertArrayEquals(payload, target.readBytes())
        assertTrue("Expected multi-chunk range requests, got ${rangeCalls.get()}", rangeCalls.get() >= 7)
        assertTrue(transientFailedOnce.get())
        assertTrue(progressSeen.isNotEmpty() && progressSeen.last() == 99)
    }

    @Test fun parallelRangeDownloadFallsBackCleanlyWhenServerIgnoresRangeWith200() = runBlocking {
        val total = 700_000
        val payload = ByteArray(total) { i -> (i and 0x7F).toByte() }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            Response.Builder()
                .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(okhttp3.ResponseBody.create(null, payload)).build()
        }.build()

        val target = File(temporary.root, "fallback.part")
        val written = client.awaitParallelAudioDownload(
            url = "https://cdn.example/no-range.m4a",
            userAgent = "TestAgent",
            target = target,
            expectedBytes = total.toLong(),
            chunkSizeBytes = 256 * 1024L,
            parallelism = 4
        )

        assertEquals(total.toLong(), written)
        assertArrayEquals(payload, target.readBytes())
    }

    @Test fun parallelRangeDownloadForwardsClientHeadersAndOverridesUserAgent() = runBlocking {
        val total = 600_000
        val payload = ByteArray(total) { i -> (i and 0xFF).toByte() }
        val seenUserAgents = java.util.Collections.synchronizedList(mutableListOf<String?>())
        val seenOrigins = java.util.Collections.synchronizedList(mutableListOf<String?>())
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            seenUserAgents += req.header("User-Agent")
            seenOrigins += req.header("Origin")
            val range = req.header("Range")!!
            val parts = range.removePrefix("bytes=").split('-')
            val start = parts[0].toInt()
            val end = parts[1].toInt()
            val slice = payload.copyOfRange(start, end + 1)
            Response.Builder()
                .request(req).protocol(Protocol.HTTP_1_1).code(206).message("Partial Content")
                .header("Content-Range", "bytes $start-$end/$total")
                .body(okhttp3.ResponseBody.create(null, slice)).build()
        }.build()

        val target = File(temporary.root, "headers.part")
        val written = client.awaitParallelAudioDownload(
            url = "https://cdn.example/itx.m4a",
            userAgent = "FallbackFirefox",
            target = target,
            expectedBytes = null,
            chunkSizeBytes = 256 * 1024L,
            parallelism = 3,
            extraHeaders = mapOf(
                "User-Agent" to "com.google.ios.youtube/20.11.6",
                "Origin" to "https://music.youtube.com"
            )
        )

        assertEquals(total.toLong(), written)
        assertArrayEquals(payload, target.readBytes())
        assertTrue(seenUserAgents.isNotEmpty() && seenUserAgents.all { it == "com.google.ios.youtube/20.11.6" })
        assertTrue(seenOrigins.isNotEmpty() && seenOrigins.all { it == "https://music.youtube.com" })
    }
}
