package com.lumen.audio.service

import org.junit.Assert.*
import org.junit.Test

class PlaybackPolicyTest {
    @Test fun stalledMirrorHasOneAlternativeAttemptAndOneStandardRetry() {
        val policy = PlaybackFailurePolicy()
        val first = policy.onStreamFailure(true, failedMirror = true)
        assertEquals(PlaybackFailureAction.RETRY_SAME_TRACK, first.action)
        assertTrue(first.tryAnotherHost)
        policy.onPlaybackReady(stable = false)
        val next = policy.onStreamFailure(true, failedMirror = true)
        assertEquals(PlaybackFailureAction.RETRY_SAME_TRACK, next.action)
        assertFalse(next.tryAnotherHost)
        policy.onPlaybackReady(stable = false)
        assertEquals(PlaybackFailureAction.SKIP_TRACK, policy.onStreamFailure(true, true).action)
        policy.onPlaybackReady()
        assertTrue(policy.onStreamFailure(true, true).tryAnotherHost)
    }

    @Test fun delayedRecoveryCannotMoveBetweenRepeatedEntriesOrOverrideASkip() {
        val first = com.lumen.audio.model.SongItem(1L, "Track", "Artist", -1L, null, 120_000L, 0L, null)
        val second = first.copy()
        val queue = listOf(first, second)
        val request = PlaybackLoadTarget(9L, 0, first, 3L)
        assertTrue(request.matches(9L, 0, queue, 3L))
        assertTrue(request.matches(9L, 0, queue + second, 4L))
        assertTrue(request.matches(9L, 1, listOf(second, first), 4L))
        assertFalse(request.matches(9L, 1, queue, 3L))
        assertFalse(request.matches(10L, 0, queue, 3L))
        assertFalse(request.matches(9L, 0, listOf(second), 4L))
        assertFalse(request.matches(9L, 0, emptyList(), 4L))
    }

    @Test fun compressedBitrateUsesContainerBytesAndMediaDurationWhenMetadataIsMissing() {
        assertEquals(800_000, encodedBitrateBps(-1, 18_000_000L, 180_000L))
        assertEquals(320_000, encodedBitrateBps(320_000, 18_000_000L, 180_000L))
        assertEquals(null, encodedBitrateBps(-1, null, 180_000L))
        assertEquals(null, encodedBitrateBps(0, 100L, -1L))
        assertEquals(null, encodedBitrateBps(0, Long.MAX_VALUE, 1L))
    }

    @Test fun failedTrackRetryBypassesLosslessProvidersAndKeepsTheNormalSourceOrder() {
        assertTrue(PlaybackPolicy.shouldResolveLosslessOnRetry(isRetry = false))
        assertFalse(PlaybackPolicy.shouldResolveLosslessOnRetry(isRetry = true))
    }

    @Test fun transientRecoveryHasABoundedBackoff() {
        val state = PlaybackRequestState()
        state.begin(true)
        assertEquals(1_000L, state.nextRecoveryDelayMs(true))
        assertEquals(2_000L, state.nextRecoveryDelayMs(true))
        assertEquals(4_000L, state.nextRecoveryDelayMs(true))
        assertNull(state.nextRecoveryDelayMs(true))
    }

    @Test fun pauseDuringRecoveryKeepsSelectionAndSuppressesAutomaticRetry() {
        val state = PlaybackRequestState()
        val request = state.begin(true)
        state.setPlaybackIntent(false)
        assertTrue(state.isCurrent(request))
        assertFalse(state.playWhenReady)
        assertNull(state.nextRecoveryDelayMs(true))
        state.setPlaybackIntent(true)
        assertEquals(1_000L, state.nextRecoveryDelayMs(true))
    }

    @Test fun skipInvalidatesOldWorkAndStartsANewRecoveryBudget() {
        val state = PlaybackRequestState()
        val oldRequest = state.begin(true)
        state.nextRecoveryDelayMs(true)
        val newRequest = state.begin(false)
        assertFalse(state.isCurrent(oldRequest))
        assertTrue(state.isCurrent(newRequest))
        state.setPlaybackIntent(true)
        assertEquals(1_000L, state.nextRecoveryDelayMs(true))
    }

    @Test fun permanentFailuresDoNotUseTheTransientRecoveryBudget() {
        val state = PlaybackRequestState()
        state.begin(true)
        assertNull(state.nextRecoveryDelayMs(false))
        assertEquals(1_000L, state.nextRecoveryDelayMs(true))
        state.resetRecoveryBudget()
        assertEquals(1_000L, state.nextRecoveryDelayMs(true))
    }

    @Test fun crossfadeRequiresReadyAudioAndFiveSecondsBeyondTheFade() {
        assertFalse(PlaybackPolicy.canCrossfade(false, 20_000, 5_000, 200_000))
        assertFalse(PlaybackPolicy.canCrossfade(true, 9_999, 5_000, 200_000))
        assertTrue(PlaybackPolicy.canCrossfade(true, 10_000, 5_000, 200_000))
        assertFalse(PlaybackPolicy.canCrossfade(true, 12_499, 12_000, 200_000))
        assertTrue(PlaybackPolicy.canCrossfade(true, 12_500, 12_000, 200_000))
        assertFalse(PlaybackPolicy.canCrossfade(true, 20_000, 0, 200_000))
    }

    @Test fun shortSourcesCanStartWithin150MillisecondsOfTheirEnd() {
        assertFalse(PlaybackPolicy.canCrossfade(true, 2_849, 5_000, 3_000))
        assertTrue(PlaybackPolicy.canCrossfade(true, 2_850, 5_000, 3_000))
        assertFalse(PlaybackPolicy.canCrossfade(true, 0, 5_000, 100))
        assertFalse(PlaybackPolicy.canCrossfade(true, 10_000, 5_000, 0))
    }

    @Test fun unknownStreamDurationUsesTheBufferedReserve() {
        assertFalse(PlaybackPolicy.canCrossfade(true, 9_999, 5_000, -1))
        assertTrue(PlaybackPolicy.canCrossfade(true, 10_000, 5_000, -1))
    }

    @Test fun nextTrackDoesNotCompeteWithStarvedForegroundAudio() {
        assertFalse(PlaybackPolicy.mayPrepareNext(true, true, true, 2_000, 100_000))
        assertFalse(PlaybackPolicy.mayPrepareNext(true, true, true, 14_999, 100_000))
        assertTrue(PlaybackPolicy.mayPrepareNext(true, true, true, 15_000, 100_000))
        assertFalse(PlaybackPolicy.mayPrepareNext(true, true, true, 2_999, 3_000))
        assertTrue(PlaybackPolicy.mayPrepareNext(true, true, true, 3_000, 3_000))
        assertFalse(PlaybackPolicy.mayPrepareNext(true, true, true, 14_999, -1))
        assertTrue(PlaybackPolicy.mayPrepareNext(true, true, true, 15_000, -1))
        assertFalse(PlaybackPolicy.mayPrepareNext(false, true, false, 0, 100_000))
        assertFalse(PlaybackPolicy.mayPrepareNext(false, false, true, 0, 100_000))
        assertTrue(PlaybackPolicy.mayPrepareNext(false, true, true, 0, 100_000))
    }

    @Test fun delayedNextTrackCannotOverwriteANewerSelectionOrQueue() {
        assertTrue(PlaybackPolicy.isCurrentPreparation(1, 1, 2, 2, 10, 10, true))
        assertFalse(PlaybackPolicy.isCurrentPreparation(1, 2, 2, 2, 10, 10, true))
        assertFalse(PlaybackPolicy.isCurrentPreparation(1, 1, 2, 3, 10, 10, true))
        assertFalse(PlaybackPolicy.isCurrentPreparation(1, 1, 2, 2, 10, 11, true))
        assertFalse(PlaybackPolicy.isCurrentPreparation(1, 1, 2, 2, 10, 10, false))
    }

    @Test fun streamFailuresRetryTwiceThenSkipWithIncreasingDelayAndPauseAtLegacyThresholds() {
        val policy = PlaybackFailurePolicy()
        policy.onTrackSelected()
        assertEquals(PlaybackFailureAction.RETRY_SAME_TRACK, policy.onStreamFailure(true).action)
        assertEquals(PlaybackFailureAction.RETRY_SAME_TRACK, policy.onStreamFailure(true).action)
        assertEquals(PlaybackFailureDecision(PlaybackFailureAction.SKIP_TRACK, 400L), policy.onStreamFailure(true))

        policy.onTrackSelected()
        repeat(2) { assertEquals(PlaybackFailureAction.RETRY_SAME_TRACK, policy.onStreamFailure(true).action) }
        assertEquals(PlaybackFailureDecision(PlaybackFailureAction.SKIP_TRACK, 800L), policy.onStreamFailure(true))

        policy.onTrackSelected()
        repeat(2) { assertEquals(PlaybackFailureAction.RETRY_SAME_TRACK, policy.onStreamFailure(true).action) }
        assertEquals(PlaybackFailureAction.PAUSE, policy.onStreamFailure(false).action)
    }

    @Test fun connectedPlaybackPausesAfterFiveFailedTracksAndReadyAudioResetsTheCircuitBreaker() {
        val policy = PlaybackFailurePolicy()
        repeat(4) { failure ->
            policy.onTrackSelected()
            repeat(2) { assertEquals(PlaybackFailureAction.RETRY_SAME_TRACK, policy.onStreamFailure(true).action) }
            assertEquals(PlaybackFailureDecision(PlaybackFailureAction.SKIP_TRACK, 400L * (failure + 1)), policy.onStreamFailure(true))
        }
        policy.onTrackSelected()
        repeat(2) { assertEquals(PlaybackFailureAction.RETRY_SAME_TRACK, policy.onStreamFailure(true).action) }
        assertEquals(PlaybackFailureAction.PAUSE, policy.onStreamFailure(true).action)

        policy.onPlaybackReady()
        policy.onTrackSelected()
        assertEquals(PlaybackFailureAction.RETRY_SAME_TRACK, policy.onStreamFailure(true).action)
        assertEquals(PlaybackFailureAction.RETRY_SAME_TRACK, policy.onStreamFailure(true).action)
        assertEquals(PlaybackFailureDecision(PlaybackFailureAction.SKIP_TRACK, 400L), policy.onStreamFailure(true))
    }

    @Test fun resolutionFailuresSkipTwiceThenPauseAtThree() {
        val policy = PlaybackFailurePolicy()
        assertEquals(PlaybackFailureDecision(PlaybackFailureAction.SKIP_TRACK, 600L), policy.onResolutionFailure())
        assertEquals(PlaybackFailureDecision(PlaybackFailureAction.SKIP_TRACK, 600L), policy.onResolutionFailure())
        assertEquals(PlaybackFailureAction.PAUSE, policy.onResolutionFailure().action)
    }

    @Test fun previousTrackWarmupSelectsOnlyTheLinearPredecessor() {
        assertNull(PlaybackPolicy.previousWarmupIndex(0))
        assertEquals(0, PlaybackPolicy.previousWarmupIndex(1))
        assertEquals(3, PlaybackPolicy.previousWarmupIndex(4))
        assertFalse(PlaybackPolicy.mayWarmPreviousTrack(1, unmetered = false, offlineOnly = false, dataSaver = false))
        assertFalse(PlaybackPolicy.mayWarmPreviousTrack(1, unmetered = true, offlineOnly = true, dataSaver = false))
        assertFalse(PlaybackPolicy.mayWarmPreviousTrack(1, unmetered = true, offlineOnly = false, dataSaver = true))
        assertTrue(PlaybackPolicy.mayWarmPreviousTrack(1, unmetered = true, offlineOnly = false, dataSaver = false))
    }
}
