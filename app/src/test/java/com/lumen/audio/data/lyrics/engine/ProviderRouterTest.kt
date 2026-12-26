package com.lumen.audio.data.lyrics.engine

import com.lumen.audio.data.lyrics.*
import com.lumen.audio.data.lyrics.providers.BetterLyricsProvider
import com.lumen.audio.data.lyrics.providers.LyricsProvider
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

class ProviderRouterTest {
    private val track = TrackMetadata(cleanedTitle = "Title", cleanedArtist = "Artist", durationMs = 180_000)

    @Test fun failuresAndNullsWakeTheWaiterWithoutThePollingSleep() {
        assertImmediateCompletion { index -> if (index % 2 == 0) null else error("Provider failed") }
    }

    @Test fun lineSyncResultsAlsoWakeTheWaiterWithoutAnEarlyWin() {
        assertImmediateCompletion { index -> LyricsResult(providerName = "Provider$index").setSyncedLyrics("[00:01.00]Line lyric") }
    }

    private fun assertImmediateCompletion(result: (Int) -> LyricsResult?) {
        val started = CountDownLatch(8)
        val release = CountDownLatch(1)
        val callbacks = AtomicInteger()
        val providers = (0 until 8).map { index -> provider("Provider$index") {
            started.countDown()
            check(release.await(3, TimeUnit.SECONDS))
            result(index)
        } }
        val router = ProviderRouter(providers, ConfidenceScorer(), ProviderStats())
        val caller = Executors.newSingleThreadExecutor()
        try {
            val future = caller.submit<LyricsResult?> {
                router.searchAll(track, "en") { _, value ->
                    if (value != null) assertNotNull(value.parsedLines)
                    callbacks.incrementAndGet()
                }
            }
            assertTrue("All eight bounded workers should start", started.await(3, TimeUnit.SECONDS))
            // Let the search caller enter its wait before the last provider completes.
            try { future.get(50, TimeUnit.MILLISECONDS); fail("Search finished before providers") }
            catch (_: TimeoutException) { }
            val finishStart = System.nanoTime()
            release.countDown()
            future.get(2, TimeUnit.SECONDS)
            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - finishStart)
            assertTrue("Provider completion waited $elapsed ms", elapsed < 250)
            assertEquals(8, callbacks.get())
        } finally {
            release.countDown()
            router.shutdown()
            caller.shutdownNow()
        }
    }

    @Test fun instrumentalSurvivesRoutingAndStopsAllDeepSearchRounds() {
        val router = ProviderRouter(listOf(provider("LRCLIB") { LyricsResult(isInstrumental = true) }), ConfidenceScorer(), ProviderStats())
        try {
            val result = router.searchAll(track, "en")
            assertTrue(result!!.isInstrumental)
            val engine = LyricsDecisionEngine(ConfidenceScorer())
            assertEquals(LyricsDecisionEngine.Decision.MARK_INSTRUMENTAL, engine.decide(result, null))
            assertSame(result, engine.resolveSearch(result) { error("Instrumental started deep search") })
            assertEquals(LyricsDecisionEngine.FetchDecision.USE_CACHE, engine.decideFetch(result, false))
        } finally { router.shutdown() }
    }

    @Test fun usableLyricsBeatAnInstrumentalMarker() {
        val lyrics = LyricsResult(plainLyrics = "Vocal lyrics")
        val router = ProviderRouter(listOf(provider("Instrumental") { LyricsResult(isInstrumental = true) }, provider("Vocal") { lyrics }), ConfidenceScorer(), ProviderStats())
        try { assertSame(lyrics, router.searchAll(track, "en")) }
        finally { router.shutdown() }
        assertEquals(LyricsDecisionEngine.Decision.KEEP_CURRENT,
            LyricsDecisionEngine(ConfidenceScorer()).decide(LyricsResult(isInstrumental = true), lyrics))
    }

    @Test fun interruptedSearchCancelsWorkersAndRejectsLateCallbacks() {
        val started = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val callbacks = AtomicInteger()
        val router = ProviderRouter(listOf(provider("Blocking") {
            started.countDown()
            try { CountDownLatch(1).await() }
            catch (e: InterruptedException) { interrupted.countDown(); throw e }
            null
        }), ConfidenceScorer(), ProviderStats())
        val caller = Thread {
            router.searchAll(track, "en") { _, _ -> callbacks.incrementAndGet() }
        }
        try {
            caller.start()
            assertTrue(started.await(2, TimeUnit.SECONDS))
            caller.interrupt()
            caller.join(2_000)
            assertFalse(caller.isAlive)
            assertTrue(interrupted.await(2, TimeUnit.SECONDS))
            assertEquals(0, callbacks.get())
        } finally { caller.interrupt(); router.shutdown() }
    }

    @Test fun validTtmlWinnerIsReadyBeforeProviderCallbackAndDoesNotRefetch() {
        val result = LyricsResult(syncedLyrics = LyricsParsingTest.wordTtml(20), matchedTitle = "Title", matchedArtist = "Artist", matchedDuration = 180f)
            .prepareParsedLines(::parseForJvm)
        val calls = AtomicInteger()
        val router = ProviderRouter(listOf(provider("Apple Music") { calls.incrementAndGet(); result }), ConfidenceScorer(), ProviderStats())
        try {
            val winner = router.searchAll(track, "en") { _, value ->
                assertSame(result.parsedLines, value!!.parsedLines)
                assertTrue(value.isSynced && value.isWordByWord)
            }
            val engine = LyricsDecisionEngine(ConfidenceScorer())
            assertSame(result, engine.resolveSearch(winner) { error("TTML triggered fallback") })
            winner!!.lyricsQualityReviewVersion = LyricsCompleteness.CURRENT_REVIEW_VERSION
            assertEquals(LyricsDecisionEngine.FetchDecision.USE_CACHE, engine.decideFetch(winner, false))
            assertEquals(1, calls.get())
        } finally { router.shutdown() }
    }

    @Test fun fullerLineSyncedCandidateReplacesPartialBetterLyricsWordTiming() {
        val partialTtml = """<tt><body><div><p begin="20s" end="22s"><span begin="20s" end="21s">Later cue</span> <span begin="21s" end="22s">continues</span></p></div></body></tt>"""
        val partial = BetterLyricsProvider().parsePayload(partialTtml, track)!!
        val fuller = LyricsResult(
            syncedLyrics = "[00:01.00]Opening cue\n[00:20.00]Later cue continues",
            matchedTitle = track.cleanedTitle,
            matchedArtist = track.cleanedArtist,
            matchedDuration = 180f
        ).prepareParsedLines()
        assertEquals(1_000L, fuller.parsedLines!!.first().startTimeMs)
        assertEquals(20_000L, partial.parsedLines!!.first().startTimeMs)
        assertTrue(partial.isWordByWord)

        val fullStarted = CountDownLatch(1)
        val appleMusicReported = CountDownLatch(1)
        val partialReported = CountDownLatch(1)
        val releaseFull = CountDownLatch(1)
        val fullerReturned = CountDownLatch(1)
        val router = ProviderRouter(listOf(
            provider("BetterLyrics") {
                check(fullStarted.await(2, TimeUnit.SECONDS))
                partial
            },
            provider("Full Lyrics") {
                fullStarted.countDown()
                check(partialReported.await(2, TimeUnit.SECONDS))
                check(releaseFull.await(2, TimeUnit.SECONDS))
                fullerReturned.countDown()
                fuller
            },
            provider("Apple Music fixture") {
                check(partialReported.await(2, TimeUnit.SECONDS))
                null
            }
        ), ConfidenceScorer(), ProviderStats())
        val caller = Executors.newSingleThreadExecutor()
        try {
            val search = caller.submit<LyricsResult?> {
                router.searchAll(track, "en") { name, result ->
                    if (name == "Apple Music fixture" && result == null) appleMusicReported.countDown()
                    if (name == "BetterLyrics" && result === partial) partialReported.countDown()
                }
            }
            assertTrue(fullStarted.await(2, TimeUnit.SECONDS))
            assertTrue(appleMusicReported.await(2, TimeUnit.SECONDS))
            try {
                search.get(150, TimeUnit.MILLISECONDS)
                fail("The search must wait for the fuller provider after Apple Music completes")
            } catch (_: TimeoutException) { }
            releaseFull.countDown()
            val winner = search.get(2, TimeUnit.SECONDS)!!

            assertSame(fuller, winner)
            assertTrue(winner.confidence >= ConfidenceScorer.THRESHOLD_SHOW)
            assertEquals(1_000L, winner.parsedLines!!.first().startTimeMs)
            assertTrue(fullerReturned.await(2, TimeUnit.SECONDS))
            assertEquals(LyricsDecisionEngine.FetchDecision.USE_CACHE,
                LyricsDecisionEngine(ConfidenceScorer()).decideFetch(winner, false))
        } finally {
            releaseFull.countDown()
            router.shutdown()
            caller.shutdownNow()
        }
    }

    private fun provider(name: String, search: () -> LyricsResult?) = object : LyricsProvider {
        override fun getName() = name
        override fun getPriority() = 1
        override fun search(track: TrackMetadata) = search()
    }
}
