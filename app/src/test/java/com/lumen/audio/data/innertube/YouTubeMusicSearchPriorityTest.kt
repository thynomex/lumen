package com.lumen.audio.data.innertube

import com.metrolist.innertubex.pages.PageContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class YouTubeMusicSearchPriorityTest {

    private fun songResult(id: String) = SearchResult(
        items = listOf(SearchItem.Song(OnlineSong(videoId = id, title = "Track $id", artist = "Artist")))
    )

    @Test
    fun primarySearchPrefersAndroidMusicOverInnerTubeXAndWebRemix() = runBlocking {
        val calls = mutableListOf<String>()

        val result = YouTubeMusic.executeSearchWithFallback(
            androidMusic = {
                calls += "android_music"
                songResult("am-1")
            },
            innerTubeX = {
                calls += "innertubex"
                songResult("itx-1")
            },
            webRemix = {
                calls += "web_remix"
                songResult("web-1")
            },
            onFallback = { _, _ -> }
        )

        assertEquals(listOf("android_music"), calls)
        assertEquals("am-1", (result.items.single() as SearchItem.Song).song.videoId)
    }

    @Test
    fun searchFallsBackFromAndroidMusicToInnerTubeXBeforeWebRemix() = runBlocking {
        val calls = mutableListOf<String>()

        val result = YouTubeMusic.executeSearchWithFallback(
            androidMusic = {
                calls += "android_music"
                throw IOException("ANDROID_MUSIC unavailable")
            },
            innerTubeX = {
                calls += "innertubex"
                songResult("itx-2")
            },
            webRemix = {
                calls += "web_remix"
                songResult("web-2")
            },
            onFallback = { _, _ -> }
        )

        assertEquals(listOf("android_music", "innertubex"), calls)
        assertEquals("itx-2", (result.items.single() as SearchItem.Song).song.videoId)
    }

    @Test
    fun searchFallsBackToWebRemixWhenAndroidMusicAndInnerTubeXReturnEmpty() = runBlocking {
        val calls = mutableListOf<String>()

        val result = YouTubeMusic.executeSearchWithFallback(
            androidMusic = {
                calls += "android_music"
                SearchResult(emptyList())
            },
            innerTubeX = {
                calls += "innertubex"
                SearchResult(emptyList())
            },
            webRemix = {
                calls += "web_remix"
                songResult("web-3")
            },
            onFallback = { _, _ -> }
        )

        assertEquals(listOf("android_music", "innertubex", "web_remix"), calls)
        assertEquals("web-3", (result.items.single() as SearchItem.Song).song.videoId)
    }

    @Test
    fun continuationFromInnerTubeXRoutesToInnerTubeXFirst() = runBlocking {
        val token = "itx-cont-token-priority-test"
        InnerTubePageMapper.rememberContinuation(PageContinuation(token = token, visitorData = "vd"))
        assertTrue(InnerTubePageMapper.hasCachedContinuation(token))
        assertFalse(InnerTubePageMapper.hasCachedContinuation("am-cont-token-uncached"))

        val calls = mutableListOf<String>()
        val result = YouTubeMusic.executeSearchWithFallback(
            androidMusic = {
                calls += "android_music"
                songResult("am-cont")
            },
            innerTubeX = {
                calls += "innertubex"
                songResult("itx-cont")
            },
            webRemix = {
                calls += "web_remix"
                songResult("web-cont")
            },
            preferInnerTubeX = InnerTubePageMapper.hasCachedContinuation(token),
            onFallback = { _, _ -> }
        )

        assertEquals(listOf("innertubex"), calls)
        assertEquals("itx-cont", (result.items.single() as SearchItem.Song).song.videoId)
    }

    @Test(expected = CancellationException::class)
    fun cancellationPropagatesWithoutFallingBack() = runBlocking {
        YouTubeMusic.executeSearchWithFallback(
            androidMusic = { throw CancellationException("cancelled") },
            innerTubeX = { songResult("should-not-run") },
            webRemix = { songResult("should-not-run") },
            onFallback = { _, _ -> }
        )
        Unit
    }
}
