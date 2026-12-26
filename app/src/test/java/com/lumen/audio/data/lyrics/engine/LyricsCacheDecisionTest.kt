package com.lumen.audio.data.lyrics.engine

import com.lumen.audio.data.lyrics.ConfidenceScorer
import com.lumen.audio.data.lyrics.LyricsCompleteness
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.data.lyrics.engine.LyricsDecisionEngine.FetchDecision
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsCacheDecisionTest {
    private val engine = LyricsDecisionEngine(ConfidenceScorer())

    @Test
    fun acceptedSyncedCacheDoesNotStartAnotherProviderRace() {
        val cached = LyricsResult(syncedLyrics = "[00:01.00]Cached line", isSynced = true, confidence = 0.9f)
        repeat(100) { assertEquals(FetchDecision.USE_CACHE, engine.decideFetch(cached, false)) }
    }

    @Test
    fun legacyWordByWordCacheGetsOneCompletenessReview() {
        val cached = LyricsResult(
            syncedLyrics = "[00:20.00]<00:20.00>Cached words<00:21.00>",
            providerName = "BetterLyrics",
            isSynced = true,
            isWordByWord = true,
            confidence = 0.9f
        )
        assertEquals(FetchDecision.USE_CACHE_AND_SEARCH_BACKGROUND, engine.decideFetch(cached, false))

        cached.lyricsQualityReviewVersion = LyricsCompleteness.CURRENT_REVIEW_VERSION
        assertEquals(FetchDecision.USE_CACHE, engine.decideFetch(cached, false))
    }

    @Test
    fun plainCacheCanUpgradeWhenDataSaverIsOff() {
        val cached = LyricsResult(plainLyrics = "Cached line", confidence = 0.7f)
        assertEquals(FetchDecision.USE_CACHE_AND_SEARCH_BACKGROUND, engine.decideFetch(cached, false))
    }

    @Test
    fun dataSaverKeepsUsablePlainLyricsWithoutSpeculativeUpgrade() {
        val cached = LyricsResult(plainLyrics = "Cached line", confidence = 0.7f)
        assertEquals(FetchDecision.USE_CACHE, engine.decideFetch(cached, false, allowBackgroundUpgrade = false))
    }

    @Test
    fun dataSaverStillAllowsAnIntentionalColdFetch() {
        assertEquals(FetchDecision.FETCH, engine.decideFetch(null, false, allowBackgroundUpgrade = false))
    }

    @Test
    fun negativeCacheStillExpires() {
        val negative = LyricsResult()
        assertEquals(FetchDecision.SKIP_NEGATIVE_CACHE, engine.decideFetch(negative, false, allowBackgroundUpgrade = false))
        assertEquals(FetchDecision.FETCH, engine.decideFetch(negative, true, allowBackgroundUpgrade = false))
    }
}
