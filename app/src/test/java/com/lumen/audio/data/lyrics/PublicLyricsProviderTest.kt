package com.lumen.audio.data.lyrics

import com.lumen.audio.data.lyrics.providers.*
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.DeflaterOutputStream

class PublicLyricsProviderTest {
    private val track = TrackMetadata(cleanedTitle = "Song", cleanedArtist = "Singer", durationMs = 180000)
    private val ttml = """<tt><p begin="1s" end="3s"><span begin="1s" end="2s">Hi</span> <span begin="2s" end="3s">there</span></p></tt>"""

    @Test fun simpMusicPrefersRichSyncAndKeepsResponseMetadata() {
        val payload = """{"success":true,"data":[{"songTitle":"Song","artistName":"Singer","durationSeconds":180,"plainLyric":"Hi there","syncedLyrics":"[00:01.00]Hi there","richSyncLyrics":TTML}]}""".replace("TTML", Gson().toJson(ttml))
        val result = SimpMusicProvider().parsePayload(payload, track)!!
        assertTrue(result.isWordByWord)
        assertEquals("Singer", result.matchedArtist)
        assertEquals(180f, result.matchedDuration)
    }
    @Test fun simpMusicRejectsForbiddenAndMalformedPayloads() {
        assertNull(SimpMusicProvider().parsePayload("""{"success":false,"error":{"code":403}}"""))
        assertNull(SimpMusicProvider().parsePayload("{broken"))
    }
    @Test fun betterLyricsParsesTtmlWithoutLeakingXmlIntoPlainLyrics() {
        val result = BetterLyricsProvider().parsePayload("{\"ttml\":" + Gson().toJson(ttml) + "}", track)!!
        assertTrue(result.isSynced && result.isWordByWord)
        assertEquals("Hi there", result.plainLyrics)
        assertEquals(2, result.parsedLines!!.single().words.size)
    }
    @Test fun betterLyricsArrayPrefersAWordTimedCandidateThatIncludesTheOtherOpening() {
        val partial = """<tt><body><div><p begin="20s" end="22s"><span begin="20s" end="21s">Later cue</span> <span begin="21s" end="22s">continues</span></p></div></body></tt>"""
        val fuller = """<tt><body><div><p begin="1s" end="3s"><span begin="1s" end="2s">Opening cue</span> <span begin="2s" end="3s">begins here</span></p><p begin="20s" end="22s"><span begin="20s" end="21s">Later cue</span> <span begin="21s" end="22s">continues</span></p></div></body></tt>"""
        val provider = BetterLyricsProvider()
        listOf(
            listOf(mapOf("ttml" to partial), mapOf("ttml" to fuller)),
            listOf(mapOf("ttml" to fuller), mapOf("ttml" to partial))
        ).forEach { candidates ->
            val result = provider.parsePayload(Gson().toJson(candidates), track)!!
            assertTrue(result.isWordByWord)
            assertEquals(1_000L, result.parsedLines!!.first().startTimeMs)
            assertEquals("Opening cue begins here", result.parsedLines!!.first().content)
        }
    }
    @Test fun betterLyricsRejectsAuthErrorsWithoutKeysOrRetries() {
        assertNull(BetterLyricsProvider().parsePayload("""{"error":"Unauthorized","message":"API key required"}"""))
        assertNull(BetterLyricsProvider().parsePayload("<html><body>Denied</body></html>"))
    }
    @Test fun biniLyricsParsesSyllablesAndBackgroundMetadata() {
        val payload = """{"lyrics":[{"startTime":1,"endTime":3,"agent":"v2","isBackground":true,"text":"Hi there","syllables":[{"text":"Hi ","startTime":1,"endTime":2},{"text":"there","startTime":2,"endTime":3}]}]}"""
        val result = BiniLyricsProvider().parsePayload(payload, track)!!
        val line = result.parsedLines!!.single()
        assertTrue(line.isWordByWord)
        assertTrue(line.isBackground)
        assertEquals("v2", line.agent)
        assertEquals("Hi there", line.content)
    }
    @Test fun biniCatalogPayloadUsesActualFieldsAndOnlyTrustedStorageUrls() {
        val provider = BiniLyricsProvider()
        val raw = """{"results":[{"track_name":"Wrong","artist_name":"Other","lyricsUrl":"https://evil.example/song.ttml"},{"track_name":"Song","artist_name":"Singer","duration":180,"lyricsUrl":"https://lyrics-storage.binimum.org/song.ttml"}]}"""
        val candidates = provider.parseCandidates(raw, track)
        assertEquals("Song", candidates.first()["track_name"].asString)
        assertNotNull(provider.trustedLyricsUrl(candidates.first()["lyricsUrl"].asString))
        assertNull(provider.trustedLyricsUrl("https://lyrics-storage.binimum.org.evil.test/a.ttml"))
        assertNull(provider.trustedLyricsUrl("http://lyrics-storage.binimum.org/a.ttml"))
        assertNull(provider.trustedLyricsUrl("https://user:password@lyrics-storage.binimum.org/a.ttml"))
        assertNull(provider.trustedLyricsUrl("https://lyrics-storage.binimum.org:444/a.ttml"))
        assertNull(provider.trustedLyricsUrl("https://127.0.0.1/a.ttml"))
    }
    @Test fun biniLyricsAcceptsRawTtmlAndRejectsEmptyResponse() {
        assertTrue(BiniLyricsProvider().parsePayload(ttml, track)!!.isWordByWord)
        assertNull(BiniLyricsProvider().parsePayload("{}"))
    }
    @Test fun youLyPlusLineMillisecondsAndFlatWordSeconds() {
        val line = YouLyPlusProvider().parsePayload("""{"type":"Line","lyrics":[{"time":1000,"duration":2000,"text":"Hi"}]}""", track)!!.parsedLines!!.single()
        assertEquals(1000L, line.startTimeMs)
        assertEquals(3000L, line.endTimeMs)
        assertFalse(line.isWordByWord)
        val words = YouLyPlusProvider().parsePayload("""{"type":"Word","lyrics":[{"time":1,"duration":1,"text":"Hi "},{"time":2,"duration":1,"text":"there","isLineEnding":true}]}""", track)!!.parsedLines!!.single()
        assertEquals("Hi there", words.content)
        assertEquals(listOf(1000L, 2000L), words.words.map { it.absoluteStartTimeMs })
        assertEquals(3000L, words.words.last().absoluteStartTimeMs + words.words.last().durationMs)
    }
    @Test fun kugouBase64Lrc() {
        val encoded = Base64.getEncoder().encodeToString("[00:01.00]Hi\n[00:02.00]There".toByteArray())
        val result = KugouProvider().parsePayload("{\"content\":\"" + encoded + "\"}", track)!!
        assertTrue(result.isSynced)
        assertEquals("Hi", result.parsedLines!!.first().content)
    }
    @Test fun kugouXorInflateKrcConvertsRelativeSyllables() {
        val raw = "[1000,2000]<0,1000,0>Hi <1000,1000,0>there"
        val compressed = ByteArrayOutputStream()
        DeflaterOutputStream(compressed).use { it.write(raw.toByteArray()) }
        val key = intArrayOf(0x40, 0x47, 0x61, 0x77, 0x5E, 0x32, 0x74, 0x47, 0x51, 0x36, 0x31, 0x2D, 0xCE, 0xD2, 0x6E, 0x69)
        val bytes = compressed.toByteArray().mapIndexed { index, value -> (value.toInt() xor key[index % key.size]).toByte() }.toByteArray()
        val encoded = Base64.getEncoder().encodeToString("krc1".toByteArray() + bytes)
        val result = KugouProvider().parsePayload("{\"content\":\"" + encoded + "\"}", track)!!
        assertTrue(result.isWordByWord)
        assertEquals("Hi there", result.parsedLines!!.single().content)
        assertEquals(listOf(1000L, 2000L), result.parsedLines!!.single().words.map { it.absoluteStartTimeMs })
    }
    @Test fun kugouRejectsInvalidAndOversizedCompressedPayloads() {
        assertNull(KugouProvider().decodeContent("not base64!"))
        assertNull(KugouProvider().decodeContent("a".repeat(1400001)))
        assertNull(KugouProvider().parsePayload("{}"))
    }
    @Test fun cacheDtoUsesStableSerializedNames() {
        val original = LyricsResult(syncedLyrics = ttml, providerName = "BetterLyrics").prepareParsedLines()
        val json = Gson().toJson(original)
        assertFalse(json.contains("parsedLines"))
        val restored = Gson().fromJson(json, LyricsResult::class.java).prepareParsedLines()
        assertEquals("BetterLyrics", restored.providerName)
        assertTrue(restored.isWordByWord)
    }
}
