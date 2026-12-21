package com.lumen.audio.data.lastfm

import org.junit.Assert.*
import org.junit.Test

class LastFmJsonParserTest {
    @Test fun parsesLovedFlagWithExtendedArtistAndOnlyOpensLastFmTrackLinks() {
        val track = LastFmJsonParser.recentTracks("""{"recenttracks":{"track":[{"artist":{"name":"Band"},"name":"Song","loved":"1","url":"https://www.last.fm/music/Band/_/Song"}]}}""").single()
        assertTrue(track.isLoved)
        assertEquals("Band", track.artist)
        assertEquals(track.url, track.browserUrl())
        assertNull(track.copy(url = "https://last.fm.example.org/song").browserUrl())
        assertTrue(track.sameRecording(LastFmTrack("song", " BAND ")))
        assertFalse(track.sameRecording(LastFmTrack("song", "Another band")))
    }

    @Test fun parsesUserAndLargestSecureAvatar() {
        val user = LastFmJsonParser.user("""{"user":{"name":"listener","realname":"Listener","playcount":"12345678901","url":"https://www.last.fm/user/listener","image":[{"#text":"https://img/small","size":"small"},{"#text":"https://img/large","size":"large"}]}}""")
        assertEquals("listener", user.name)
        assertEquals("Listener", user.realName)
        assertEquals(12_345_678_901L, user.scrobbleCount)
        assertEquals("https://img/large", user.avatarUrl)
    }
    @Test fun rejectsInsecureAvatarUrlAndDefaultsMissingFields() {
        val user = LastFmJsonParser.user("""{"user":{"name":"listener","image":[{"#text":"http://insecure/image"}]}}""")
        assertNull(user.avatarUrl)
        assertEquals(0L, user.scrobbleCount)
    }
    @Test fun parsesRecentArrayNowPlayingAndHistoricalTimestamp() {
        val tracks = LastFmJsonParser.recentTracks("""{"recenttracks":{"track":[{"name":"New song","artist":{"#text":"Artist"},"album":{"#text":"Album"},"@attr":{"nowplaying":"true"}},{"name":"Old song","artist":"Other","date":{"uts":"1700000000"}}]}}""")
        assertEquals(2, tracks.size)
        assertTrue(tracks[0].isNowPlaying)
        assertNull(tracks[0].playedAtSec)
        assertEquals("Artist", tracks[0].artist)
        assertEquals("Album", tracks[0].album)
        assertEquals(1_700_000_000L, tracks[1].playedAtSec)
    }
    @Test fun parsesLovedSingletonAndNestedArtistName() {
        val track = LastFmJsonParser.lovedTracks("""{"lovedtracks":{"track":{"name":"Loved","artist":{"name":"Artist"},"date":{"uts":"1234"}}}}""").single()
        assertEquals("Loved", track.name)
        assertEquals("Artist", track.artist)
        assertEquals(1234L, track.playedAtSec)
    }
    @Test fun parsesTopTracksPlayCountsAndSingleton() {
        val track = LastFmJsonParser.topTracks("""{"toptracks":{"track":{"name":"Top","artist":{"name":"Artist"},"playcount":"42"}}}""").single()
        assertEquals(42L, track.playCount)
        assertFalse(track.isNowPlaying)
    }
    @Test fun emptyTrackContainersAreValid() {
        assertTrue(LastFmJsonParser.recentTracks("""{"recenttracks":{"track":[]}}""").isEmpty())
        assertTrue(LastFmJsonParser.lovedTracks("""{"lovedtracks":{}}""").isEmpty())
        assertTrue(LastFmJsonParser.topTracks("""{"toptracks":{"track":null}}""").isEmpty())
    }
    @Test fun errorCodeIsHandledEvenInHttpSuccessPayloadAndMessageIsSanitized() {
        val error = assertThrows(LastFmApiException::class.java) { LastFmJsonParser.user("""{"error":9,"message":"secret-token-and-password"}""") }
        assertEquals(9, error.code)
        assertFalse(error.isTransient)
        assertFalse(error.message.orEmpty().contains("secret-token"))
    }
    @Test fun serviceOfflineAndRateLimitAreRetryable() {
        for (code in listOf(11, 16, 29)) {
            val error = assertThrows(LastFmApiException::class.java) { LastFmJsonParser.root("""{"error":$code}""") }
            assertTrue(error.isTransient)
        }
    }
    @Test fun malformedOrIncompleteResponsesFailSafely() {
        for (json in listOf("broken", "[]", "null", "{}", """{"user":{}}""")) {
            assertThrows(LastFmApiException::class.java) { LastFmJsonParser.user(json) }
        }
    }
    @Test fun sessionRequiresBothUsernameAndSessionKey() {
        val session = LastFmJsonParser.session("""{"session":{"name":"listener","key":"test-session"}}""")
        assertEquals("listener", session.username)
        assertEquals("test-session", session.sessionKey)
        assertFalse(session.toString().contains("test-session"))
        assertThrows(LastFmApiException::class.java) { LastFmJsonParser.session("""{"session":{"name":"listener"}}""") }
    }
    @Test fun batchAcknowledgementSeparatesAcceptedRejectedAndRetryable() {
        val rows = (1..3).map { queuedTrack(it).copy(id = it.toLong()) }
        val receipts = rows.mapIndexed { index, row -> """{"artist":{"#text":"${row.artist}","corrected":"0"},"track":{"#text":"${row.track}","corrected":"0"},"timestamp":"${row.timestampSec}","ignoredMessage":{"code":"${listOf(0, 3, 5)[index]}"}}""" }.joinToString(",")
        val result = LastFmJsonParser.batch("""{"scrobbles":{"scrobble":[$receipts]}}""", rows)
        assertEquals(listOf(1L), result.acceptedIds)
        assertEquals(listOf(2L), result.rejectedIds)
        assertEquals(listOf(3L), result.retryIds)
    }
    @Test fun incompleteAcknowledgementCannotDeleteAnyRows() {
        val rows = listOf(queuedTrack().copy(id = 1))
        val result = LastFmJsonParser.batch("""{"scrobbles":{"@attr":{"accepted":"1"}}}""", rows)
        assertTrue(result.acceptedIds.isEmpty())
        assertEquals(listOf(1L), result.retryIds)
    }
    @Test fun mismatchedTimestampOrTrackIsRetained() {
        val row = queuedTrack().copy(id = 1)
        val result = LastFmJsonParser.batch("""{"scrobbles":{"scrobble":{"artist":{"#text":"${row.artist}"},"track":{"#text":"different"},"timestamp":"${row.timestampSec}","ignoredMessage":{"code":"0"}}}}""", listOf(row))
        assertEquals(listOf(1L), result.retryIds)
    }
}
