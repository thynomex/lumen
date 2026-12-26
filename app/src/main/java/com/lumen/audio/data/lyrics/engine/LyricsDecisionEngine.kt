package com.lumen.audio.data.lyrics.engine

import com.lumen.audio.data.lyrics.ConfidenceScorer
import com.lumen.audio.data.lyrics.LyricsCompleteness
import com.lumen.audio.data.lyrics.LyricsResult

/**
 * The "brain" of the lyrics system.
 * Decides what action to take based on current state, cached data, and new
 * results.
 */
class LyricsDecisionEngine(private val scorer: ConfidenceScorer) {
    /** Only an absent or rejected match can justify alternate-query HTTP rounds. */
    internal fun resolveSearch(result: LyricsResult?, deepSearch: () -> LyricsResult?): LyricsResult? =
        when (decide(result, null)) {
            Decision.NO_RESULT, Decision.REJECT -> deepSearch()
            else -> result
        }

    /**
     * Decide what to do with a new lyrics result.
     */
    fun decide(newResult: LyricsResult?, currentlyShowing: LyricsResult?): Decision {
        if (newResult?.isInstrumental == true && !newResult.hasLyrics()) {
            return if (currentlyShowing?.hasLyrics() == true) Decision.KEEP_CURRENT
            else Decision.MARK_INSTRUMENTAL
        }
        if (newResult == null || !newResult.hasLyrics()) {
            if (currentlyShowing != null && currentlyShowing.hasLyrics()) {
                return Decision.KEEP_CURRENT // Don't replace good lyrics with nothing
            }
            return Decision.NO_RESULT
        }

        val confidence = newResult.confidence

        // No current lyrics → any valid result is better than nothing
        if (currentlyShowing == null || !currentlyShowing.hasLyrics()) {
            return when {
                confidence >= ConfidenceScorer.THRESHOLD_ACCEPT -> Decision.ACCEPT
                confidence >= ConfidenceScorer.THRESHOLD_SHOW -> Decision.SHOW_AND_CONTINUE
                else -> Decision.REJECT
            }
        }

        // We have current lyrics — should we replace them?
        val currentConfidence = currentlyShowing.confidence

        if (confidence >= ConfidenceScorer.THRESHOLD_SHOW &&
            LyricsCompleteness.isStrictlyMoreComplete(newResult, currentlyShowing)) {
            return Decision.ACCEPT
        }
        if (LyricsCompleteness.isStrictlyMoreComplete(currentlyShowing, newResult)) {
            return Decision.KEEP_CURRENT
        }

        // Upgrade: synced → word-by-word (highest priority upgrade)
        if (!currentlyShowing.isWordByWord && newResult.isWordByWord && confidence >= ConfidenceScorer.THRESHOLD_SHOW) {
            return Decision.REPLACE_WITH_WORD_BY_WORD
        }

        // Upgrade: unsynced → synced
        if (!currentlyShowing.isSynced && newResult.isSynced && confidence >= ConfidenceScorer.THRESHOLD_SHOW) {
            return Decision.REPLACE_UNSYNCED
        }

        if (currentlyShowing.isWordByWord && !newResult.isWordByWord) return Decision.KEEP_CURRENT

        // Higher confidence replacement
        if (confidence > currentConfidence + 0.1f) {
            // Protect against downgrading from synced to unsynced
            if (currentlyShowing.isSynced && !newResult.isSynced) {
                if (currentConfidence >= 0.45f) {
                    return Decision.KEEP_CURRENT
                }
            }
            return Decision.ACCEPT
        }

        // Current is fine, keep it
        return Decision.KEEP_CURRENT
    }

    /**
     * Decide whether to initiate a fetch, based on cache state.
     */
    fun decideFetch(
        cachedResult: LyricsResult?,
        isNegativeCacheExpired: Boolean,
        allowBackgroundUpgrade: Boolean = true
    ): FetchDecision {
        if (cachedResult?.isInstrumental == true) return FetchDecision.USE_CACHE
        if (cachedResult != null && cachedResult.hasLyrics()) {
            // Useful cached lyrics avoid speculative provider traffic while saving data.
            if (!allowBackgroundUpgrade) return FetchDecision.USE_CACHE
            // Recheck legacy word-timed caches once under the provider-completeness policy.
            if (cachedResult.isWordByWord &&
                cachedResult.lyricsQualityReviewVersion < LyricsCompleteness.CURRENT_REVIEW_VERSION) {
                return FetchDecision.USE_CACHE_AND_SEARCH_BACKGROUND
            }
            // Accepted synced lyrics do not need a full provider search on every play.
            if ((cachedResult.isSynced || cachedResult.isWordByWord) &&
                cachedResult.confidence >= ConfidenceScorer.THRESHOLD_ACCEPT) {
                return FetchDecision.USE_CACHE
            }
            if (!cachedResult.isSynced) {
                return FetchDecision.USE_CACHE_AND_SEARCH_BACKGROUND
            }
            return FetchDecision.USE_CACHE
        }

        if (cachedResult != null && !cachedResult.hasLyrics() && !isNegativeCacheExpired) {
            // Negative cache still valid — don't re-search yet
            return FetchDecision.SKIP_NEGATIVE_CACHE
        }

        return FetchDecision.FETCH
    }

    /**
     * Decisions for what to do with a new result.
     */
    enum class Decision {
        ACCEPT,                     // Show immediately, stop searching
        SHOW_AND_CONTINUE,          // Show but keep searching for better match
        REJECT,                     // Don't show, try next
        REPLACE_UNSYNCED,           // Replace currently shown unsynced with synced
        REPLACE_WITH_WORD_BY_WORD,  // Replace synced with word-by-word (highest upgrade)
        KEEP_CURRENT,               // Current lyrics are better, ignore new result
        MARK_INSTRUMENTAL,          // Track is instrumental, stop searching
        NO_RESULT                   // Provider returned nothing
    }

    /**
     * Decisions for whether to initiate a fetch.
     */
    enum class FetchDecision {
        USE_CACHE,                          // Happy path: cache hit
        USE_CACHE_AND_SEARCH_BACKGROUND,    // Show cached, search for upgrade in background
        FETCH,                              // No cache: do a full search
        SKIP_NEGATIVE_CACHE                 // Negative cache active, don't re-search yet
    }
}
