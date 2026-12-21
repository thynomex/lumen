package com.lumen.audio.service.sponsorblock

import com.google.gson.JsonParseException
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.lumen.audio.data.innertube.InnerTubeHttpException
import com.lumen.audio.data.innertube.SharedHttpClients
import com.lumen.audio.data.innertube.awaitResponseText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.IOException
import java.io.StringReader
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

internal class SponsorBlockClient(
    private val scope: CoroutineScope,
    private val http: Call.Factory = httpClient,
    private val clockMs: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
    private val capacity: Int = 256,
    private val worker: CoroutineDispatcher = Dispatchers.IO
) {
    private data class Key(val videoId: String, val categories: List<String>)
    private data class Entry(val segments: List<SponsorSegment>, val storedAt: Long)
    private class Flight(val work: Deferred<List<SponsorSegment>>, var readers: Int = 0)

    private val lock = Any()
    private val cache = object : LinkedHashMap<Key, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Entry>?) = size > capacity
    }
    private val flights = mutableMapOf<Key, Flight>()
    private var failures = 0
    private var backoffMs = 0L
    private var retryAt = 0L
    private var breakerGeneration = 0L

    suspend fun segments(videoId: String, categories: Set<String>): List<SponsorSegment> {
        val selected = SponsorCategory.entries.map { it.apiName }.filter { it in categories }.sorted()
        if (videoId.isBlank() || selected.isEmpty()) return emptyList()
        val key = Key(videoId, selected)
        val flight = synchronized(lock) {
            val now = clockMs()
            cache[key]?.let {
                if (now - it.storedAt < TTL_MS) return it.segments
                cache.remove(key)
            }
            val shared = flights[key] ?: run {
                // After an outage let just one request probe the server.
                if (backoffMs > 0 && (now < retryAt || flights.isNotEmpty())) return emptyList()
                val generation = breakerGeneration
                Flight(scope.async(worker, start = CoroutineStart.LAZY) { fetch(key, generation) })
                    .also { flights[key] = it }
            }
            shared.readers++
            shared
        }
        try {
            return flight.work.await()
        } finally {
            synchronized(lock) {
                if (--flight.readers == 0) {
                    flights.remove(key)
                    flight.work.cancel()
                }
            }
        }
    }

    private suspend fun fetch(key: Key, generation: Long): List<SponsorSegment> {
        val url = ENDPOINT.newBuilder()
            .addPathSegment(hashPrefix(key.videoId))
            .addQueryParameter("categories", key.categories.joinToString(",", "[", "]") { "\"$it\"" })
            .addQueryParameter("actionTypes", "[\"skip\"]")
            .build()
        val segments = try {
            val body = http.newCall(Request.Builder().url(url).build()).awaitResponseText(maxBytes = 1_048_576L)
            parseSegments(body, key.videoId, key.categories)
        } catch (e: InnerTubeHttpException) {
            if (e.statusCode != 404) {
                recordStatus(generation, e.statusCode)
                return emptyList()
            }
            emptyList()
        } catch (_: IOException) {
            recordStatus(generation, 503)
            return emptyList()
        } catch (_: JsonParseException) {
            recordStatus(generation, 503)
            return emptyList()
        }
        currentCoroutineContext().ensureActive()
        synchronized(lock) {
            cache[key] = Entry(segments, clockMs())
            recordStatus(generation, 200)
        }
        return segments
    }

    private fun recordStatus(generation: Long, status: Int) = synchronized(lock) {
        // A success already in flight when a 429 arrived cannot close the new circuit.
        if (generation != breakerGeneration) return@synchronized
        if (status == 429 || status in 500..599) {
            failures++
            if (status == 429 || failures >= 3 || backoffMs > 0L) {
                backoffMs = if (backoffMs == 0L) 60_000L else (backoffMs * 2).coerceAtMost(300_000L)
                retryAt = clockMs() + backoffMs
                breakerGeneration++
            }
        } else {
            failures = 0
            backoffMs = 0L
        }
    }

    companion object {
        private const val TTL_MS = 6 * 60 * 60_000L
        private val ENDPOINT = "https://sponsor.ajay.app/api/skipSegments".toHttpUrl()
        internal val httpClient by lazy {
            SharedHttpClients.base.newBuilder()
                .dispatcher(Dispatcher().apply { maxRequests = 4; maxRequestsPerHost = 2 })
                .connectTimeout(2_500, TimeUnit.MILLISECONDS)
                .readTimeout(3_000, TimeUnit.MILLISECONDS)
                .callTimeout(4_000, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(false)
                .build()
        }

        internal fun hashPrefix(videoId: String): String {
            val hash = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray(Charsets.UTF_8))
            val prefix = ((hash[0].toInt() and 255) shl 8) or (hash[1].toInt() and 255)
            return prefix.toString(16).padStart(4, '0')
        }

        internal fun parseSegments(body: String, videoId: String, categories: Collection<String>): List<SponsorSegment> {
            val categoryByName = HashMap<String, SponsorCategory>(categories.size * 2)
            for (entry in SponsorCategory.entries) {
                if (entry.apiName in categories) categoryByName[entry.apiName] = entry
            }
            val segments = mutableListOf<SponsorSegment>()
            try {
                JsonReader(StringReader(body)).use { reader ->
                    if (reader.peek() != JsonToken.BEGIN_ARRAY) {
                        throw JsonParseException("Expected a SponsorBlock hash bucket")
                    }
                    reader.beginArray()
                    while (reader.hasNext()) {
                        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                            reader.skipValue()
                            continue
                        }
                        parseBucketEntry(reader, videoId, categoryByName, segments)
                    }
                    reader.endArray()
                }
            } catch (e: IOException) {
                throw JsonParseException(e)
            } catch (e: IllegalStateException) {
                throw JsonParseException(e)
            }
            segments.sortWith(compareBy<SponsorSegment> { it.startMs }.thenByDescending { it.endMs }.thenBy { it.uuid })
            val merged = ArrayList<SponsorSegment>(segments.size)
            for (segment in segments) {
                val last = merged.lastOrNull()
                if (last == null || segment.startMs - last.endMs > 500L) merged.add(segment)
                else if (segment.endMs > last.endMs) merged[merged.lastIndex] = last.copy(endMs = segment.endMs)
            }
            return merged
        }

        private fun parseBucketEntry(
            reader: JsonReader,
            targetVideoId: String,
            categoryByName: Map<String, SponsorCategory>,
            out: MutableList<SponsorSegment>
        ) {
            reader.beginObject()
            var entryVideoId: String? = null
            var candidateSegments: MutableList<SponsorSegment>? = null
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "videoID" -> {
                        if (reader.peek() == JsonToken.STRING) {
                            entryVideoId = reader.nextString()
                        } else {
                            reader.skipValue()
                        }
                    }
                    "segments" -> {
                        // Fast path: SponsorBlock returns "videoID" before "segments"; skip non-matching entries with zero allocation.
                        if (entryVideoId != null && entryVideoId != targetVideoId) {
                            reader.skipValue()
                        } else if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                            val list = candidateSegments ?: mutableListOf<SponsorSegment>().also { candidateSegments = it }
                            parseSegmentArray(reader, categoryByName, list)
                        } else {
                            reader.skipValue()
                        }
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            if (entryVideoId == targetVideoId && candidateSegments != null) {
                out.addAll(candidateSegments)
            }
        }

        private fun parseSegmentArray(
            reader: JsonReader,
            categoryByName: Map<String, SponsorCategory>,
            out: MutableList<SponsorSegment>
        ) {
            reader.beginArray()
            while (reader.hasNext()) {
                if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                    reader.skipValue()
                    continue
                }
                reader.beginObject()
                var actionType: String? = null
                var category: SponsorCategory? = null
                var uuid: String? = null
                var startMs: Long? = null
                var endMs: Long? = null
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "actionType" -> actionType = reader.nextStringOrNull()
                        "category" -> category = reader.nextStringOrNull()?.let(categoryByName::get)
                        "UUID" -> uuid = reader.nextStringOrNull()?.takeIf { it.isNotBlank() }
                        "segment" -> {
                            if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                reader.beginArray()
                                val first = if (reader.hasNext()) reader.nextMillisecondsOrNull() else null
                                val second = if (reader.hasNext()) reader.nextMillisecondsOrNull() else null
                                var extra = false
                                while (reader.hasNext()) {
                                    extra = true
                                    reader.skipValue()
                                }
                                reader.endArray()
                                if (!extra && first != null && second != null) {
                                    startMs = first
                                    endMs = second
                                }
                            } else {
                                reader.skipValue()
                            }
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                if (actionType == "skip" && category != null && uuid != null && startMs != null && endMs != null && endMs - startMs >= 500L) {
                    out.add(SponsorSegment(startMs, endMs, category, uuid))
                }
            }
            reader.endArray()
        }

        private fun JsonReader.nextStringOrNull(): String? =
            if (peek() == JsonToken.STRING) nextString() else { skipValue(); null }

        private fun JsonReader.nextMillisecondsOrNull(): Long? {
            if (peek() != JsonToken.NUMBER) {
                skipValue()
                return null
            }
            val parsed = nextString().toDoubleOrNull() ?: return null
            if (!parsed.isFinite()) return null
            val ms = parsed * 1000.0
            return if (ms >= 0.0 && ms < Long.MAX_VALUE.toDouble()) ms.roundToLong() else null
        }
    }
}
