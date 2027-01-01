package com.codetrio.spatialflow.service

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.model.SongItem
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SmartAudioCacheTest {
    @Test(timeout = 20_000)
    fun readAheadFillsPastOpenPlaybackWindowAndSurvivesNetworkLossUntilEviction() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "audio-cache-test-${UUID.randomUUID()}")
        val database = StandaloneDatabaseProvider(context)
        val cache = SimpleCache(directory, NoOpCacheEvictor(), database)
        try {
            val window = 1024 * 1024
            val audio = Random(12).nextBytes(4 * window + 731)
            val upstream = RangeSourceFactory(audio)
            val factory = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream)
            val player = SmartAudioCache(cache, factory)
            val uri = Uri.parse("https://media.example.test/track.m4a")
            val videoId = "cachedSong1"
            val received = ByteArray(audio.size)
            val spec = DataSpec.Builder().setUri(uri).setFlags(
                DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION
            ).build()
            DataInputStream(DataSourceInputStream(player.createDataSource(), spec)).use { stream ->
                // Leave the player's second window open while the background reader fills the tail.
                val pauseAt = window + window / 4
                stream.readFully(received, 0, pauseAt)
                assertNull(player.completeUri(videoId))
                player.fill(uri, videoId, 8L * window)
                assertEquals(audio.size, upstream.bytesRead)
                upstream.online = false
                stream.readFully(received, pauseAt, audio.size - pauseAt)
                assertEquals(-1, stream.read())
            }
            assertArrayEquals(audio, received)
            assertEquals(audio.size, upstream.bytesRead)

            val offline = requireNotNull(player.completeUri(videoId))
            assertEquals("lumen-cache", offline.scheme)
            received.fill(0)
            DataInputStream(DataSourceInputStream(player.createDataSource(), DataSpec(offline))).use {
                it.readFully(received)
                assertEquals(-1, it.read())
            }
            assertArrayEquals(audio, received)
            val spans = cache.keys.map { cache.getCachedSpans(it) }.single { it.isNotEmpty() }
            cache.removeSpan(spans.elementAt(1))
            assertNull(player.completeUri(videoId))
        } finally {
            cache.release()
            SimpleCache.delete(directory, database)
            database.close()
        }
    }

    @Test(timeout = 20_000)
    fun queuePreloaderMakesCurrentAndNextTwoTracksPlayableOfflineAfterCacheReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "queue-cache-test-${UUID.randomUUID()}")
        val database = StandaloneDatabaseProvider(context)
        var cache = SimpleCache(directory, NoOpCacheEvictor(), database)
        try {
            val songs = List(3) { i ->
                SongItem(i.toLong(), "Lumen cache sample $i", "Test", 0, null, 0, 0, null).apply {
                    videoId = "testAudio_$i"
                    contentUri = Uri.parse("innertube://$videoId")
                }
            }
            val urls = songs.map { Uri.parse("https://media.example.test/${it.videoId}.m4a") }
            val audio = urls.associateWith { Random(it.hashCode()).nextBytes(1024 * 1024 + 731) }
            val upstream = RangeSourceFactory { audio.getValue(it) }
            fun player() = SmartAudioCache(
                cache, CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream)
            )
            coroutineScope {
                val queue = QueuePreloader(context, player(), this)
                songs.forEachIndexed { i, song ->
                    queue.putResolvedUriByVideoId(requireNotNull(song.videoId), urls[i])
                }
                queue.updatePreloadQueue(urls.first(), songs.first().videoId, songs.drop(1), metered = false)
            }
            assertEquals(audio.values.sumOf { it.size }, upstream.bytesRead)
            upstream.online = false
            val opensBeforeCutoff = upstream.opens
            cache.release()
            cache = SimpleCache(directory, NoOpCacheEvictor(), database)
            val offlinePlayer = player()
            val restored = QueuePreloader(context, offlinePlayer, this)
            songs.forEachIndexed { i, song ->
                val uri = requireNotNull(restored.resolveUpcoming(song, allowNetwork = false))
                assertEquals("lumen-cache", uri.scheme)
                DataSourceInputStream(offlinePlayer.createDataSource(), DataSpec(uri)).use {
                    assertArrayEquals(audio.getValue(urls[i]), it.readBytes())
                }
            }
            assertEquals(opensBeforeCutoff, upstream.opens)
        } finally {
            cache.release()
            SimpleCache.delete(directory, database)
            database.close()
        }
    }

    private class RangeSourceFactory(private val audioFor: (Uri) -> ByteArray) : DataSource.Factory {
        constructor(audio: ByteArray) : this({ audio })

        var online = true
        var opens = 0
        var bytesRead = 0

        override fun createDataSource(): DataSource {
            var size = 0
            val source = ByteArrayDataSource { uri -> audioFor(uri).also { size = it.size } }
            return object : DataSource by source {
                private var headers = emptyMap<String, List<String>>()

                override fun open(dataSpec: DataSpec): Long {
                    opens++
                    if (!online) throw IOException("Offline")
                    val length = minOf(source.open(dataSpec), size - dataSpec.position)
                    val end = dataSpec.position + length - 1
                    headers = mapOf(
                        "Accept-Ranges" to listOf("bytes"),
                        "Content-Length" to listOf(length.toString()),
                        "Content-Range" to listOf("bytes ${dataSpec.position}-$end/$size")
                    )
                    return length
                }

                override fun getResponseHeaders() = headers

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (!online) throw IOException("Offline")
                    val count = source.read(buffer, offset, length)
                    if (count > 0) bytesRead += count
                    return count
                }
            }
        }
    }
}
