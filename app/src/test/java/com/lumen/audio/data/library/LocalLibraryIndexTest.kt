package com.lumen.audio.data.library

import com.lumen.audio.data.db.LocalSongEntity
import com.lumen.audio.util.LocalTrackMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLibraryIndexTest {

    private fun entity(
        id: Long,
        title: String = "Track $id",
        artist: String = "Artist $id",
        path: String? = "/storage/emulated/0/Music/track_$id.flac",
        duration: Long = 180_000L,
        dateModified: Long = 1_700_000_000L,
        fileSize: Long = 12_000_000L,
        albumName: String? = "Album $id"
    ) = LocalSongEntity(
        mediaStoreId = id,
        title = title,
        artist = artist,
        albumId = id * 10,
        albumName = albumName,
        path = path,
        duration = duration,
        dateAdded = 1_700_000_000L,
        dateModified = dateModified,
        fileSize = fileSize
    )

    private fun row(
        id: Long,
        rawTitle: String? = "Raw $id",
        rawArtist: String? = "Raw Artist $id",
        path: String? = "/storage/emulated/0/Music/track_$id.flac",
        duration: Long = 180_000L,
        dateModified: Long = 1_700_000_000L,
        fileSize: Long = 12_000_000L,
        albumName: String? = "Album $id"
    ) = MediaStoreAudioRow(
        id = id,
        rawTitle = rawTitle,
        displayName = "track_$id.flac",
        relativePath = "Music/",
        rawArtist = rawArtist,
        albumId = id * 10,
        albumName = albumName,
        path = path,
        duration = duration,
        dateAdded = 1_700_000_000L,
        dateModified = dateModified,
        fileSize = fileSize
    )

    @Test
    fun unchangedRowsSkipMetadataResolutionAndProduceZeroDbWrites() {
        val cached = mapOf(1L to entity(1L, title = "Resolved One", artist = "Resolved Artist"))
        var resolveCalls = 0
        val delta = LocalLibraryIndex.computeDelta(
            cachedById = cached,
            currentRows = listOf(row(1L)),
            forceResolve = false
        ) {
            resolveCalls++
            LocalTrackMetadata("Should Not Run", "Nope")
        }

        assertEquals(0, resolveCalls)
        assertFalse(delta.hasChanges)
        assertTrue(delta.upserts.isEmpty())
        assertTrue(delta.removedIds.isEmpty())
        assertEquals(1, delta.songs.size)
        assertEquals("Resolved One", delta.songs[0].title)
        assertEquals("Resolved Artist", delta.songs[0].artist)
        assertEquals(31L * 1_700_000_000L + 12_000_000L, delta.songs[0].artworkVersion)
    }

    @Test
    fun deltaResolvesOnlyNewAndModifiedRowsAndDeletesRemovedIds() {
        val cached = mapOf(
            1L to entity(1L, title = "Kept", artist = "Artist 1"),
            2L to entity(2L, title = "Old Title", artist = "Old Artist", dateModified = 100L),
            3L to entity(3L, title = "Deleted", artist = "Gone")
        )
        val resolvedIds = mutableListOf<Long>()
        val delta = LocalLibraryIndex.computeDelta(
            cachedById = cached,
            currentRows = listOf(
                row(1L),
                row(2L, dateModified = 200L),
                row(4L)
            ),
            forceResolve = false
        ) { r ->
            resolvedIds += r.id
            LocalTrackMetadata("Fresh ${r.id}", "Fresh Artist ${r.id}")
        }

        assertEquals(listOf(2L, 4L), resolvedIds)
        assertTrue(delta.hasChanges)
        assertEquals(listOf(2L, 4L), delta.upserts.map { it.mediaStoreId })
        assertEquals(listOf(3L), delta.removedIds)
        assertEquals(listOf("Kept", "Fresh 2", "Fresh 4"), delta.songs.map { it.title })
    }

    @Test
    fun forceResolveReResolvesUnchangedRows() {
        val cached = mapOf(1L to entity(1L, title = "Old", artist = "Old"))
        var resolveCalls = 0
        val delta = LocalLibraryIndex.computeDelta(
            cachedById = cached,
            currentRows = listOf(row(1L)),
            forceResolve = true
        ) {
            resolveCalls++
            LocalTrackMetadata("Forced", "Artist")
        }

        assertEquals(1, resolveCalls)
        assertEquals(1, delta.upserts.size)
        assertEquals("Forced", delta.songs.single().title)
    }

    @Test
    fun filterCachedAppliesHiddenFoldersAndMinDuration() {
        val cached = listOf(
            entity(1L, path = "/storage/emulated/0/Music/good.flac", duration = 120_000L),
            entity(2L, path = "/storage/emulated/0/WhatsApp/voice.opus", duration = 120_000L),
            entity(3L, path = "/storage/emulated/0/Music/short.mp3", duration = 10_000L)
        )
        val visible = LocalLibraryIndex.filterCached(
            cached = cached,
            hiddenFolders = listOf("/storage/emulated/0/WhatsApp"),
            minDurationMs = 30_000L
        )
        assertEquals(listOf(1L), visible.map { it.id })
    }

    @Test
    fun matchesDisplayedDetectsMetadataChangeForSameSongId() {
        val before = listOf(entity(1L, title = "Before", artist = "A").toSongItem())
        val after = listOf(entity(1L, title = "After", artist = "A").toSongItem())
        assertTrue(LocalLibraryIndex.matchesDisplayed(before, listOf(entity(1L, title = "Before", artist = "A").toSongItem())))
        assertFalse(LocalLibraryIndex.matchesDisplayed(before, after))
    }

    @Test
    fun matchDownloadedEntityMatchesContentAndFileUrisWithSizeCheck() {
        val e1 = entity(42L, path = "/storage/emulated/0/Music/Lumen/song.flac", fileSize = 5_000L)
        val byId = mapOf(e1.mediaStoreId to e1)
        val byPath = mapOf(e1.path!! to e1)

        assertNotNull(
            LocalLibraryIndex.matchDownloadedEntity(
                "content://media/external/audio/media/42", 5_000L, byId, byPath
            )
        )
        assertNotNull(
            LocalLibraryIndex.matchDownloadedEntity(
                "file:///storage/emulated/0/Music/Lumen/song.flac", 5_000L, byId, byPath
            )
        )
        assertNull(
            LocalLibraryIndex.matchDownloadedEntity(
                "content://media/external/audio/media/42", 9_999L, byId, byPath
            )
        )
    }
}
