package com.lumen.audio.ui.player.share.theme

import com.lumen.audio.ui.player.LyricsExportTiming
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LyricsExportPolicyTest {
    @Test fun externalClockAvoidsFrameRoundingDrift() {
        val start = 7_500L
        assertEquals(60, LyricsExportTiming.FPS)
        assertEquals(3_330L, LyricsExportTiming.frameCount(55_500L))
        assertEquals(61L, LyricsExportTiming.frameCount(1_001L))
        assertEquals(start, LyricsExportTiming.positionMs(start, -1L))
        assertEquals(start + 55_500L, LyricsExportTiming.positionMs(start, 55_500_000L))
        assertEquals(start + 16L, LyricsExportTiming.positionMs(start, 16_666L))
        assertEquals(start + 5L, LyricsExportTiming.positionMs(start, 5_000L))
    }

    @Test fun forbiddenCanvasTriesAlternateThenFluidAndNeverFetchesWhileOffline() = runBlocking {
        val calls = mutableListOf<String>()
        val policy = ShareVideoBackgroundPolicy
        suspend fun resolve(offline: Boolean, alternateStatus: Int): String? =
            policy.firstUsableCanvas("https://a.invalid", "https://b.invalid", offline) { url ->
                calls += url
                val status = if (url.contains("a.invalid")) 403 else alternateStatus
                if (policy.canReadCanvasResponse(status)) "local-video" else null
            }
        assertEquals("local-video", resolve(false, 200))
        assertEquals(listOf("https://a.invalid", "https://b.invalid"), calls)
        calls.clear()
        assertNull(resolve(false, 403))
        assertEquals(2, calls.size)
        calls.clear()
        assertNull(resolve(true, 200))
        assertTrue(calls.isEmpty())
    }

    @Test fun staleSurfaceRequestsAreRejectedAndRepeatedTeardownIsHarmless() {
        val lifetime = ShareSurfaceLifetime()
        var stops = 0
        repeat(30) {
            val first = lifetime.begin()!!
            assertTrue(lifetime.accepts(first))
            lifetime.detach { stops++ }
            assertFalse(lifetime.accepts(first))
            lifetime.detach { stops++ }
            val replacement = lifetime.begin()!!
            assertFalse(lifetime.accepts(first))
            assertTrue(lifetime.accepts(replacement))
            lifetime.detach { stops++ }
        }
        val pending = lifetime.begin()!!
        lifetime.close { stops++ }
        lifetime.close { stops++ }
        lifetime.detach { stops++ }
        assertEquals(61, stops)
        assertFalse(lifetime.accepts(pending))
        assertNull(lifetime.begin())
    }
}
