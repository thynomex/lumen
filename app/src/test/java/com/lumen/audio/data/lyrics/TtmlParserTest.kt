package com.lumen.audio.data.lyrics

import org.junit.Assert.*
import org.junit.Test

class TtmlParserTest {
    private fun parse(raw: String) = TtmlParser.parse(raw, ::jvmXmlParser)

    @Test fun threeSoloAgentsAndGroupKeepSeparateOverlappingVocalTimings() {
        val lines = parse("""<tt><body><div>
            <p begin="1s" end="2s" ttm:agent="v1">A</p>
            <p begin="2s" end="3s" ttm:agent="v1000">B</p>
            <p begin="3s" end="6s" ttm:agent="v2">C<span ttm:role="x-bg" ttm:agent="v3" begin="4s" end="5.5s">D</span></p>
            <p begin="5s" end="7s" ttm:agent="v3">E</p>
        </div></body></tt>""")
        assertEquals(listOf("v1", "v1000", "v2", "v3"), lines.map { it.agent })
        val backing = lines[2].backgroundVocals.single()
        assertEquals("v3", backing.agent)
        assertEquals(4_000L, backing.startTimeMs)
        assertEquals(5_500L, backing.endTimeMs)
        assertTrue(backing.endTimeMs > lines[3].startTimeMs)
    }

    @Test fun standardWordTimingAndRanges() {
        val line = parse("""<tt><body><div><p begin="1s" end="4s"><span begin="1s" end="2s">Hello</span> <span begin="2s" end="3s">world</span></p></div></body></tt>""").single()
        assertEquals("Hello world", line.content)
        assertEquals(1000L, line.startTimeMs)
        assertEquals(4000L, line.endTimeMs)
        assertEquals(listOf(0..4, 6..10), line.words.map { it.charRange })
        assertTrue(line.isWordByWord)
    }

    @Test fun relativeSpansRemainRelativeForEntireLine() {
        val line = parse("""<tt><p begin="1s" end="4s"><span begin="0s" end="1s">One</span> <span begin="1s" end="2s">two</span></p></tt>""").single()
        assertEquals(listOf(1000L, 2000L), line.words.map { it.absoluteStartTimeMs })
    }

    @Test fun backgroundVocalsAreSeparatedWithAgentAndTimings() {
        val line = parse("""<tt><p begin="10s" end="14s" ttm:agent="v1"><span begin="10s" end="11s">Lead</span><span ttm:role="x-bg" ttm:agent="v2" begin="11s" end="13s"><span begin="11s" end="12s">echo</span></span></p></tt>""").single()
        assertEquals("Lead", line.content)
        assertEquals("v1", line.agent)
        val backing = line.backgroundVocals.single()
        assertEquals("echo", backing.content)
        assertEquals("v2", backing.agent)
        assertTrue(backing.isBackground)
        assertEquals(11000L, backing.startTimeMs)
        assertEquals(1000L, backing.words.single().durationMs)
    }

    @Test fun duetsKeepTheirAlignmentAgents() {
        val lines = parse("""<tt><p begin="1s" ttm:agent="v1">First</p><p begin="2s" ttm:agent="v2">Second</p></tt>""")
        assertEquals(listOf("v1", "v2"), lines.map { it.agent })
    }

    @Test fun sanitizerHandlesBomBareAmpControlsAndDuplicateUnquotedAttributes() {
        val raw = "\uFEFF" + """<tt itunes:timing="Word"><p begin=1s begin="9s" broken junk>Rock & roll""" + '\u0001' + "</p></tt>"
        val line = parse(raw).single()
        assertEquals(1000L, line.startTimeMs)
        assertEquals("Rock & roll", line.content)
        assertTrue(TtmlParser.sanitizeXml(raw).contains("xmlns:itunes="))
    }

    @Test fun regexFallbackRecoversUnclosedParagraphAndNeverLeaksTags() {
        val lines = TtmlParser.parseWithRegexFallback("""<tt><body><p begin="1s"><span begin="1s" end="2s">Hello</span> &amp; <span begin="2s" end="3s">world""")
        assertEquals("Hello & world", lines.single().content)
        assertTrue(lines.flatMap { it.words }.none { '<' in it.text || '>' in it.text })
    }

    @Test fun brokenTagsAndEncodedMarkupNeverLeak() {
        val result = LyricsResult(plainLyrics = """<tt><p begin="1s">&lt;span&gt;Hello&lt;/span&gt;<span""").prepareParsedLines(::parseForJvm)
        assertFalse(result.plainLyrics.orEmpty().contains("<span"))
        assertTrue(result.parsedLines.orEmpty().none { it.content.contains("<tt") || it.content.contains("<span") })
    }

    @Test fun externalEntitiesAreNeverResolved() {
        val raw = """<!DOCTYPE tt [<!ENTITY secret SYSTEM "file:///private-secret">]><tt><p begin="1s">Safe &secret;</p></tt>"""
        assertEquals("Safe &secret;", parse(raw).single().content)
        assertFalse(TtmlParser.sanitizeXml(raw).contains("DOCTYPE"))
    }

    @Test fun timeFormatsAndFrameTickRates() {
        assertEquals(3_723_456L, TtmlParser.normalizeChildTime("01:02:03.456"))
        assertEquals(123_456L, TtmlParser.normalizeChildTime("02:03.456"))
        assertEquals(12_345L, TtmlParser.normalizeChildTime("12.345s"))
        assertEquals(12_345L, TtmlParser.normalizeChildTime("12345ms"))
        assertEquals(2_000L, TtmlParser.normalizeChildTime("60f", frameRate = 30.0))
        assertEquals(2_000L, TtmlParser.normalizeChildTime("200t", tickRate = 100.0))
        assertEquals(1_500L, TtmlParser.normalizeChildTime("00:00:01:15"))
        assertEquals(0L, TtmlParser.normalizeChildTime("NaNs"))
        assertEquals(0L, TtmlParser.normalizeChildTime("-5s"))
        assertEquals(5_500L, TtmlParser.normalizeChildTime("500ms", 5000, relative = true))
    }

    @Test fun rootRatesAndNestedUntimedSpans() {
        val line = parse("""<tt ttp:frameRate="25" ttp:tickRate="100"><p begin="100t" end="100f"><span><span begin="25f" end="50f">Text</span></span></p></tt>""").single()
        assertEquals(1000L, line.startTimeMs)
        assertEquals(4000L, line.endTimeMs)
        assertEquals(1000L, line.words.single().durationMs)
    }

    @Test fun lrcAutoDetectionAndConstructorCompatibility() {
        assertEquals("A", LrcParser.parse("<tt><p begin=1s>A</p></tt>").single().content)
        assertEquals("A", LyricLine(1, "A").content)
        assertEquals(emptyList<LyricLine>(), LyricLine(1, "A", false, false, emptyList()).backgroundVocals)
        assertNotNull(LyricLine::class.java.getConstructor(Long::class.javaPrimitiveType, String::class.java))
    }
}
