package com.lumen.audio.data.lyrics

import android.content.SharedPreferences
import com.lumen.audio.data.lyrics.providers.UnisonLyricsProvider
import com.lumen.audio.data.lyrics.providers.YouLyPlusProvider
import com.lumen.audio.ui.player.LyricShareCardRenderer
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LyricsQolTest {
    @get:Rule val temporary = TemporaryFolder()
    private val track = TrackMetadata(cleanedTitle = "Song & One", cleanedArtist = "Singer", videoId = "abc")
    private val ttml = """<tt><p begin="1s" end="3s" ttm:agent="v2"><span begin="1s" end="2s">Hi </span><span begin="2s" end="3s">there</span></p></tt>"""
    private fun preferences(values: Map<String, Any> = emptyMap()): SharedPreferences = Proxy.newProxyInstance(
        SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)
    ) { _, method, args ->
        when (method.name) {
            "getBoolean" -> (values[args!![0]] ?: args[1]) as Boolean
            else -> null
        }
    } as SharedPreferences

    @Test fun preferenceDefaultsMatchVersion182() {
        assertEquals("AppSettings", LyricsQolPreferences.FILE)
        assertEquals(LyricsQolState(), LyricsQolPreferences.load(preferences()))
        assertFalse(LyricsQolPreferences.load(preferences()).romanizationEnabled)
        assertEquals(9, LyricsQolPreferences.keys.distinct().size)
    }
    @Test fun everyPreferenceCanBeChangedIndependently() {
        val defaults = LyricsQolPreferences.keys.mapIndexed { i, key -> key to (i != 0) }.toMap()
        LyricsQolPreferences.keys.forEach { key ->
            val changed = defaults + (key to !defaults.getValue(key))
            assertNotEquals(LyricsQolState(), LyricsQolPreferences.load(preferences(changed)))
        }
        assertEquals(LyricsQolState(true, false, false, false, false, false, false, false, false),
            LyricsQolPreferences.load(preferences(defaults.mapValues { !it.value })))
    }
    @Test fun damagedPreferencesFallBackIndividually() {
        val result = LyricsQolPreferences.load(preferences(mapOf("lyrics_romanization_enabled" to "true", "lyrics_blur_enabled" to 2)))
        assertEquals(LyricsQolState(), result)
    }
    @Test fun preferenceKeysAreStableForSettingsWiring() {
        assertEquals(listOf("lyrics_romanization_enabled", "lyrics_romanize_japanese", "lyrics_romanize_korean",
            "lyrics_romanize_chinese", "lyrics_romanize_hindi", "lyrics_romanize_other", "lyrics_blur_enabled",
            "lyrics_film_grain_enabled", "offline_lyrics"), LyricsQolPreferences.keys)
    }
    @Test fun offlineRichLyricsRoundTripKeepsTimingAndMetadata() {
        val source = LyricsResult(syncedLyrics = ttml, providerName = "Unison", confidence = 0.94f,
            matchedTitle = "Song", matchedArtist = "Artist").prepareParsedLines()
        OfflineLyricsStorage.save(temporary.root, "video:abc", source)
        val restored = OfflineLyricsStorage.load(temporary.root, "video:abc")!!
        assertEquals(source.syncedLyrics, restored.syncedLyrics)
        assertEquals(source.plainLyrics, restored.plainLyrics)
        assertEquals(source.parsedLines, restored.parsedLines)
        assertEquals("Unison", restored.providerName)
        assertEquals(0.94f, restored.confidence)
        assertEquals("Song", restored.matchedTitle)
        assertTrue(restored.isWordByWord)
    }
    @Test fun offlineSnapshotKeepsBackgroundVocalsRomanizationAndWordRanges() {
        val lines = listOf(LyricLine(1000, "Hi", isWordByWord = true,
            words = listOf(LyricWord("Hi", 1000, 500, 0..1)), endTimeMs = 1500, agent = "v1",
            backgroundVocals = listOf(LyricLine(1100, "Echo", isBackground = true, agent = "v2", romanizedContent = "eko"))))
        val result = LyricsResult(syncedLyrics = "[00:01.00]Hi", providerName = "Custom")
            .prepareParsedLines { LrcParser.ParsedLyrics(lines, true) }
        OfflineLyricsStorage.save(temporary.root, "rich", result)
        assertEquals(lines, OfflineLyricsStorage.load(temporary.root, "rich")!!.parsedLines)
    }
    @Test fun offlineWarmReadMedianStaysUnderFiveMilliseconds() {
        val result = LyricsResult(syncedLyrics = (1..100).joinToString("\n") { "[00:%02d.00]Line %d".format(it % 60, it) }).prepareParsedLines()
        OfflineLyricsStorage.save(temporary.root, "speed", result)
        repeat(10) { assertNotNull(OfflineLyricsStorage.load(temporary.root, "speed")) }
        val times = (1..100).map {
            val start = System.nanoTime()
            assertNotNull(OfflineLyricsStorage.load(temporary.root, "speed"))
            System.nanoTime() - start
        }.sorted()
        println("Offline lyrics median load: " + times[50] / 1_000_000.0 + " ms")
        assertTrue("Warm offline read median exceeded 5 ms", times[50] < 5_000_000)
    }
    @Test fun offlinePlainLyricsRoundTrip() {
        OfflineLyricsStorage.save(temporary.root, "a", LyricsResult(plainLyrics = "First\nSecond", providerName = "Plain"))
        assertEquals("First\nSecond", OfflineLyricsStorage.load(temporary.root, "a")!!.plainLyrics)
    }
    @Test fun offlineReplacementIsAtomicAndLeavesNoTemporaryFile() {
        repeat(25) { OfflineLyricsStorage.save(temporary.root, "../../song", LyricsResult(plainLyrics = "Line $it")) }
        assertEquals("Line 24", OfflineLyricsStorage.load(temporary.root, "../../song")!!.plainLyrics)
        assertEquals(1, temporary.root.listFiles()!!.size)
        assertTrue(temporary.root.listFiles()!!.single().name.matches(Regex("[0-9a-f]{64}\\.json")))
    }
    @Test fun offlineReaderNeverObservesPartialConcurrentWrites() {
        OfflineLyricsStorage.save(temporary.root, "a", LyricsResult(plainLyrics = "Initial"))
        val pool = Executors.newFixedThreadPool(2)
        try {
            val writer = pool.submit { repeat(20) { OfflineLyricsStorage.save(temporary.root, "a", LyricsResult(plainLyrics = "Value $it")) } }
            repeat(100) { assertNotNull(OfflineLyricsStorage.load(temporary.root, "a")) }
            writer.get(10, TimeUnit.SECONDS)
        } finally { pool.shutdownNow() }
    }
    @Test fun offlineMissingCorruptAndFutureVersionsFailClosed() {
        assertNull(OfflineLyricsStorage.load(temporary.root, "a"))
        val file = File(temporary.root, OfflineLyricsStorage.filename("a"))
        file.writeText("{broken")
        assertNull(OfflineLyricsStorage.load(temporary.root, "a"))
        file.writeText("""{"version":99,"result":{"plainLyrics":"x"},"lines":[]}""")
        assertNull(OfflineLyricsStorage.load(temporary.root, "a"))
    }
    @Test fun offlineTrackIdentityIsNormalizedAndVideoIdsStayCaseSensitive() {
        assertEquals(OfflineLyricsStorage.trackKey(null, " ARTIST ", "Some   Song"), OfflineLyricsStorage.trackKey(null, "artist", "some song"))
        assertNotEquals(OfflineLyricsStorage.trackKey("Ab", "", ""), OfflineLyricsStorage.trackKey("ab", "", ""))
        assertEquals("video:abc", OfflineLyricsStorage.trackKey(" abc ", "other", "changed"))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855.json", OfflineLyricsStorage.filename(""))
    }
    @Test fun offlineEmptyResultsAreNotSaved() {
        OfflineLyricsStorage.save(temporary.root, "a", LyricsResult())
        assertNull(OfflineLyricsStorage.load(temporary.root, "a"))
    }
    @Test fun unisonParsesRawTtmlLrcAndNestedJson() {
        val provider = UnisonLyricsProvider()
        assertTrue(provider.parsePayload(ttml)!!.isWordByWord)
        assertTrue(provider.parsePayload("[00:01.00]Hi")!!.isSynced)
        val parsed = provider.parsePayload("{\"data\":{\"ttml\":" + Gson().toJson(ttml) + "}}", track)!!
        assertEquals("Unison", parsed.providerName)
        assertEquals("Song & One", parsed.matchedTitle)
        assertEquals("Hi there", parsed.plainLyrics)
    }
    @Test fun unisonRejectsMalformedHtmlAndErrorPayloads() {
        listOf("{}", "{broken", "<html>error</html>", "{\"success\":false}", "x".repeat(1_048_577)).forEach {
            assertNull(UnisonLyricsProvider().parsePayload(it))
        }
        assertNull(UnisonLyricsProvider().search(TrackMetadata()))
    }
    @Test fun mirrorsTryPrimaryFirstAndStopOnSuccess() {
        val hosts = mutableListOf<String>()
        val provider = YouLyPlusProvider { url ->
            hosts += url.host
            assertEquals("Song & One", url.queryParameter("title"))
            YouLyPlusProvider.MirrorResponse(200, "{\"plainLyrics\":\"Hi\"}")
        }
        assertNotNull(provider.search(track))
        assertEquals(listOf("lyricsplus.prjktla.workers.dev"), hosts)
    }
    @Test fun mirrorsFailOverOnlyOnIoOrServerErrorInOrder() {
        val hosts = mutableListOf<String>()
        val provider = YouLyPlusProvider { url ->
            hosts += url.host
            when (hosts.size) {
                1 -> throw IOException("unreachable")
                2, 3 -> YouLyPlusProvider.MirrorResponse(503, null)
                else -> YouLyPlusProvider.MirrorResponse(200, "[00:01.00]Hi")
            }
        }
        assertTrue(provider.search(track)!!.isSynced)
        assertEquals(listOf("lyricsplus.prjktla.workers.dev", "lyricsplus.atomix.one", "lyricsplus.binimum.org", "lyricsplus.prjktla.my.id"), hosts)
    }
    @Test fun mirrorsDoNotRetryRejectedRequestsRateLimitsOrRedirects() {
        listOf(400, 401, 403, 429, 302).forEach { status ->
            var calls = 0
            assertNull(YouLyPlusProvider { calls++; YouLyPlusProvider.MirrorResponse(status, "{}") }.search(track))
            assertEquals(1, calls)
        }
    }
    @Test fun ttmlMissesAndMalformedBodiesFallThroughToV2Syllables() {
        val urls = mutableListOf<okhttp3.HttpUrl>()
        val lyrics = YouLyPlusProvider { url ->
            urls += url
            when (url.encodedPath) {
                "/v1/ttml/get" -> YouLyPlusProvider.MirrorResponse(if (urls.size == 1) 404 else 200, "{}")
                "/v2/lyrics/get" -> YouLyPlusProvider.MirrorResponse(200,
                    """{"type":"Word","lyrics":[{"time":1200,"duration":800,"syllabus":[{"time":1200,"duration":300,"text":"Hi "},{"time":1500,"duration":500,"text":"there"}]}]}""")
                else -> error("unexpected route")
            }
        }.search(track)!!
        assertEquals(6, urls.take(6).map { it.host }.distinct().size)
        assertEquals("/v2/lyrics/get", urls.last().encodedPath)
        val line = lyrics.parsedLines!!.single()
        assertEquals(1200L, line.startTimeMs)
        assertEquals(listOf(1200L, 1500L), line.words.map { it.absoluteStartTimeMs })
    }

    @Test fun v1LyricsRemainsAvailableWhenNewRoutesMiss() {
        val provider = YouLyPlusProvider { url ->
            if (url.encodedPath == "/v1/lyrics/get") YouLyPlusProvider.MirrorResponse(200, "[00:01.00]Hi")
            else YouLyPlusProvider.MirrorResponse(404, null)
        }
        assertTrue(provider.search(track)!!.isSynced)
    }
    @Test fun mirrorsStopAfterAllFailAndHonorInterruption() {
        var calls = 0
        val provider = YouLyPlusProvider { calls++; throw IOException("down") }
        assertNull(provider.search(track)); assertEquals(6, calls)
        Thread.currentThread().interrupt()
        try { assertNull(provider.search(track)); assertEquals(6, calls) } finally { Thread.interrupted() }
    }
    @Test fun perScriptKanaAndHangulGatesWorkIndependently() {
        val state = LyricsQolState(romanizationEnabled = true)
        val input = "かな 한글"
        assertEquals("kana hangeul", LyricsRomanizer.romanize(input, state))
        assertEquals("かな hangeul", LyricsRomanizer.romanize(input, state.copy(romanizeJapanese = false)))
        assertEquals("kana 한글", LyricsRomanizer.romanize(input, state.copy(romanizeKorean = false)))
        assertEquals(input, LyricsRomanizer.romanize(input, state.copy(romanizationEnabled = false)))
    }
    @Test fun perScriptIcuGatesAndMasterSwitchPreventConversion() {
        val state = LyricsQolState(romanizationEnabled = true)
        fun converted(config: LyricsQolState) = LyricsRomanizer.romanizeWith("中文 हिन्दी Русский", config) { "latin" }
        assertEquals("latin latin latin", converted(state))
        assertEquals("中文 latin latin", converted(state.copy(romanizeChinese = false)))
        assertEquals("latin हिन्दी latin", converted(state.copy(romanizeHindi = false)))
        assertEquals("latin latin Русский", converted(state.copy(romanizeOther = false)))
        assertEquals("中文 हिन्दी Русский", converted(state.copy(romanizationEnabled = false)))
    }
    @Test fun otherScriptsIncludeIndicScriptsAndPreserveEmojiAndLatin() {
        val input = "தமிழ் বাংলা ਪੰਜਾਬੀ 😀 Latin"
        assertEquals("latin latin latin 😀 Latin", LyricsRomanizer.romanizeWith(input, LyricsQolState(romanizationEnabled = true)) { "latin" })
        assertEquals(input, LyricsRomanizer.romanizeWith(input, LyricsQolState(romanizationEnabled = true, romanizeOther = false)) { "latin" })
    }
    @Test fun perScriptGatesApplyToBackingVocalsWithoutChangingTiming() {
        val input = listOf(LyricLine(123, "かな", backgroundVocals = listOf(LyricLine(124, "한글"))))
        val output = LyricsRomanizer.romanizeLines(input, LyricsQolState(true, false, true))
        assertEquals(123L, output.single().startTimeMs)
        assertNull(output.single().romanizedContent)
        assertEquals("hangeul", output.single().backgroundVocals.single().romanizedContent)
        assertSame(input, LyricsRomanizer.romanizeLines(input, LyricsQolState()))
    }
    @Test fun shareSelectionOrdersTrimsAndKeepsRepeatedSourceLines() {
        assertEquals(listOf("Repeat", "Second", "Repeat"), LyricShareCardRenderer.selectedLines(listOf(" Repeat ", "Second", "Repeat"), setOf(2, 0, 1)))
        assertEquals(listOf("First Second"), LyricShareCardRenderer.selectedLines(listOf("First\nSecond"), setOf(0)))
    }
    @Test fun shareSelectionEnforcesBothLimits() {
        val lines = (0..12).map { "Line $it" }
        (1..12).forEach { count -> assertEquals(count, LyricShareCardRenderer.selectedLines(lines, (0 until count).toSet()).size) }
        assertFalse(LyricShareCardRenderer.canSelect(lines, (0..12).toSet()))
        assertTrue(LyricShareCardRenderer.canSelect(listOf("x".repeat(450)), setOf(0)))
        assertFalse(LyricShareCardRenderer.canSelect(listOf("x".repeat(450), "y"), setOf(0, 1)))
    }

    @Test fun sidecarsRequireLocalAudioUseBaseNameAndRespectPriority() {
        val audio = temporary.newFile("one.two.mp3")
        temporary.newFile("one.txt").writeText("Other song")
        assertNull(CustomLyricsStorage.findSidecarLyrics(audio.path))
        temporary.newFile("one.two.txt").writeText("\uFEFFPlain\nlyrics")
        val preferred = temporary.newFile("one.two.lrc")
        preferred.writeText("[00:01.00]Preferred")
        assertEquals("Preferred", CustomLyricsStorage.findSidecarLyrics(audio.path)?.parsedLines?.single()?.content)
        preferred.writeText("   ")
        assertEquals("Plain\nlyrics", CustomLyricsStorage.findSidecarLyrics(audio.path)?.plainLyrics)
        assertNull(CustomLyricsStorage.findSidecarLyrics("content://media/one.two.mp3"))
        assertNull(CustomLyricsStorage.findSidecarLyrics(audio.path + ".missing"))
    }

    @Test fun exportPlainTextWithMinuteAndSecondStamps() {
        val parsed = LrcParser.ParsedLyrics(listOf(
            LyricLine(1999, "Intro"), LyricLine(10000, "", isInterlude = true), LyricLine(121000, "End")
        ), true)
        assertEquals("[00:01] Intro\n[02:01] End", LyricsFileFormat.TXT_TIMED.encode("", parsed))
        assertEquals("Intro\nEnd", LyricsFileFormat.TXT.encode("", parsed))
        assertEquals("txt", LyricsFileFormat.TXT_TIMED.extension)
    }

    @Test fun exportFormatChoicesIncludeTimedTextForSyncedLyricsAndSafeFormatsForPlainText() {
        assertTrue(LyricsFileFormat.TXT_TIMED in LyricsFileFormat.exportOptions(isSynced = true))
        assertTrue(LyricsFileFormat.TTML in LyricsFileFormat.exportOptions(isSynced = true))
        assertEquals(listOf(LyricsFileFormat.TXT, LyricsFileFormat.JSON), LyricsFileFormat.exportOptions(isSynced = false))
    }

    @Test fun shareSelectionRejectsEmptyTooManyBlankAndInvalidIndices() {
        listOf(emptySet(), (0..5).toSet(), setOf(-1), setOf(8), setOf(1)).forEach { selected ->
            assertThrows(IllegalArgumentException::class.java) { LyricShareCardRenderer.selectedLines(listOf("Hi", "  ", "3", "4", "5", "6"), selected) }
        }
    }
}
