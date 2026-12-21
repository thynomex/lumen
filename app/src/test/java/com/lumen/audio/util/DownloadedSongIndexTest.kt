package com.lumen.audio.util

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class DownloadedSongIndexTest {
    private class MemoryStore : DownloadedSongIndex.Store {
        val videoUris = mutableMapOf<String, String>()
        val names = mutableMapOf<String, String>()
        var complete = false
        var reads = 0
        var saves = 0
        var allowSave = true
        override fun read(videoId: String): String? { reads++; return videoUris[videoId] }
        override fun write(videoId: String, uri: String?) { if (uri == null) videoUris.remove(videoId) else videoUris[videoId] = uri }
        override fun migrationComplete() = complete
        override fun legacyNames(): Map<String, String> = names.toMap()
        override fun saveMigration(videoUris: Map<String, String>, legacyNames: Map<String, String>): Boolean {
            saves++
            if (!allowSave) return false
            videoUris.forEach { (id, uri) -> this.videoUris.putIfAbsent(id, uri) }
            names.putAll(legacyNames)
            complete = true
            return true
        }
    }

    @Test fun playlistDownloadMayReplaceOfflineTrackAndIndexesNewFileBeforeRemovingOldFile() {
        assertTrue(SongDownloader.shouldSkipDownload(null, replaceExisting = false).not())
        assertTrue(SongDownloader.shouldSkipDownload("content://audio/old", replaceExisting = false))
        assertFalse(SongDownloader.shouldSkipDownload("content://audio/old", replaceExisting = true))

        val events = mutableListOf<String>()
        SongDownloader.publishDownloadReplacement(
            videoId = "video",
            newUri = "content://audio/new",
            previousUri = "content://audio/old",
            writeMapping = { id, uri -> events += "map:$id:$uri" },
            deletePrevious = { uri -> events += "delete:$uri" }
        )
        assertEquals(listOf("map:video:content://audio/new", "delete:content://audio/old"), events)
    }

    @Test fun replacementDoesNotDeleteSameUriAndCleanupFailureDoesNotUndoNewMapping() {
        val sameUriEvents = mutableListOf<String>()
        SongDownloader.publishDownloadReplacement("video", "content://audio/same", "content://audio/same",
            { _, uri -> sameUriEvents += "map:$uri" }, { sameUriEvents += "delete:$it" })
        assertEquals(listOf("map:content://audio/same"), sameUriEvents)

        val mapped = mutableListOf<String>()
        SongDownloader.publishDownloadReplacement("video", "content://audio/new", "content://audio/old",
            { _, uri -> mapped += uri }, { error("provider refused deletion") })
        assertEquals(listOf("content://audio/new"), mapped)
    }

    @Test fun tenThousandUndownloadedTapsOnlyReadTheirVideoId() {
        val store = MemoryStore()
        var validated = 0
        var normalized = 0
        val index = DownloadedSongIndex(store) { validated++; true }
        repeat(10_000) {
            assertNull(index.lookup("video-$it") { normalized++; error("A miss must not clean titles or scan storage") })
        }
        assertEquals(10_000, store.reads)
        assertEquals(0, validated)
        assertEquals(0, normalized)
        assertEquals(0, store.saves)
    }

    @Test fun indexedDownloadChecksOnlySavedUriAndDeletedUriIsCleared() {
        val store = MemoryStore().apply { videoUris["video"] = "content://audio/1" }
        var exists = true
        val checked = mutableListOf<String>()
        val index = DownloadedSongIndex(store) { checked += it; exists }
        assertEquals("content://audio/1", index.lookup("video") { error("Indexed lookup must not normalize filenames") })
        exists = false
        assertNull(index.lookup("video"))
        assertFalse(store.videoUris.containsKey("video"))
        assertNull(index.lookup("video"))
        assertEquals(listOf("content://audio/1", "content://audio/1"), checked)
        assertEquals(3, store.reads)
    }

    @Test fun oneMigrationIndexesVideoIdsAndPreVideoIdNamesAndSurvivesRestart() {
        val store = MemoryStore()
        val index = DownloadedSongIndex(store) { true }
        var scans = 0
        index.migrateOnce {
            scans++
            listOf(LegacyDownload("Title - Artist [dQw4w9WgXcQ].ogg", "content://audio/2"),
                LegacyDownload("Old title - Old artist.mp3", "content://audio/1"),
                LegacyDownload("Cover.jpg", "content://image/1"))
        }
        index.migrateOnce { scans++; error("Migration may only run once") }
        assertEquals("content://audio/2", index.lookup("dQw4w9WgXcQ"))
        assertEquals("content://audio/1", index.lookup("legacy") { listOf("Old title - Old artist.mp3") })
        assertEquals("content://audio/1", index.lookup("legacy") { error("The migrated video ID is now indexed") })
        val restarted = DownloadedSongIndex(store) { true }
        restarted.migrateOnce { scans++; error("A persisted migration must survive process restarts") }
        assertEquals("content://audio/2", restarted.lookup("dQw4w9WgXcQ"))
        assertEquals(1, scans)
        assertEquals(1, store.saves)
        assertTrue(store.complete)
        assertFalse(store.names.containsKey("Cover.jpg"))
    }

    @Test fun sanitizedLegacyNameCanBeMappedOnceWithoutASqliteQuery() {
        val store = MemoryStore().apply { names["Test_ title - Artist.mp3"] = "file:///music/old.mp3"; complete = true }
        val index = DownloadedSongIndex(store) { true }
        assertEquals("file:///music/old.mp3", index.lookup("video") {
            DownloadFileNames.legacyNames("Test: title [Official Audio]", "Artist - Topic", "video")
        })
        assertEquals("file:///music/old.mp3", store.videoUris["video"])
        assertEquals(0, store.saves)
    }

    @Test fun deletedLegacyEntryCannotProduceAFalseOfflineHit() {
        val store = MemoryStore().apply { names["Old.mp3"] = "file:///deleted.mp3" }
        val index = DownloadedSongIndex(store) { false }
        assertNull(index.lookup("video") { listOf("Old.mp3") })
        assertNull(store.videoUris["video"])
    }

    @Test fun migrationPreservesNewerVideoIdMappingAndFirstDuplicate() {
        val store = MemoryStore().apply { videoUris["existing"] = "content://audio/new" }
        val index = DownloadedSongIndex(store) { true }
        index.migrateOnce {
            listOf(LegacyDownload("Track [existing].m4a", "content://audio/old"),
                LegacyDownload("Track [video].ogg", "content://audio/most-recent"),
                LegacyDownload("Track [video].m4a", "content://audio/older"))
        }
        assertEquals("content://audio/new", index.lookup("existing"))
        assertEquals("content://audio/most-recent", index.lookup("video"))
    }

    @Test fun deniedDiscoveryOrFailedCommitDoesNotMarkMigrationComplete() {
        val store = MemoryStore()
        val index = DownloadedSongIndex(store) { true }
        assertThrows(SecurityException::class.java) { index.migrateOnce { throw SecurityException("Permission denied") } }
        assertFalse(store.complete)
        store.allowSave = false
        assertThrows(IOException::class.java) { index.migrateOnce { emptyList() } }
        assertFalse(store.complete)
        store.allowSave = true
        index.migrateOnce { listOf(LegacyDownload("Track [video].opus", "content://audio/1")) }
        assertTrue(store.complete)
        assertEquals("content://audio/1", index.lookup("video"))
    }

    @Test fun compiledCleaningRulesPreservePublishedNamesAndAlbumBehavior() {
        val annotations = listOf("[Official Music Video]", "(official music video)", "[Official Video]", "(official video)",
            "[lyrics]", "(lyrics)", "[Lyric Video]", "(lyric video)", "[Official Audio]", "(official audio)",
            "official music video", "official video", "lyric video", "[video]", "(video)", "[Official Release]", "(official release)")
        annotations.forEach { assertEquals(it, "Track", DownloadFileNames.cleanTitle(" Track   $it - ")) }
        assertEquals("Artist", DownloadFileNames.cleanArtist(" Artist - Topic "))
        assertEquals("Track", DownloadFileNames.cleanAlbum("Track [Official Audio] (slowed + reverb)"))
        assertEquals("dQw4w9WgXcQ", DownloadFileNames.videoId("Track - Artist [dQw4w9WgXcQ].m4a"))
        assertNull(DownloadFileNames.videoId("Track - Artist.mp3"))
    }
}
