package com.lumen.audio.data.lyrics

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LyricsOffsetStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    @Test fun timingAdjustmentMovesHighlightsAndSeeksInOppositeDirections() {
        val key = TrackMetadata(cleanedTitle = "Test", cleanedArtist = "Test", durationMs = 180000).getCacheKey()
        LyricsOffsetStore(File(temporary.root, "offsets.json")).use { store ->
            val clock = store.observe(key)
            for (offset in listOf(500L, -500L, 0L)) {
                store.setOffset(key, offset)
                val seek = lyricsSeekMs(2000L, clock.value)
                assertEquals(2000 - offset.toInt(), seek)
                assertEquals(2000, lyricsPositionMs(seek, clock.value))
            }
            assertEquals(0, lyricsSeekMs(100L, 500L))
            assertEquals(-400, lyricsPositionMs(100, -500L))
            assertEquals(Int.MAX_VALUE, lyricsSeekMs(Long.MAX_VALUE, -500L))
        }
    }
    @Test fun clampsAndPersistsBeforeDebounceWithImmediateMemoryReads() {
        val file = File(temporary.root, "offsets.json")
        LyricsOffsetStore(file).use { store ->
            store.awaitLoaded()
            assertEquals(5000L, store.setOffset("song", Long.MAX_VALUE))
            assertEquals(5000L, store.getOffset("song"))
            assertEquals(-5000L, store.setOffset("other", Long.MIN_VALUE))
            store.awaitWrites()
        }
        LyricsOffsetStore(file).use { restored ->
            restored.awaitLoaded()
            assertEquals(5000L, restored.getOffset("song"))
            assertEquals(-5000L, restored.getOffset("other"))
            assertEquals(0L, restored.getOffset("missing"))
        }
    }
    @Test fun concurrentAdjustmentsAndAtomicJsonSnapshot() {
        val file = File(temporary.root, "offsets.json")
        LyricsOffsetStore(file).use { store ->
            val workers = Executors.newFixedThreadPool(4)
            try {
                repeat(100) { workers.submit { store.adjustOffset("same", 1) } }
                workers.shutdown()
                assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS))
                store.awaitWrites()
                assertEquals(100L, store.getOffset("same"))
                assertEquals(100L, JsonParser.parseString(file.readText()).asJsonObject["same"].asLong)
                assertFalse(File(file.path + ".tmp").exists())
                assertFalse(File(file.path + ".bak").exists())
            } finally { workers.shutdownNow() }
        }
    }
    @Test fun preRestoreMutationPreservesOtherTracksAndLatestValue() {
        val file = File(temporary.root, "offsets.json")
        file.writeText("""{"song":"100","untouched":"200"}""")
        LyricsOffsetStore(file).use { store ->
            store.setOffset("song", 50)
            store.awaitWrites()
            assertEquals(50L, store.getOffset("song"))
            assertEquals(200L, store.getOffset("untouched"))
            assertEquals(50L, store.observe("song").value)
        }
    }
    @Test fun corruptJsonAndCrashBackupRecoverSafely() {
        val file = File(temporary.root, "offsets.json")
        file.writeText("broken")
        File(file.path + ".bak").writeText("""{"song":"9000"}""")
        LyricsOffsetStore(file).use { store -> store.awaitLoaded(); assertEquals(5000L, store.getOffset("song")) }
        file.writeText("broken")
        LyricsOffsetStore(file).use { store -> store.awaitLoaded(); assertEquals(0L, store.getOffset("song")); store.setOffset("song", 50) }
    }
}

