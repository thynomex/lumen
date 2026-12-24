package com.lumen.audio.model

import com.lumen.audio.util.LocalArtworkDiskBuckets
import org.junit.Assert.assertEquals
import org.junit.Test

class ArtworkSizingTest {

    @Test
    fun googleUserContentUrlsUseTieredBuckets() {
        val raw = "https://lh3.googleusercontent.com/abc123=w120-h120-l90-rj"
        assertEquals(
            "https://lh3.googleusercontent.com/abc123=w256-h256-l85-rj",
            SongItem.sizedThumbnailUrl(raw, 160)
        )
        assertEquals(
            "https://lh3.googleusercontent.com/abc123=w256-h256-l85-rj",
            SongItem.sizedThumbnailUrl(raw, 256)
        )
        assertEquals(
            "https://lh3.googleusercontent.com/abc123=w512-h512-l88-rj",
            SongItem.sizedThumbnailUrl(raw, 384)
        )
        assertEquals(
            "https://lh3.googleusercontent.com/abc123=w1000-h1000-l90-rj",
            SongItem.sizedThumbnailUrl(raw, 1000)
        )
        assertEquals(
            "https://lh3.googleusercontent.com/abc123=w1000-h1000-l90-rj",
            SongItem.enhanceThumbnailUrl(raw)
        )
    }

    @Test
    fun youtubeThumbnailsStepDownForSmallRows() {
        val yt = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
            SongItem.sizedThumbnailUrl(yt, 160)
        )
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            SongItem.sizedThumbnailUrl(yt, 512)
        )
    }

    @Test
    fun nonCdnUrlsRemainUntouched() {
        val other = "https://cdn.example.com/cover.jpg"
        assertEquals(other, SongItem.sizedThumbnailUrl(other, 160))
    }

    @Test
    fun localArtworkDiskBucketsQuantizeCleanly() {
        assertEquals(256, LocalArtworkDiskBuckets.bucketFor(120))
        assertEquals(256, LocalArtworkDiskBuckets.bucketFor(256))
        assertEquals(512, LocalArtworkDiskBuckets.bucketFor(384))
        assertEquals(1024, LocalArtworkDiskBuckets.bucketFor(900))
        assertEquals("key:d256", LocalArtworkDiskBuckets.cacheKey("key", 256))
    }
}
