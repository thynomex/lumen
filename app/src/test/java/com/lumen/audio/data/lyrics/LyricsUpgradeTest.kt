package com.lumen.audio.data.lyrics

import com.lumen.audio.data.lyrics.engine.LyricsDecisionEngine
import com.lumen.audio.data.lyrics.engine.ProviderRouter
import com.lumen.audio.data.lyrics.engine.ProviderStats
import com.lumen.audio.data.lyrics.providers.LyricsProvider
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LyricsUpgradeTest {
    private val track = TrackMetadata(cleanedTitle = "Title", cleanedArtist = "Artist", durationMs = 180000)
    private fun provider(name: String, work: () -> LyricsResult?) = object : LyricsProvider {
        override fun getName() = name
        override fun getPriority() = 1
        override fun search(track: TrackMetadata) = work()
    }
    private fun result(word: Boolean): LyricsResult = LyricsResult(
        syncedLyrics = if (word) LyricsParsingTest.wordTtml(20) else (1..25).joinToString("\n") { "[00:" + it.toString().padStart(2, '0') + ".00]Line" },
        matchedTitle = "Title", matchedArtist = "Artist", matchedDuration = 180f
    ).prepareParsedLines()

    @Test fun publishesFirstUsableBeforeSlowerWordUpgradeCompletes() {
        val firstPaint = CountDownLatch(1)
        val allowRich = CountDownLatch(1)
        val order = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        val plain = result(false)
        val rich = result(true)
        val router = ProviderRouter(listOf(provider("Fast") { plain }, provider("Rich") { check(allowRich.await(3, TimeUnit.SECONDS)); rich }), ConfidenceScorer(), ProviderStats())
        val caller = Executors.newSingleThreadExecutor()
        try {
            val search = caller.submit<LyricsResult?> {
                router.searchAll(track, "en") { _, value ->
                    if (value != null) { order.add(value.isWordByWord); firstPaint.countDown() }
                }
            }
            assertTrue(firstPaint.await(2, TimeUnit.SECONDS))
            assertFalse(search.isDone)
            assertEquals(listOf(false), order.toList())
            allowRich.countDown()
            assertSame(rich, search.get(2, TimeUnit.SECONDS))
            assertEquals(listOf(false, true), order.toList())
        } finally { allowRich.countDown(); router.shutdown(); caller.shutdownNow() }
    }
    @Test fun richerLyricsCannotBeReplacedByHigherConfidenceLineOnly() {
        val current = result(true).apply { confidence = 0.65f }
        val newer = result(false).apply { confidence = 0.99f }
        assertEquals(LyricsDecisionEngine.Decision.KEEP_CURRENT, LyricsDecisionEngine(ConfidenceScorer()).decide(newer, current))
    }

    @Test fun fullerLineSyncedTextCanReplacePartialWordByWordLyrics() {
        val partial = LyricsResult(
            syncedLyrics = """<tt><body><div><p begin="20s" end="22s"><span begin="20s" end="21s">Later cue</span> <span begin="21s" end="22s">continues</span></p></div></body></tt>""",
            providerName = "BetterLyrics"
        ).prepareParsedLines()
        val fuller = LyricsResult(
            syncedLyrics = "[00:01.00]Opening cue\n[00:20.00]Later cue continues",
            matchedTitle = track.cleanedTitle,
            matchedArtist = track.cleanedArtist,
            matchedDuration = 180f
        ).prepareParsedLines()
        val scorer = ConfidenceScorer()
        partial.confidence = scorer.score(partial, track)
        fuller.confidence = scorer.score(fuller, track)

        assertEquals(LyricsDecisionEngine.Decision.ACCEPT,
            LyricsDecisionEngine(scorer).decide(fuller, partial))
    }
    @Test fun circuitBreakerStopsRepeatedUnavailableProviderWithoutSleeping() {
        val calls = AtomicInteger()
        val router = ProviderRouter(listOf(provider("Unavailable") { calls.incrementAndGet(); null }), ConfidenceScorer(), ProviderStats())
        try {
            repeat(5) { assertNull(router.searchAll(track, "en")) }
            assertEquals(3, calls.get())
            router.resetFailures()
            assertNull(router.searchAll(track, "en"))
            assertEquals(4, calls.get())
        }
        finally { router.shutdown() }
    }
}

