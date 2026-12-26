package com.lumen.audio.data.innertube

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkedRangeDataSourceTest {
    @Test fun onlyGoogleVideoStreamsUseBoundedChunks() {
        assertTrue(ChunkedRangeDataSource.shouldChunk("rr3---sn-a5mekn6k.googlevideo.com"))
        assertFalse(ChunkedRangeDataSource.shouldChunk("audio.tidal.com"))
        assertFalse(ChunkedRangeDataSource.shouldChunk("cdn.example.net"))
        assertTrue(ChunkedRangeDataSource.shouldChunk("GOOGLEVIDEO.COM"))
        assertTrue(ChunkedRangeDataSource.shouldChunk("media.googlevideo.com."))
        assertFalse(ChunkedRangeDataSource.shouldChunk("notgooglevideo.com"))
        assertFalse(ChunkedRangeDataSource.shouldChunk("googlevideo.com.example"))
        assertFalse(ChunkedRangeDataSource.shouldChunk(null))
    }

    @Test
    fun resolveChunkSizeMatchesClientAndLosslessCdnRules() {
        assertEquals(ChunkedRangeDataSource.VR_TV_CHUNK_SIZE, ChunkedRangeDataSource.resolveChunkSize(
            "rr3---sn-a5mekn6k.googlevideo.com", "ANDROID_VR", ChunkedRangeDataSource.DEFAULT_CHUNK_SIZE))
        assertEquals(ChunkedRangeDataSource.VR_TV_CHUNK_SIZE, ChunkedRangeDataSource.resolveChunkSize(
            "rr1---sn-h5qzened.googlevideo.com", "TVHTML5_SIMPLY", ChunkedRangeDataSource.DEFAULT_CHUNK_SIZE))
        assertEquals(ChunkedRangeDataSource.DEFAULT_CHUNK_SIZE, ChunkedRangeDataSource.resolveChunkSize(
            "rr1---sn-h5qzened.googlevideo.com", "WEB_REMIX", ChunkedRangeDataSource.DEFAULT_CHUNK_SIZE))
        assertEquals(ChunkedRangeDataSource.LARGE_CDN_CHUNK_SIZE, ChunkedRangeDataSource.resolveChunkSize(
            "sp-pr-cf.audio.tidal.com", null, ChunkedRangeDataSource.DEFAULT_CHUNK_SIZE))
    }

    @Test
    fun parsesTotalFromHeadersAcrossCaseAndFormats() {
        assertEquals(3456789L, ChunkedRangeDataSource.parseTotalFromHeaders(
            mapOf("Content-Range" to listOf("bytes 0-524287/3456789"))))
        assertEquals(12345L, ChunkedRangeDataSource.parseTotalFromHeaders(
            mapOf("content-range" to listOf("bytes */12345"))))
        assertNull(ChunkedRangeDataSource.parseTotalFromHeaders(mapOf("Content-Range" to listOf("bytes 0-100/*"))))
        assertNull(ChunkedRangeDataSource.parseTotalFromHeaders(emptyMap()))
    }

    @Test
    fun computesKnownEndUsingTheTighterBound() {
        val unset = C.LENGTH_UNSET.toLong()
        assertEquals(1500L, ChunkedRangeDataSource.computeKnownEnd(500L, 1000L, 2000L))
        assertEquals(1200L, ChunkedRangeDataSource.computeKnownEnd(500L, 1000L, 1200L))
        assertEquals(2000L, ChunkedRangeDataSource.computeKnownEnd(500L, unset, 2000L))
        assertNull(ChunkedRangeDataSource.computeKnownEnd(500L, unset, null))
    }

    @Test
    fun retriesPrematureEofOnlyOnceWhenBytesRemain() {
        assertTrue(ChunkedRangeDataSource.shouldRetryAfterPrematureEof(1024L, false))
        assertTrue(ChunkedRangeDataSource.shouldRetryAfterPrematureEof(C.LENGTH_UNSET.toLong(), false))
        assertFalse(ChunkedRangeDataSource.shouldRetryAfterPrematureEof(1024L, true))
        assertFalse(ChunkedRangeDataSource.shouldRetryAfterPrematureEof(0L, false))
    }

    @Test
    fun preserves256KbVideoChunksOnGoogleVideo() {
        val videoBytes = 256 * 1024L
        assertEquals(videoBytes, ChunkedRangeDataSource.resolveChunkSize(
            "rr2---sn-a5mekn6k.googlevideo.com", "ANDROID_VR", videoBytes))
        assertEquals(videoBytes, ChunkedRangeDataSource.resolveChunkSize(
            "rr2---sn-a5mekn6k.googlevideo.com", "WEB", videoBytes))
    }

    @Test
    fun refreshRequiresTheSameStreamShape() {
        assertTrue(ChunkedRangeDataSource.isSameStreamShape("251", "4500123", "251", "4500123"))
        assertTrue(ChunkedRangeDataSource.isSameStreamShape("251", null, "251", "4500123"))
        assertFalse(ChunkedRangeDataSource.isSameStreamShape("251", "4500123", "140", "4500123"))
        assertFalse(ChunkedRangeDataSource.isSameStreamShape("251", "4500123", "251", "4500999"))
    }
}
