package com.lumen.audio.ui.canvas

import com.lumen.audio.model.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class TrackCanvasResolverTest {
    @Test fun lookupCanWarmPausedAndBackgroundPlaybackWithoutStartingVideo() {
        assertTrue(CanvasResolutionPolicy.shouldResolve(enabled = true, offline = false, dataSaver = false, quality = "High"))
        assertTrue(CanvasResolutionPolicy.shouldResolve(enabled = true, offline = true, dataSaver = true, quality = "Data Saver"))
        assertFalse(CanvasResolutionPolicy.shouldResolve(enabled = false, offline = false, dataSaver = false, quality = "High"))
        assertFalse(CanvasResolutionPolicy.shouldResolve(enabled = true, offline = false, dataSaver = true, quality = "High"))
        assertFalse(CanvasResolutionPolicy.shouldResolve(enabled = true, offline = false, dataSaver = false, quality = "Data Saver"))

        for (expanded in listOf(false, true)) for (playing in listOf(false, true)) for (foreground in listOf(false, true)) {
            assertEquals(expanded && playing && foreground,
                CanvasResolutionPolicy.shouldRender(expanded, playing, foreground))
        }
    }

    @Test fun normalizedTitlesPreserveRawFallbackAndRejectMismatchedArtists() {
        val candidates = CanvasSongQuery.candidates("Song (Official Music Video) [HD]", "Artist feat. Guest")
        assertEquals(CanvasSongQuery("Song", "Artist"), candidates.first())
        assertEquals(CanvasSongQuery("Song (Official Music Video) [HD]", "Artist feat. Guest"), candidates.last())
        assertTrue(candidates.first().matches("song", "ARTIST & Guest"))
        assertFalse(candidates.first().matches("Song", "Someone Else"))
        assertEquals(1, CanvasSongQuery.candidates("Unchanged", "Solo").size)
        assertTrue(CanvasSongQuery.candidates("Song", "").isEmpty())
    }

    @Test fun albumMetadataChangesInvalidateTheTrackCanvasCacheKey() {
        val song = SongItem.createOnlineSong("video", "Song", "Artist", null, 1000L, null)
        val withoutAlbum = trackCanvasCacheKey(song, "spotify,apple_music")
        val repairedSong = song.copy(albumId = 42L).apply { albumName = "Album" }
        val repairedAlbum = trackCanvasCacheKey(repairedSong, "spotify,apple_music")

        assertFalse(withoutAlbum == repairedAlbum)
    }

    @Test fun onlyProgressiveWebClipsArePreloaded() {
        assertTrue(CanvasMediaCache.canPreload("https://video.example.com/clip.mp4?quality=high"))
        assertTrue(CanvasMediaCache.canPreload("https://video.example.com/clip.mov?quality=high"))
        assertFalse(CanvasMediaCache.canPreload("https://video.example.com/clip.m3u8"))
        assertFalse(CanvasMediaCache.canPreload("http://video.example.com/clip.mp4"))
        assertFalse(CanvasMediaCache.canPreload("https://127.0.0.1/clip.mp4"))
    }

    private fun response(url: String): ByteArray {
        val data = url.toByteArray()
        val entity = byteArrayOf(18, data.size.toByte()) + data
        return byteArrayOf(10, entity.size.toByte()) + entity
    }

    @Test fun acceptsCanvasUrlAndSkipsUnknownFields() {
        val url = "https://canvaz.scdn.co/example.mp4"
        assertEquals(url, TrackCanvasResolver.canvasFromProto(byteArrayOf(16, 1) + response(url)))
    }

    @Test fun discardsIncompleteOrNonVideoEntries() {
        assertNull(TrackCanvasResolver.canvasFromProto(byteArrayOf(10, 99, 18, 1)))
        assertNull(TrackCanvasResolver.canvasFromProto(response("https://example.com/cover.jpg")))
        assertNull(TrackCanvasResolver.canvasFromProto(response("http://example.com/media.mp4")))
    }
}
