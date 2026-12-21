package com.lumen.audio.util

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.PlayerResult
import com.lumen.audio.data.repository.CreateShareRequest
import com.lumen.audio.data.repository.SharedSongRepository
import com.lumen.audio.data.repository.toPayload
import com.lumen.audio.data.repository.toSharedSong
import com.lumen.audio.domain.error.DataError
import com.lumen.audio.domain.error.Result
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class SharedSongCreditTest {
    private val id = "rP3sCaS1yic"

    private fun player(videoId: String = id, artist: String = "Player credit") =
        PlayerResult(videoId, "Player title", artist, "cover", 123_000, emptyList())

    private fun shareServer(status: Int, body: String, sent: MutableList<JsonObject>) =
        SharedSongRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.method == "POST" && request.url.encodedPath.endsWith("/api/share"))
            val buffer = Buffer()
            requireNotNull(request.body).writeTo(buffer)
            sent += JsonParser.parseString(buffer.readUtf8()).asJsonObject
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                .message("test").body(body.toResponseBody()).build()
        }.build())

    @Test fun artistlessShareKeepsHostedLinkWhenAcceptedAndExactProviderMatchWhenRejected() = runTest {
        val request = CreateShareRequest("Song", " Unknown artist ", provider = "youtube", providerId = id)
        val hosted = "https://example.com/s/demo"
        val direct = "https://music.youtube.com/watch?v=$id"
        val success = """{"success":true,"shareId":"demo","url":"$hosted"}"""
        val rejected = """{"success":false,"error":"validation_error","message":"artist is required"}"""
        for ((status, body) in listOf(201 to success, 400 to rejected, 405 to "")) {
            val sent = mutableListOf<JsonObject>()
            val result = shareServer(status, body, sent).createShare(request)
            val payload = sent.single()
            assertFalse(payload.has("artist"))
            assertEquals(id, payload["provider_id"].asString)
            assertEquals(if (status == 201) hosted else direct, request.shareUrl(result))
            if (status == 400) assertEquals(Result.Error(DataError.Network.BAD_REQUEST), result)
            if (status == 405) assertEquals(Result.Error(DataError.Network.SERVER_ERROR), result)
        }
    }

    @Test fun unmatchedLocalShareFallsBackToAnEncodedTitleSearchOnValidationFailure() {
        val request = CreateShareRequest("A & B", "<unknown>", provider = "spatialflow", providerId = "123")
        assertEquals("https://music.youtube.com/search?q=A%20%26%20B",
            request.shareUrl(Result.Error(DataError.Network.BAD_REQUEST)))
    }

    @Test fun outgoingSharesOmitPlaceholderFromPayloadQueriesAndShareSheet() {
        for (artist in listOf(null, "", " <UNKNOWN> ", "  uNkNoWn artist ", "null")) {
            val payload = CreateShareRequest("Song", artist, provider = "youtube", providerId = id).toPayload()
            assertFalse(payload.has("artist"))
            assertEquals(id, payload["provider_id"].asString)
            assertEquals("Song", shareSearchQuery("Song", artist))
            assertEquals("Song", shareSubject("Song", artist))
            assertEquals("Listen to \"Song\" on Lumen:\nlink", shareText("Song", artist, "link"))
        }
        val payload = CreateShareRequest("Song", " Singer ", provider = "youtube", providerId = id).toPayload()
        assertEquals("Singer", payload["artist"].asString)
        assertEquals("Song Singer", shareSearchQuery("Song", " Singer "))
        assertEquals("Song - Singer", shareSubject("Song", " Singer "))
        assertEquals("Listen to \"Song\" by Singer on Lumen:\nlink", shareText("Song", " Singer ", "link"))
    }

    @Test fun legacyJsonNullMissingAndMixedCasePlaceholdersReadAsAbsent() {
        for (json in listOf("{}", """{"artist":null}""", """{"artist":" <UNKNOWN> "}""",
            """{"artist":"  UnKnoWn aRtiST "}""", """{"artist":{"name":"invalid shape"}}""")) {
            assertNull(JsonParser.parseString(json).asJsonObject.toSharedSong("share").artist)
        }
        assertEquals("Credited", JsonParser.parseString("""{"artist":" Credited "}""").asJsonObject.toSharedSong("share").artist)
    }

    @Test fun localShareSearchKeepsMatchedArtistIdAndMetadata() = runTest {
        val data = JsonParser.parseString("""{"title":"Song","artist":" Unknown artist ","provider":"spatialflow","provider_id":"1234"}""")
            .asJsonObject.toSharedSong("share")
        val match = OnlineSong(id, "Search title", "Matched artist", artistId = "UCArtist", albumName = "Match album",
            durationMs = 150_000, thumbnailUrl = "matched cover", isExplicit = true)
        val resolved = IncomingMusicLink.sharedTrack(data, search = {
            assertEquals("Song", it)
            match
        }, player = { error("The search result already supplied a credit") })
        assertEquals(match.copy(title = "Song"), resolved)
        val credited = IncomingMusicLink.sharedTrack(data.copy(artist = "From tags"), search = { match },
            player = { error("Unexpected player request") })
        assertEquals("From tags", credited?.artist)
        assertNull(credited?.artistId)
    }

    @Test fun directShareRetainsValidCreditAndLooksUpMissingCreditsByExactVideoId() = runTest {
        val share = JsonParser.parseString("""{"provider":"youtube","provider_id":"$id","duration":5,"artist":"<unknown>"}""")
            .asJsonObject.toSharedSong("share")
        val found = IncomingMusicLink.sharedTrack(share, search = { error("Unexpected search") }, player = {
            assertEquals(id, it)
            player()
        })!!
        assertEquals("Player credit", found.artist)
        assertEquals("Player title", found.title)
        assertEquals(5000L, found.durationMs)

        val other = IncomingMusicLink.sharedTrack(share, search = { error("Unexpected search") }, player = { player("unrelated") })
        assertEquals("", other?.artist)

        val credited = IncomingMusicLink.sharedTrack(share.copy(title = "Song", artist = "From tags"),
            search = { error("Unexpected search") }, player = { error("Unexpected player request") })
        assertEquals("From tags", credited?.artist)
    }

    @Test fun shareWithNeitherProviderIdNorTitleCannotIdentifyATrack() = runTest {
        val data = JsonParser.parseString("""{"artist":"Singer"}""").asJsonObject.toSharedSong("share")
        assertNull(IncomingMusicLink.sharedTrack(data, search = { error("No track to search for") },
            player = { error("No track to look up") }))
    }

    @Test fun incomingVideoIgnoresAnotherVideosBylineAndJsonPlaceholderText() {
        assertEquals("Credited", IncomingMusicLink.videoTrack(id, player(artist = " Credited ")).artist)
        assertEquals("", IncomingMusicLink.videoTrack(id, player(artist = "null")).artist)
        assertEquals(OnlineSong(id, id, ""), IncomingMusicLink.videoTrack(id, player("unrelated")))
    }
}
