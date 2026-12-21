package com.lumen.audio.data.db

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class StoredArtistRepairTest {
    private class Store(val rows: List<StoredTrackArtist>) : PlaylistDao by unusedQueries() {
        val playlists = mutableMapOf<String, Pair<String, List<String>>>()
        val history = mutableMapOf<String, Pair<String, List<String>>>()

        override suspend fun reconcileArtists(candidates: Map<String, String?>) =
            super<PlaylistDao>.reconcileArtists(candidates)
        override suspend fun storedArtists(ids: List<String>) = rows.filter { it.songId in ids }
        override suspend fun repairPlaylistArtists(songId: String, artist: String, oldValues: List<String>) {
            playlists[songId] = artist to oldValues
        }
        override suspend fun repairHistoryArtists(songId: String, artist: String, oldValues: List<String>) {
            history[songId] = artist to oldValues
        }
    }

    @Test fun trustedCreditsRepairOnlyExactTrackAndPlaceholderValuesInBothTables() = runTest {
        val store = Store(listOf(StoredTrackArtist("a", " Unknown artist\t"), StoredTrackArtist("a", ""),
            StoredTrackArtist("a", "Existing credit"), StoredTrackArtist("b", "<unknown>")))
        val resolved = store.reconcileArtists(mapOf("a" to " Performer ", "b" to "Unknown artist"))
        assertEquals(mapOf("a" to "Performer"), resolved)
        assertEquals(mapOf("a" to ("Performer" to listOf(" Unknown artist\t", ""))), store.playlists)
        assertEquals(store.playlists, store.history)
    }

    @Test fun sparseWritesCanReuseAnUnambiguousStoredCreditWithoutGuessingAcrossConflicts() = runTest {
        val store = Store(listOf(StoredTrackArtist("a", "A"), StoredTrackArtist("a", "a"), StoredTrackArtist("a", "null"),
            StoredTrackArtist("b", "Lead"), StoredTrackArtist("b", "Guest"), StoredTrackArtist("b", " Unknown ")))
        val resolved = store.reconcileArtists(mapOf("a" to null, "b" to null))
        assertEquals(mapOf("a" to "A"), resolved)
        assertEquals(mapOf("a" to ("A" to listOf("null"))), store.history)
    }

    companion object {
        private fun unusedQueries() = Proxy.newProxyInstance(PlaylistDao::class.java.classLoader,
            arrayOf(PlaylistDao::class.java)) { _, method, _ -> error("Unexpected query ${method.name}") } as PlaylistDao
    }
}
