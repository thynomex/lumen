package com.lumen.audio.data.innertube

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test

class AuditParserTest {
    @Test fun captionsOnCastSelectedAndCachedHeights() {
        val tracks = """{"baseUrl":"timedtext","languageCode":"fr","name":{"runs":[{"text":"French"}]}},
            {"baseUrl":" ","languageCode":"empty"}, {"baseUrl":"timedtext?a","languageCode":"de"},
            {"baseUrl":"timedtext?fmt=srv","languageCode":"it"}, {"baseUrl":"other","languageCode":"en"}"""
        val expected = listOf(VideoCaptionTrack("fr", "French", "timedtext?fmt=vtt"),
            VideoCaptionTrack("de", "de", "timedtext?a&fmt=vtt"), VideoCaptionTrack("it", "it", "timedtext?fmt=srv"),
            VideoCaptionTrack("en", "en", "other"))
        for ((raw, want) in listOf(tracks to expected, "$tracks,null,$tracks" to expected, "null,$tracks" to emptyList())) {
            val json = JsonParser.parseString("""{"streamingData":{"formats":[
                {"height":360,"mimeType":"video/mp4","url":"https://example.org/360"},
                {"height":720,"mimeType":"video/mp4","url":"https://example.org/720"}]},
                "captions":{"playerCaptionsTracklistRenderer":{"captionTracks":[$raw]}}}""").asJsonObject
            val resolver = VideoStreamResolver
            val cast = resolver.resolveCastProgressiveFromPlayerObj("a", json, 720, resolver.extractCaptionsFromPlayerObj(json))
            assertEquals(want, cast?.captionTracks)
            val cached = mutableMapOf<Int, VideoStreamInfo>()
            val direct = resolver.parseVideoResponse("a", 720, json) { h, info, _ -> cached[h] = info }
            assertEquals(want, direct?.captionTracks)
            assertEquals(want, cached[360]?.captionTracks)
        }
    }

    @Test fun libraryPrecedenceAndDistinctMappers() {
        fun items(i: Int) = """[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"$i"}]},
            "navigationEndpoint":{"browseEndpoint":{"browseId":"VL$i"}},"subtitle":{"runs":[{"text":"2026"}]}}}]"""
        fun grid(i: Int) = """"gridRenderer":{"items":${items(i)}}"""
        fun music(i: Int) = """"musicGridRenderer":{"items":${items(i)}}"""
        fun shelf(i: Int) = """"musicShelfRenderer":{"contents":${items(i)}}"""
        fun section(body: String) = """"sectionListRenderer":{"contents":[{$body}]}"""
        fun column(key: String, body: String) = """"$key":{"tabs":[{"tabRenderer":{"content":{$body}}}]}"""
        for (first in 0..6) {
            fun paths(vararg entries: Pair<Int, String>) = entries.filter { it.first >= first }.joinToString(",") { it.second }
            val single = column("singleColumnBrowseResultsRenderer", listOfNotNull(
                section(paths(0 to grid(0), 5 to shelf(5))), music(3).takeIf { first <= 3 }).joinToString(","))
            val double = column("twoColumnBrowseResultsRenderer", section(paths(1 to grid(1))))
            val plain = section(paths(2 to grid(2), 4 to music(4), 6 to shelf(6)))
            val json = JsonParser.parseString("""{"contents":{$single,$double,$plain}}""").asJsonObject
            assertEquals(first.toString(), InnerTubeParser.parseLibraryPlaylists(json).single().playlistId)
            assertEquals("VL$first", InnerTubeParser.parseLibraryArtists(json).single().browseId)
            val album = InnerTubeParser.parseLibraryAlbums(json).single()
            assertEquals("VL$first", album.browseId)
            assertEquals(2026, album.year)
        }
    }
}
