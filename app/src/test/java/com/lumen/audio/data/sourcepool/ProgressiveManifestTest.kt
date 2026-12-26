package com.lumen.audio.data.sourcepool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressiveManifestTest {
    @Test fun parsesNamespacedProgressiveAudioWithAnEscapedQuery() {
        val text = """<MPD xmlns="urn:mpeg:dash:schema:mpd:2011"><Period>
            <AdaptationSet contentType="video"><BaseURL>https://media.example/clip.mp4</BaseURL></AdaptationSet>
            <AdaptationSet contentType="audio"><Representation>
              <BaseURL>https://media.example/song.flac?a=1&amp;b=2</BaseURL>
            </Representation></AdaptationSet></Period></MPD>"""
        assertEquals("https://media.example/song.flac?a=1&b=2", directMpdAudioUrl(text))
    }

    @Test fun onlyDirectUnprotectedAudioIsEligible() {
        val base = "<BaseURL>https://media.example/track.flac</BaseURL>"
        for (tag in listOf("ContentProtection", "SegmentTemplate", "SegmentList")) {
            assertNull(directMpdAudioUrl("<MPD>$base<$tag/></MPD>"))
        }
        assertNull(directMpdAudioUrl("<MPD><BaseURL>http://media.example/track.flac</BaseURL></MPD>"))
        assertNull(directMpdAudioUrl("<MPD><BaseURL>https://media.example/track.mpd</BaseURL></MPD>"))
        assertNull(directMpdAudioUrl("<!DOCTYPE MPD><MPD>$base</MPD>"))
    }

    @Test fun failedMirrorHostIsCooledForFifteenMinutes() {
        var now = 123_000L
        val cooldown = PlaybackHostCooldown { now }
        val mirror = "https://mirror.example/other.flac?revision=2"
        cooldown.reject("https://MIRROR.example/path.flac?revision=1")
        assertFalse(cooldown.usable(mirror))
        assertTrue(cooldown.usable("https://second.example/path.flac"))
        now += 899_999L
        assertFalse(cooldown.usable(mirror))
        now++
        assertTrue(cooldown.usable(mirror))
    }

    @Test fun highQualityOrDirectOutputPrioritizesHiResWithStableUserOrder() {
        val providers = listOf(HiFiProvider.SAAVN, HiFiProvider.TIDAL, HiFiProvider.KOUZU, HiFiProvider.QOBUZ)
        assertEquals(providers, providers.playbackOrder(false))
        assertEquals(listOf(HiFiProvider.TIDAL, HiFiProvider.QOBUZ, HiFiProvider.SAAVN, HiFiProvider.KOUZU),
            providers.playbackOrder(true))
        assertTrue(preferHiRes("High", false, false))
        assertTrue(preferHiRes("Normal", true, false))
        assertTrue(preferHiRes("Normal", false, true))
        assertFalse(preferHiRes("Normal", false, false))
    }

    @Test fun lossyCandidatesAreHeldUntilLosslessSearchCompletesUnlessTheUserOptsOut() {
        assertTrue(shouldUseLosslessCandidate(isFlac = true, deferLossyFallback = true))
        assertFalse(shouldUseLosslessCandidate(isFlac = false, deferLossyFallback = true))
        assertTrue(shouldUseLosslessCandidate(isFlac = false, deferLossyFallback = false))
    }
}
