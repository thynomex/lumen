package com.lumen.audio.data.lyrics.engine

import com.lumen.audio.data.lyrics.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LyricsDiskCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun diskLruEvictsTheLeastRecentlyReadEntryAndSurvivesRestart() {
        val directory = temporary.newFolder()
        var clock = 1_000L
        val cache = LyricsDiskLruCache(directory, maxEntries = 2, now = { clock++ })
        assertTrue(cache.put(entry("first")))
        assertTrue(cache.put(entry("second")))
        assertNotNull(cache.get("first"))
        assertTrue(cache.put(entry("third")))
        val restarted = LyricsDiskLruCache(directory, maxEntries = 2)
        assertNotNull(restarted.get("first"))
        assertNull(restarted.get("second"))
        assertNotNull(restarted.get("third"))
        assertEquals(2, directory.listFiles()!!.count { it.extension == "json" })
    }

    @Test fun restartedLruRetainsMonotonicOrderWhenPriorWritesWereInTheSameMillisecond() {
        val directory = temporary.newFolder()
        val first = LyricsDiskLruCache(directory, maxEntries = 2, now = { 1_000 })
        first.put(entry("first"))
        first.put(entry("second"))
        val restarted = LyricsDiskLruCache(directory, maxEntries = 2, now = { 1_000 })
        assertNotNull(restarted.get("first"))
        restarted.put(entry("third"))
        assertNotNull(restarted.get("first"))
        assertNull(restarted.get("second"))
    }

    @Test fun boundedMemoryCacheStillWorksWhenDiskStorageIsUnavailable() {
        val directory = temporary.newFile()
        val track = TrackMetadata(cleanedTitle = "Title")
        LyricsCacheManager(directory).use { cache ->
            val first = LyricsResult(plainLyrics = "First").prepareParsedLines()
            cache.put(track, first)
            assertSame(first, cache.get(track))
            val upgraded = LyricsResult(plainLyrics = "Upgraded").prepareParsedLines()
            cache.put(track, upgraded)
            assertSame(upgraded, cache.get(track))
            cache.awaitIdle()
            assertSame(upgraded, cache.get(track))
        }
    }

    @Test fun pendingDiskWriteCannotOverwriteANewerPreparedMemoryResult() {
        val directory = temporary.newFolder()
        val track = TrackMetadata(cleanedTitle = "Title")
        val first = LyricsResult(plainLyrics = "First").prepareParsedLines()
        val upgraded = LyricsResult(plainLyrics = "Upgraded").prepareParsedLines()
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        LyricsCacheManager(directory, prepareResult = { result ->
            if (result === first) {
                writing.countDown()
                check(release.await(2, TimeUnit.SECONDS))
            }
            result.prepareParsedLines()
        }).use { cache ->
            try {
                cache.put(track, first)
                assertTrue(writing.await(2, TimeUnit.SECONDS))
                cache.put(track, upgraded)
                assertSame(upgraded, cache.get(track))
            } finally { release.countDown() }
            cache.awaitIdle()
            assertSame(upgraded, cache.get(track))
        }
    }

    @Test fun totalBytesAndEntryBytesAreBoundedIncludingNegativeEntries() {
        val directory = temporary.newFolder()
        val cache = LyricsDiskLruCache(directory, maxBytes = 1_500, maxEntryBytes = 1_000, maxEntries = 4)
        repeat(10) { assertTrue(cache.put(entry("key$it", "x".repeat(400)))) }
        assertTrue(directory.listFiles()!!.sumOf { it.length() } <= 1_500)
        assertNotNull(cache.get("key9"))
        assertNull(cache.get("key0"))
        assertFalse(cache.put(entry("oversized", "x".repeat(2_000))))
        assertNull(cache.get("oversized"))
        repeat(20) { cache.put(LyricsDiskLruCache.Entry("negative$it", null, Long.MAX_VALUE)) }
        assertTrue(directory.listFiles()!!.count { it.extension == "json" } <= 4)
        assertTrue(directory.listFiles()!!.sumOf { it.length() } <= 1_500)
    }

    @Test fun corruptTruncatedMismatchedAndOversizedFilesAreTreatedAsMisses() {
        val directory = temporary.newFolder()
        val cache = LyricsDiskLruCache(directory, maxEntryBytes = 1_000)
        cache.put(entry("broken"))
        listOf("{", "null", "{}", "x".repeat(1_001)).forEach { contents ->
            val file = cache.fileFor("broken")
            file.writeText(contents)
            assertNull(cache.get("broken"))
            assertFalse(file.exists())
        }
        cache.put(entry("different"))
        cache.fileFor("different").copyTo(cache.fileFor("broken"))
        assertNull(cache.get("broken"))
        assertNotNull(cache.get("different"))
    }

    @Test fun interruptedWriteRecoveryRestoresBackupAndRemovesTemporaryFiles() {
        val directory = temporary.newFolder()
        val original = LyricsDiskLruCache(directory)
        original.put(entry("key"))
        val file = original.fileFor("key")
        assertTrue(file.renameTo(File(directory, file.name + ".bak")))
        File(directory, "unfinished.tmp").writeText("partial write")
        val recovered = LyricsDiskLruCache(directory)
        assertEquals("Lyrics", recovered.get("key")!!.result!!.plainLyrics)
        assertEquals(listOf("json"), directory.listFiles()!!.map { it.extension })
        assertTrue(recovered.put(entry("key", "Replacement")))
        assertEquals("Replacement", LyricsDiskLruCache(directory).get("key")!!.result!!.plainLyrics)
    }

    @Test fun unicodeTracksRemainSeparateInTheMemoryAndDiskCaches() {
        val directory = temporary.newFolder()
        val first = TrackMetadata(cleanedTitle = "群青", cleanedArtist = "歌手")
        val second = TrackMetadata(cleanedTitle = "夜に駆ける", cleanedArtist = "歌手")
        LyricsCacheManager(directory).use { cache ->
            cache.put(first, LyricsResult(plainLyrics = "First"))
            cache.put(second, LyricsResult(plainLyrics = "Second"))
            cache.awaitIdle()
            assertEquals("First", cache.get(first)!!.plainLyrics)
            assertEquals("Second", cache.get(second)!!.plainLyrics)
        }
        LyricsCacheManager(directory).use { cache ->
            assertEquals("First", cache.get(first)!!.plainLyrics)
            assertEquals("Second", cache.get(second)!!.plainLyrics)
        }
    }

    @Test fun ttmlDiskReloadParsesOnIoOnceAndThenUsesTheSameMemoryResult() {
        val directory = temporary.newFolder()
        val track = TrackMetadata(cleanedTitle = "Title", cleanedArtist = "Artist", durationMs = 180_000)
        val parsingThread = AtomicReference<String>()
        var parses = 0
        val prepare: (LyricsResult) -> Unit = { result ->
            result.prepareParsedLines { content ->
                parsingThread.set(Thread.currentThread().name)
                parses++
                parseForJvm(content)
            }
        }
        LyricsCacheManager(directory, prepareResult = prepare).use { cache ->
            val result = LyricsResult(
                syncedLyrics = LyricsParsingTest.wordTtml(20), confidence = 0.95f,
                lyricsQualityReviewVersion = LyricsCompleteness.CURRENT_REVIEW_VERSION
            )
            cache.put(track, result)
            cache.awaitIdle()
            assertEquals(1, parses)
        }
        LyricsCacheManager(directory, prepareResult = prepare).use { cache ->
            val reloaded = cache.get(track)!!
            assertTrue(reloaded.isSynced && reloaded.isWordByWord)
            assertEquals("LyricsCacheIO", parsingThread.get())
            repeat(10) { assertSame(reloaded, cache.get(track)) }
            assertEquals(2, parses)
            assertEquals(LyricsDecisionEngine.FetchDecision.USE_CACHE,
                LyricsDecisionEngine(ConfidenceScorer()).decideFetch(reloaded, false))
        }
        val json = directory.listFiles()!!.single { it.extension == "json" }.readText()
        assertFalse(json.contains("parsedLines"))
        assertFalse(json.contains("parsedContent"))
    }

    @Test fun mainCallerOnlyWarmsDiskCacheAndNeverParsesOnTheCallingThread() {
        val directory = temporary.newFolder()
        val track = TrackMetadata(cleanedTitle = "Title")
        LyricsCacheManager(directory).use { cache ->
            cache.put(track, LyricsResult(syncedLyrics = "[00:01.00]Line"))
            cache.awaitIdle()
        }
        val main = Thread.currentThread()
        val parsingThread = AtomicReference<Thread>()
        LyricsCacheManager(directory, isMainThread = { Thread.currentThread() === main }, prepareResult = {
            parsingThread.set(Thread.currentThread())
            it.prepareParsedLines()
        }).use { cache ->
            assertNull(cache.get(track))
            cache.awaitIdle()
            assertNotSame(main, parsingThread.get())
            assertNotNull(cache.get(track))
        }
    }

    @Test fun negativeTtlExpiresAndInstrumentalMarkersSurviveRestartWithoutDeepSearch() {
        val directory = temporary.newFolder()
        val track = TrackMetadata(cleanedTitle = "Missing")
        var now = 10_000L
        LyricsCacheManager(directory, now = { now }).use { cache ->
            cache.putNegative(track)
            cache.awaitIdle()
            assertTrue(cache.isNegativeCacheActive(track))
            now += 31 * 60 * 1_000
            assertFalse(cache.isNegativeCacheActive(track))
            cache.put(track, LyricsResult(isInstrumental = true))
            cache.awaitIdle()
            assertFalse(cache.isNegativeCacheActive(track))
        }
        LyricsCacheManager(directory, now = { now }).use { cache ->
            val instrumental = cache.get(track)!!
            assertTrue(instrumental.isInstrumental)
            assertEquals(LyricsDecisionEngine.FetchDecision.USE_CACHE,
                LyricsDecisionEngine(ConfidenceScorer()).decideFetch(instrumental, false))
        }
    }

    private fun entry(key: String, text: String = "Lyrics") =
        LyricsDiskLruCache.Entry(key, LyricsResult(plainLyrics = text))
}
