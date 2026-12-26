package com.lumen.audio.data.lyrics

import com.google.gson.JsonParser
import com.lumen.audio.data.lyrics.providers.PublicLyricsPayload
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SyncedLineCleanupTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun removesInvisibleAndRoundedCopiesAcrossTranslationsButKeepsRepeats() {
        val raw = "[00:01.000]Café\n[00:01.000]Translation\n[00:01.000]Translation\n" +
            "[00:01.010]Cafe\u0301\u200B\n[00:01.020]Café\n[00:01.030]Café\n[00:04.00]Café"
        val lines = LrcParser.parse(raw)
        assertEquals(listOf("Café", "Translation", "Café", "Café"), lines.map { it.content })
        assertEquals(listOf(1000L, 1000L, 1030L, 4000L), lines.map { it.startTimeMs })
        assertEquals(listOf(1000L, 4000L), LrcParser.parse("[00:01][00:04]Repeat").map { it.startTimeMs })
    }

    @Test fun repeatedContinuationDoesNotDuplicateTextOrEraseDifferentContent() {
        val lines = LrcParser.parse("[00:01]Alpha\nAlpha\ncontinued\n[00:02]Beta")
        assertEquals(listOf("Alpha\ncontinued", "Beta"), lines.map { it.content })
        assertEquals(listOf("Alpha", "Alpha"), LrcParser.parse("Alpha\nAlpha").map { it.content })
    }

    @Test fun keepsSpeakersBackgroundPartsAndWordTimings() {
        val duet = LrcParser.parse("[00:01.00]v1:Alpha\n[00:01.00]v2:Alpha")
        assertEquals(listOf("v1", "v2"), duet.map { it.agent })
        val lead = LyricLine(1000, "Alpha", agent = "v1")
        val backing = lead.copy(isBackground = true)
        val timed = lead.copy(isWordByWord = true, words = listOf(LyricWord("Alpha", 1000, 500, 0..4)))
        val rows = listOf(lead, backing, lead.copy(backgroundVocals = listOf(backing)), timed,
            timed.copy(words = listOf(LyricWord("Alpha", 1010, 400, 0..4))))
        assertEquals(rows, cleanSyncedLines(rows))
    }

    @Test fun ttmlHeadAndDuplicateBodyParagraphsDoNotBecomeExtraRows() {
        val raw = """<tt><head><metadata><p>Alpha</p></metadata></head><body><div>
            <p begin="1s" end="2s">Alpha</p><p begin="1s" end="3s">Alpha</p>
            <p begin="1s" ttm:agent="v2">Alpha</p></div></body></tt>"""
        for (result in listOf(LyricsResult(syncedLyrics = raw), LyricsResult(plainLyrics = raw))) {
            result.prepareParsedLines(::parseForJvm)
            assertEquals(listOf(1000L, 1000L), result.parsedLines!!.map { it.startTimeMs })
            assertEquals(3000L, result.parsedLines!!.first().endTimeMs)
            assertEquals("Alpha\nAlpha", result.plainLyrics)
            assertEquals(raw, result.syncedLyrics)
        }
        assertEquals(2, LrcParser.parse(raw).size)
    }

    @Test fun repeatedSubtitleCuesCollapseWithoutMergingTranslations() {
        val cue = "00:00:01,000 --> 00:00:02,000\n"
        val input = listOf("Alpha", "Translation", "Alpha").mapIndexed { i, text ->
            i.toString() + "\n" + cue + text
        }.joinToString("\n\n")
        assertEquals(listOf("Alpha", "Translation"), LrcParser.parse(input).map { it.content })
    }

    @Test fun doubledStructuredLyricsEarnTheSameScoreAsCleanLyrics() {
        val track = TrackMetadata(cleanedArtist = "Test", cleanedTitle = "Sample", durationMs = 180000)
        fun candidate(copies: Int): LyricsResult {
            val rows = (1..10).flatMap { i -> List(copies) {
                """{"startTimeMs":${i * 1000},"durationMs":1000,"text":"Marker$i"}"""
            } }.joinToString(",")
            val raw = """{"type":"Line","durationSeconds":180,"lyrics":[$rows]}"""
            return requireNotNull(PublicLyricsPayload.parse(raw, "Probe", track))
        }
        val clean = candidate(1)
        val doubled = candidate(2)
        assertEquals(10, doubled.parsedLines!!.size)
        assertEquals(clean.parsedLines, doubled.parsedLines)
        val scorer = ConfidenceScorer()
        assertEquals(scorer.score(clean, track), scorer.score(doubled, track), 0f)
    }

    @Test fun savedTtmlMetadataIsRemovedEvenWhenItsTimestampDiffersFromBody() {
        val raw = """<tt><head><metadata><p>Alpha</p></metadata></head><body><p begin="1s">Alpha</p></body></tt>"""
        val legacy = LyricsResult(syncedLyrics = raw).prepareParsedLines {
            LrcParser.ParsedLyrics(listOf(LyricLine(0, "Alpha"), LyricLine(1000, "Alpha")), true)
        }
        OfflineLyricsStorage.save(temporary.root, "legacy", legacy)
        val restored = requireNotNull(OfflineLyricsStorage.load(temporary.root, "legacy"))
        assertEquals(1000L, restored.parsedLines!!.single().startTimeMs)
        assertEquals("Alpha", restored.plainLyrics)
    }

    @Test fun existingVersionOneOfflineSnapshotIsCleanedWithoutChangingSource() {
        val raw = "[00:01.00]Alpha\n[00:01.01]Alpha\n[00:04.00]Alpha"
        val result = LyricsResult(syncedLyrics = raw, providerName = "Test").prepareParsedLines()
        OfflineLyricsStorage.save(temporary.root, "test", result)
        val file = File(temporary.root, OfflineLyricsStorage.filename("test"))
        val json = JsonParser.parseString(file.readText()).asJsonObject
        val rows = json.getAsJsonArray("lines")
        assertEquals(2, rows.size())
        val last = rows.remove(1)
        rows.add(rows[0].deepCopy().asJsonObject.apply { addProperty("start", 1010) })
        rows.add(last)
        file.writeText(json.toString())
        val restored = requireNotNull(OfflineLyricsStorage.load(temporary.root, "test"))
        assertEquals(raw, restored.syncedLyrics)
        assertEquals(listOf(1000L, 4000L), restored.parsedLines!!.map { it.startTimeMs })
    }
}
