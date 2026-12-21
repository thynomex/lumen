package com.lumen.audio.data.innertube

import com.google.gson.JsonParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType

class PlayerArtistMetadataTest {
    private val stream = StreamData(
        url = "https://example.com/audio", mimeType = "audio/mp4", bitrate = 128000,
        contentLength = 1024, audioQuality = null
    )

    private fun response(details: String, microformat: String = "{}") = JsonParser.parseString("""
        {"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"video",$details},
         "microformat":{"playerMicroformatRenderer":$microformat},"playbackTracking":null,
         "streamingData":{"adaptiveFormats":[{"url":"https://example.com/audio","mimeType":"audio/mp4",
             "audioQuality":null,"contentLength":null,"audioTrack":null}]}}
    """).asJsonObject

    private fun player(artist: String, isUploader: Boolean = false, videoId: String = "video") =
        PlayerResult(videoId, "Title", artist, null, 0, listOf(stream),
            artistSource = if (isUploader) PlayerArtistSource.UPLOADER else PlayerArtistSource.MUSIC)

    @Test fun nullPlayerFieldsPreserveStreamsAndFallBackToAlternateOwnerAndUploaderNames() {
        val input = response("""
            "title":null,"author":null,"shortBylineText":null,"thumbnail":null,"lengthSeconds":null
        """, """{"ownerChannelName":" Owner Name ","title":{"simpleText":"Alternate Title"}}""")
        val metadata = InnerTubeParser.parsePlayerResponse(input)!!
        assertEquals("Owner Name", metadata.artist)
        assertEquals("Alternate Title", metadata.title)
        assertEquals(PlayerArtistSource.OWNER, metadata.artistSource)
        assertEquals("https://example.com/audio", metadata.streams.single().url)
        val uploader = InnerTubeParser.parsePlayerResponse(response("""
            "author":" Unknown artist ","ownerChannelName":null,"uploaderName":"Uploader"
        """))!!
        assertEquals("Uploader", uploader.artist)
        val sparse = InnerTubeParser.parsePlayerResponse(response(""""author":" <UNKNOWN> """"))!!
        assertEquals("", sparse.artist)
    }

    @Test fun playerMusicCreditsBeatTheOwnerAndSupportRunsListsAndSimpleText() {
        val artistList = InnerTubeParser.parsePlayerResponse(response("""
            "author":"Label","artists":[null,{"name":"Unknown Artist"},{"name":"One"},"Two"]
        """))!!
        assertEquals("One, Two", artistList.artist)
        assertEquals(PlayerArtistSource.MUSIC, artistList.artistSource)
        val byline = InnerTubeParser.parsePlayerResponse(response("""
            "author":"Label","longBylineText":{"runs":[{"text":"Singer","navigationEndpoint":{"browseEndpoint":{"browseId":"UC1"}}}]}
        """, """{"ownerChannelName":"Channel"}"""))!!
        assertEquals("Singer", byline.artist)
        val simple = InnerTubeParser.parsePlayerResponse(response("""
            "author":"Label","shortBylineText":{"simpleText":"Another singer"}
        """))!!
        assertEquals("Another singer", simple.artist)
    }

    @Test fun unplayableNativeFormatsCanStillSupplySameVideoMetadataToSelectedFallbackAudio() = runTest {
        val input = response(""""artist":"Native Artist","lengthSeconds":"123"""")
        input.add("streamingData", null)
        val native = InnerTubeParser.parseSelectedPlayerResponse(input, StreamQuality.HIGH)!!
        assertTrue(native.streams.isEmpty())
        val fallback = player("Uploader", isUploader = true)
        val merged = PlayerStreamSelection.nativeFirst("video", StreamQuality.HIGH, { native }, { fallback })!!
        assertEquals("Native Artist", merged.artist)
        assertEquals(123000L, merged.durationMs)
        assertEquals(listOf(stream), merged.streams)
        assertEquals("Native Artist", ResolvedStream.from(merged.videoId, merged.streams.single()).withMetadataFrom(merged).musicArtist)
        val other = native.copy(videoId = "different")
        assertEquals("Uploader", PlayerStreamSelection.nativeFirst("video", StreamQuality.HIGH, { other }, { fallback })!!.artist)
    }

    @Test fun newPipeUsesNonPlaceholderOwnerNamesAndKeepsMetadataWithoutAudio() {
        val info = StreamInfo(0, "https://example.com/v", "https://example.com/v", StreamType.VIDEO_STREAM, "video", "Track", 0)
        info.uploaderName = " Unknown Artist "
        info.subChannelName = " Owner "
        val owner = NewPipeStreamExtractor.playerResult(info, null)
        assertEquals("Owner", owner.artist)
        assertTrue(owner.streams.isEmpty())
        info.subChannelName = "<unknown>"
        info.uploaderName = "Label"
        val fallback = NewPipeStreamExtractor.playerResult(info, stream)
        assertEquals("Label", fallback.artist)
        assertEquals(PlayerArtistSource.UPLOADER, fallback.artistSource)
        info.uploaderName = "Unknown artist"
        assertEquals("", NewPipeStreamExtractor.playerResult(info, stream).artist)
    }

    @Test fun earlyPlaybackRepairsOnlyUseExactVideoMusicCreditsEvenOnACachedStream() {
        val url = ResolvedStream.from("video", stream)
        val uploader = url.withMetadataFrom(player("Label", isUploader = true))
        assertEquals("Label", uploader.artist)
        assertNull(uploader.musicArtist)
        val owner = uploader.withMetadataFrom(player("Owner").copy(artistSource = PlayerArtistSource.OWNER))
        assertNull(owner.musicArtist)
        assertNull(owner.withMetadataFrom(player("Wrong track", videoId = "related")).musicArtist)
        val repaired = owner.withMetadataFrom(player("Performer"))
        assertEquals("Performer", repaired.musicArtist)
        assertEquals("Performer", repaired.withMetadataFrom(player("Label", isUploader = true)).musicArtist)
        assertNull(url.withMetadataFrom(player("Various Artists")).musicArtist)
        assertEquals(url.url, repaired.url)
        assertEquals(url.cacheKey, repaired.cacheKey)
    }

    @Test fun catalogMetadataSurvivesSparseOrUploaderResultsAndAQualityChange() = runTest {
        val store = PlayerMetadataStore()
        store.remember(OnlineSong("video", "Song", "Catalog Artist", durationMs = 123L, thumbnailUrl = "art"))
        store.remember(player("Label", isUploader = true))
        store.remember(player(" Unknown Artist "))
        val otherQuality = player("Uploader", isUploader = true).copy(streams = listOf(stream.copy(bitrate = 320000)))
        val result = store.resolve("video", otherQuality) { error("A known credit must not trigger another lookup") }!!
        assertEquals("Catalog Artist", result.artist)
        assertEquals("art", result.thumbnailUrl)
        assertEquals(123L, result.durationMs)
        assertEquals(320000, result.streams.single().bitrate)
        assertTrue(store["video"]!!.streams.isEmpty())
        assertNull(store["another"])
    }

    @Test fun directLinksUseMusicWatchCreditsOnlyForTheExactRequestedIdAndCanRecoverWithoutStreams() = runTest {
        val store = PlayerMetadataStore()
        val label = player("Label", isUploader = true)
        val next = OnlineSong("video", "Matches", "Watch artist")
        val wrong = store.resolve("video", label) { next.copy(videoId = "related") }!!
        assertEquals("Label", wrong.artist)
        assertNull(store.resolve("different", label) { next })
        val recovered = store.resolve("video", null) { next }!!
        assertEquals("Watch artist", recovered.artist)
        assertTrue(recovered.streams.isEmpty())
        assertEquals("Watch artist", store.resolve("video", label) { error("Already cached") }!!.artist)
    }
}
