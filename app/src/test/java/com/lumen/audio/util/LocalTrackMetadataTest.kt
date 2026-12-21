package com.lumen.audio.util

import com.lumen.audio.data.lyrics.MetadataRepair
import org.junit.Assert.*
import org.junit.Test

class LocalTrackMetadataTest {
    @Test fun embeddedTagsMediaStoreAndDisplayNameFillSeparateFields() {
        val tags = LocalTrackMetadata("  Tagged title  ", " <UnKnOwN> ", "Album", 1234)
        val indexed = LocalTrackMetadata("Indexed title", "  Björk  ", "Indexed album", 4000)
        val resolved = LocalTrackMetadata.resolve(tags, indexed, null, "Wrong artist - Wrong title.flac")
        assertEquals(LocalTrackMetadata("Tagged title", "Björk", "Album", 1234), resolved)

        val partial = LocalTrackMetadata.resolve(LocalTrackMetadata(artist = "Tagged performer"),
            LocalTrackMetadata(" Unknown Title ", "Indexed artist"), null, "Someone - Filename title.aiff")
        assertEquals(LocalTrackMetadata("Filename title", "Tagged performer"), partial)

        val onlyFilename = LocalTrackMetadata.resolve(LocalTrackMetadata(), LocalTrackMetadata(artist = " unknown Artist "),
            null, "Filename title - Local artist [zRi_8QbTLpA].ogg", lumenDownload = true)
        assertEquals(LocalTrackMetadata("Filename title", "Local artist"), onlyFilename)
        val autoTitle = LocalTrackMetadata.resolve(LocalTrackMetadata(), LocalTrackMetadata("Singer - Tune", "<unknown>"),
            null, "Singer - Tune.flac")
        assertEquals(LocalTrackMetadata("Tune", "Singer"), autoTitle)
    }

    @Test fun filesWithoutMediaStorePathsRetainTheirOriginAndAllAudioExtensionsAreRemoved() {
        val formats = listOf("FLAC", "ogg", "OpUs", "wav", "AIFF", "mka", "3gp", "amr", "m4b", "webm", "aac", "mp3", "m4a")
        for (extension in formats) {
            val expected = LocalTrackMetadata("Side A - Live", "A-Ha")
            val name = "Side A - Live - A-Ha [zRi_8QbTLpA]." + extension
            assertEquals(expected, LocalTrackMetadata.fromFileName(null, name))
            assertEquals(expected, LocalTrackMetadata.fromFileName("Music/Lumen/Songs/" + name))
            assertEquals(expected, LocalTrackMetadata.fromFileName("Music/SpatialFlow/Side A - Live - A-Ha." + extension))
            assertEquals(expected, LocalTrackMetadata.fromFileName(null, "A-Ha - Side A - Live." + extension))
            assertEquals(expected, LocalTrackMetadata.fromFileName("Music/Imports/A-Ha - Side A - Live [zRi_8QbTLpA]." + extension))
        }
        assertEquals(LocalTrackMetadata("Song", null), LocalTrackMetadata.fromFileName(null, "Song.opus"))
        assertEquals(LocalTrackMetadata("Song", null),
            LocalTrackMetadata.fromFileName(null, "Song - UNKNOWN ARTIST [id].m4a", lumenDownload = true))
        assertEquals(LocalTrackMetadata("Song [Live]", "Band"),
            LocalTrackMetadata.fromFileName("Music/Imports/Band - Song [Live].wav"))
        assertEquals(LocalTrackMetadata(), LocalTrackMetadata.fromFileName("https://example.test/One - Two.opus"))
        assertEquals(LocalTrackMetadata(), LocalTrackMetadata.fromFileName("content://provider/document/12"))
    }

    @Test fun publicationUsesOriginalFieldsEvenWhenTheFilenameChangesUnicodeOrContainsDashes() {
        val actual = LocalTrackMetadata("Act I - Finale", "MØ & Björk")
        val sanitized = "Act I - Finale - M_ _ Bj_rk [zRi_8QbTLpA].ogg"
        assertEquals(actual, LocalTrackMetadata.forPublication(actual, sanitized) { error("Fields are complete") })
        assertEquals(actual, LocalTrackMetadata.forPublication(actual.copy(artist = " unknown ARTIST "), sanitized) {
            LocalTrackMetadata("Other title", "MØ & Björk")
        })
        assertEquals(LocalTrackMetadata("Song", "Legacy Artist"),
            LocalTrackMetadata.forPublication(null, "Song - Legacy Artist.mp3") { LocalTrackMetadata() })
    }

    @Test fun publicationFillsMissingArtistOrTitleFromTheManagedFilename() {
        val file = "Filename title - Filename artist [zRi_8QbTLpA].opus"
        val suppliedTitle = LocalTrackMetadata("Supplied title", " unknown artist ")
        val tagged = LocalTrackMetadata("Tag title", "<unknown>", "Tag album", 8_000)
        assertEquals(LocalTrackMetadata("Supplied title", "Filename artist", "Tag album", 8_000),
            LocalTrackMetadata.forPublication(suppliedTitle, file) { tagged })

        val suppliedArtist = LocalTrackMetadata(" Unknown Title ", "Supplied artist")
        assertEquals(LocalTrackMetadata("Filename title", "Supplied artist"),
            LocalTrackMetadata.forPublication(suppliedArtist, file) { LocalTrackMetadata(artist = "Tag artist") })
        assertNull(LocalTrackMetadata.forPublication(suppliedTitle, "Song - Unknown Artist [zRi_8QbTLpA].flac") {
            LocalTrackMetadata()
        }.artist)
    }

    @Test fun filenamesKeepUnicodeCreditsWhenTagsAreUnavailableAndRemainReadableByTheLegacyIndex() {
        val initial = "A: Song - Björk & 李 [zRi_8QbTLpA].flac"
        val stored = DownloadFileNames.storageName(initial)
        assertEquals("A_ Song - Björk & 李 [zRi_8QbTLpA].flac", stored)
        assertTrue(stored in DownloadFileNames.legacyNames("A: Song", "Björk & 李", "zRi_8QbTLpA"))
        val long = DownloadFileNames.storageName("音楽".repeat(80) + " - 李 [zRi_8QbTLpA].flac")
        assertTrue(long.toByteArray().size <= 255)
        assertFalse('\uFFFD' in long)
        assertEquals("zRi_8QbTLpA", DownloadFileNames.videoId(long))
        assertEquals("李", LocalTrackMetadata.fromFileName(null, long).artist)
    }

    @Test fun artworkOnlyEditsDoNotSubmitStaleTextAndPlaceholderEditsNeverBecomeWrites() {
        assertEquals(LocalTrackMetadata(), LocalTrackMetadata.tagEdits("Song", "Unknown Artist", "Song", ""))
        assertEquals(LocalTrackMetadata(), LocalTrackMetadata.tagEdits("Song", "Real artist", " UNKNOWN TITLE ", " <UNKNOWN> "))
        assertEquals(LocalTrackMetadata(title = "Retitled"), LocalTrackMetadata.tagEdits("Song", "A", "Retitled", "A"))
        assertEquals(LocalTrackMetadata(artist = "Edited artist"), LocalTrackMetadata.tagEdits("Song", null, "Song", " Edited artist "))
    }

    @Test fun lyricsRepairPreservesVersionsAndFeaturedArtistsForPlaybackAndStripsThemOnlyForSearch() {
        val repair = MetadataRepair()
        val filename = "/storage/Music/Lumen/Playlists/One/Song (Live) - A feat. B [zRi_8QbTLpA].opus"
        val track = repair.repair(" <unknown> ", " uNkNoWn ArTiSt ", null, 0L, filename)
        assertEquals("Song (Live)", track.rawTitle)
        assertEquals("A feat. B", track.rawArtist)
        assertEquals("Song", track.cleanedTitle)
        assertEquals("A", track.cleanedArtist)
        assertEquals("live", track.version)
        val supplied = repair.repair("Actual Song", "Producer & Singer feat. Guest", null, 0L, filename)
        assertEquals("Actual Song", supplied.rawTitle)
        assertEquals("Producer & Singer feat. Guest", supplied.rawArtist)
        assertEquals("Producer", supplied.cleanedArtist)
        val other = repair.repair(null, null, null, 0L, "/storage/Music/An Artist - Another Title.flac")
        assertEquals("An Artist", other.rawArtist)
        assertEquals("Another Title", other.rawTitle)
        val stream = repair.repair(null, "External Source", null, 0L, "https://stream.test/two - fields.m4a")
        assertEquals("", stream.rawArtist)
        assertEquals("", stream.cleanedArtist)
    }
}
