package com.lumen.audio.data.spotify

import com.lumen.audio.data.innertube.OnlineSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyPlaybackMatchingTest {
    private fun song(videoId: String, title: String, artist: String, durationMs: Long) =
        OnlineSong(videoId = videoId, title = title, artist = artist, durationMs = durationMs)

    @Test
    fun skipsWrongFirstResultAndPicksExactTrack() {
        val track = SpotifyTrack(id = "track", title = "Midnight Rain", artist = "Taylor Swift", durationMs = 174_789L)
        val picked = SpotifyTrackMatcher.selectBestCandidate(track, listOf(
            song("wrong000001", "Midnight Rain (Slowed + Reverb)", "Random Lofi Maker", 210_000L),
            song("wrong000002", "Midnight", "Other Singer", 174_000L),
            song("exact000003", "Midnight Rain", "Taylor Swift", 174_000L)
        ))
        assertEquals("exact000003", picked?.videoId)
    }

    @Test
    fun handlesCollaborationCreditsAndTopicSuffix() {
        val track = SpotifyTrack(id = "track", title = "Tum Hi Ho", artist = "Arijit Singh", durationMs = 262_500L)
        val picked = SpotifyTrackMatcher.selectBestCandidate(track, listOf(
            song("collab00001", "Tum Hi Ho", "Pritam, Arijit Singh, Mithoon - Topic", 262_000L)
        ))
        assertEquals("collab00001", picked?.videoId)
    }

    @Test
    fun rejectsWrongArtistAndLargeDurationMismatch() {
        val track = SpotifyTrack(id = "track", title = "Blinding Lights", artist = "The Weeknd", durationMs = 200_000L)
        val picked = SpotifyTrackMatcher.selectBestCandidate(track, listOf(
            song("random00001", "Blinding Lights", "Karaoke Diamonds", 200_000L),
            song("random00002", "Blinding Lights", "The Weeknd", 260_000L)
        ))
        assertNull(picked)
    }
}
