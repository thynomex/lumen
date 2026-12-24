package com.lumen.audio.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalArtworkNegativeCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun persistsAndReloadsNegativeEntriesAcrossRestarts() {
        val backing = File(tempFolder.root, "image_cache/local_art_negative_v1.txt")
        val first = LocalArtworkNegativeCache(backing)
        assertFalse(first.contains("local-art-v1:content://media/1:/a.mp3:10:0"))
        assertTrue(first.markMissing("local-art-v1:content://media/1:/a.mp3:10:0"))
        assertFalse(first.markMissing("local-art-v1:content://media/1:/a.mp3:10:0"))
        first.flush()

        val reloaded = LocalArtworkNegativeCache(backing)
        assertTrue(reloaded.contains("local-art-v1:content://media/1:/a.mp3:10:0"))
        assertFalse(reloaded.contains("local-art-v1:content://media/1:/a.mp3:11:0"))
    }

    @Test
    fun removeByPrefixInvalidatesOnlyMatchingTrack() {
        val backing = File(tempFolder.root, "neg.txt")
        val cache = LocalArtworkNegativeCache(backing)
        cache.markMissing("local-art-v1:content://media/1:/a.mp3:10:0")
        cache.markMissing("local-art-v1:content://media/1:/a.mp3:10:1")
        cache.markMissing("local-art-v1:content://media/2:/b.mp3:20:0")
        cache.flush()

        assertTrue(cache.removeByPrefix("local-art-v1:content://media/1:"))
        cache.flush()

        val reloaded = LocalArtworkNegativeCache(backing)
        assertFalse(reloaded.contains("local-art-v1:content://media/1:/a.mp3:10:0"))
        assertFalse(reloaded.contains("local-art-v1:content://media/1:/a.mp3:10:1"))
        assertTrue(reloaded.contains("local-art-v1:content://media/2:/b.mp3:20:0"))
    }

    @Test
    fun respectsMaxCapacityAndClearRemovesBackingFile() {
        val backing = File(tempFolder.root, "bounded.txt")
        val cache = LocalArtworkNegativeCache(backing, maxEntries = 2)
        cache.markMissing("k1")
        cache.markMissing("k2")
        cache.markMissing("k3")
        cache.flush()

        val reloaded = LocalArtworkNegativeCache(backing, maxEntries = 2)
        assertFalse(reloaded.contains("k1"))
        assertTrue(reloaded.contains("k2"))
        assertTrue(reloaded.contains("k3"))

        reloaded.clear()
        assertFalse(backing.exists())
        assertFalse(reloaded.contains("k2"))
    }
}
