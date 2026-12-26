package com.lumen.audio.data.lyrics

import com.lumen.audio.data.lyrics.engine.LyricsDecisionEngine
import org.akanework.gramophone.logic.utils.LrcUtils
import org.akanework.gramophone.logic.utils.SemanticLyrics
import org.akanework.gramophone.logic.utils.parseLrc
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

class LyricsParsingTest {
    @Test fun timedTtmlIsSyncedAndWordTimingIsDerivedFromSpans() {
        val result = LyricsResult(syncedLyrics = wordTtml()).prepareParsedLines(::parseForJvm)
        assertTrue(result.isSynced)
        assertTrue(result.isWordByWord)
        val line = result.parsedLines!!.first { !it.isInterlude }
        assertEquals("Hello world", line.content)
        assertEquals(1_000L, line.startTimeMs)
        assertEquals(listOf("Hello", "world"), line.words.map { it.text })
        assertEquals(listOf(1_000L, 2_000L), line.words.map { it.absoluteStartTimeMs })
    }

    @Test fun lineTtmlDoesNotClaimKaraokeAndUntimedTtmlDoesNotClaimSync() {
        val line = LyricsResult(syncedLyrics = """<tt xmlns="http://www.w3.org/ns/ttml"><body><div><p begin="1s" end="3s">Line sync</p></div></body></tt>""")
            .prepareParsedLines(::parseForJvm)
        assertTrue(line.isSynced)
        assertFalse(line.isWordByWord)
        val plain = LyricsResult(syncedLyrics = """<tt xmlns="http://www.w3.org/ns/ttml"><body><div><p>Plain text</p></div></body></tt>""")
            .prepareParsedLines(::parseForJvm)
        assertFalse(plain.isSynced)
        assertFalse(plain.isWordByWord)
        assertEquals("Plain text", plain.parsedLines!!.single().content)
    }

    @Test fun appleAbsoluteWordTimestampsAndMalformedXmlAreClassifiedAccurately() {
        val apple = """<?xml version="1.0"?><tt xmlns="http://www.w3.org/ns/ttml" xmlns:i="http://music.apple.com/lyric-ttml-internal" i:timing="Word"><body><div><p begin="00:01.000" end="00:03.000"><span begin="00:01.000" end="00:02.000">Hello</span> <span begin="00:02.000" end="00:03.000">world</span></p></div></body></tt>"""
        val result = LyricsResult(syncedLyrics = "\uFEFF  " + apple).prepareParsedLines(::parseForJvm)
        assertTrue(result.isSynced && result.isWordByWord)
        assertEquals(listOf(1_000L, 2_000L), result.parsedLines!!.first().words.map { it.absoluteStartTimeMs })
        val malformed = LyricsResult(syncedLyrics = "<tt><broken").prepareParsedLines(::parseForJvm)
        assertFalse(malformed.isSynced)
        assertFalse(malformed.isWordByWord)
    }

    @Test fun parsedResultIsSharedAcrossScoringAndCacheDecisions() {
        val parses = AtomicInteger()
        val result = LyricsResult(syncedLyrics = wordTtml(20), matchedTitle = "Title", matchedArtist = "Artist", matchedDuration = 180f)
        result.prepareParsedLines { parses.incrementAndGet(); parseForJvm(it) }
        result.lyricsQualityReviewVersion = LyricsCompleteness.CURRENT_REVIEW_VERSION
        val parsed = result.parsedLines
        result.confidence = ConfidenceScorer().score(result, TrackMetadata(cleanedTitle = "Title", cleanedArtist = "Artist", durationMs = 180_000))
        repeat(20) {
            result.prepareParsedLines { error("The same payload was parsed again") }
            assertEquals(LyricsDecisionEngine.FetchDecision.USE_CACHE,
                LyricsDecisionEngine(ConfidenceScorer()).decideFetch(result, false))
        }
        assertEquals(1, parses.get())
        assertSame(parsed, result.parsedLines)
        assertTrue(result.confidence >= ConfidenceScorer.THRESHOLD_ACCEPT)
    }

    @Test fun plainLrcAndEnhancedLrcNeverEnterTheXmlParser() {
        val options = LrcUtils.LrcParserOptions(true, true, null)
        val simple = "[00:01.00]One\n[00:02.00]Two"
        val enhanced = "<00:01.00>Hello <00:02.00>world<00:03.00>"
        listOf(simple, enhanced, "ordinary lyric text").forEach {
            assertFalse(LrcUtils.looksLikeXml(it))
            assertNotNull(LrcUtils.parseLyrics(it, null, options, null))
        }
        assertTrue(LrcUtils.looksLikeXml(" \uFEFF<tt/>"))
        assertFalse(LrcUtils.looksLikeXml("  "))
    }

    @Test fun timestampVariantsCompressedLinesAndMultilineKeepTheirMeaning() {
        val result = parseLrc("[00:01][00:02.50]Repeat\r\n[00:03:250]First\ncontinued\n[00:04.125]Last", true, true) as SemanticLyrics.SyncedLyrics
        assertEquals(listOf(1_000uL, 2_500uL, 3_250uL, 4_125uL), result.text.map { it.start })
        assertEquals(listOf("Repeat", "Repeat", "First\ncontinued", "Last"), result.text.map { it.text })
    }

    @Test fun enhancedLrcPreservesWordRangesAndMixedDirectionText() {
        val lines = LrcParser.parse("[00:01.00]<00:01.00>Hello <00:02.00>مرحبا<00:03.00>\n[00:04.00]Next")
        val line = lines.first()
        assertTrue(line.isWordByWord)
        assertEquals("Hello مرحبا", line.content)
        assertEquals(listOf("Hello", "مرحبا"), line.words.map { it.text })
        line.words.forEach { assertEquals(it.text, line.content.substring(it.charRange)) }
    }

    @Test fun longInputPreservesTheFinalLineAndLiteralDelimiters() {
        val content = buildString {
            repeat(600) { index -> append("[" + (index / 60).toString().padStart(2, '0') + ":" + (index % 60).toString().padStart(2, '0') + ".00]Line " + index + " [literal] <literal>\n") }
        }
        val parsed = parseLrc(content, true, false) as SemanticLyrics.SyncedLyrics
        assertEquals(600, parsed.text.size)
        assertEquals("Line 599 [literal] <literal>", parsed.text.last().text)
    }

    @Test fun longPlainTextAndBackgroundSpeakerTokensKeepTheirMeaning() {
        val plain = (0 until 1_000).joinToString("\n") { "Plain lyric " + it }
        val parsed = parseLrc(plain, true, true) as SemanticLyrics.UnsyncedLyrics
        assertEquals(1_000, parsed.unsyncedText.size)
        assertEquals("Plain lyric 999", parsed.unsyncedText.last().first)
        val background = parseLrc("[00:01.00]v2:Main [bg:<00:01.20>Backing <00:01.50>vocal<00:01.90>]\n[00:02.00]Next", true, true) as SemanticLyrics.SyncedLyrics
        assertEquals(listOf("Main", "Backing vocal", "Next"), background.text.map { it.text })
        assertTrue(background.text[1].speaker!!.isBackground)
    }

    @Test fun cacheKeysRetainScriptsAndUseLocaleIndependentCanonicalUnicode() {
        val titles = listOf("夜に駆ける", "群青", "Песня", "Другая", "أغنية", "موسيقى", "गीत")
        val keys = titles.map { TrackMetadata(cleanedTitle = it, cleanedArtist = "歌手", durationMs = 180_000).getCacheKey() }
        assertEquals(titles.size, keys.toSet().size)
        titles.zip(keys).forEach { (title, key) -> assertTrue(key.contains(title.lowercase(Locale.ROOT))) }
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("lyr_artist|title|18", TrackMetadata(cleanedTitle = "TITLE", cleanedArtist = "ARTIST", durationMs = 180_000).getCacheKey())
        } finally { Locale.setDefault(before) }
        assertEquals(TrackMetadata(cleanedTitle = "Café").getCacheKey(), TrackMetadata(cleanedTitle = "Cafe\u0301").getCacheKey())
        assertTrue(LyricsNormalizer.similarity("群青", "夜に駆ける") < 1f)
        assertEquals("مرحبا", LyricsNormalizer.normalizeForComparison("مرحبا!"))
    }

    companion object {
        internal fun wordTtml(count: Int = 1): String = buildString {
            append("""<tt xmlns="http://www.w3.org/ns/ttml"><body><div>""")
            repeat(count) { index ->
                val start = index * 3 + 1
                append("""<p begin="FIRST" end="END"><span begin="0s" end="1s">Hello</span> <span begin="1s" end="2s">world</span></p>"""
                    .replace("FIRST", start.toString() + "s").replace("END", (start + 2).toString() + "s"))
            }
            append("</div></body></tt>")
        }
    }
}
