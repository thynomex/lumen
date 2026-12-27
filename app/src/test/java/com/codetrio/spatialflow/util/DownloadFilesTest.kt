package com.codetrio.spatialflow.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadFilesTest {
    @get:Rule val storage = TemporaryFolder()

    private fun audio(path: String): File = File(storage.root, path).apply {
        parentFile!!.mkdirs()
        writeText("audio fixture")
    }

    @Test
    fun onlyKnownDirectoriesAndFinishedAudioAreIncluded() {
        val expected = DownloadFiles.folders.flatMap { folder ->
            listOf(audio("$folder/Track.mp3"), audio("$folder/Songs/Track.OGG"), audio("$folder/Playlists/Road/Track.flac"))
        }
        audio("Download/Lumen/Songs/Sidecar.lrc")
        audio("Download/Lumen/Songs/Zero.opus").writeBytes(byteArrayOf())
        audio("Download/Other/Lumen - Me.mp3")
        audio("Download/Lumen backup/Track.mp3")
        audio("Music/SpatialFlow/Exports/Track.flac")
        audio("Music/Lumen/Playlists/Road/Archive/Track.flac")
        val files = DownloadFiles.files(storage.root).toList()
        assertEquals(expected.size, files.size)
        assertEquals(expected.toSet(), files.toSet())
        assertFalse(DownloadFiles.isFolder("Download/Lumen/Playlists/../"))
        assertFalse(DownloadFiles.isFolder("Music/SpatialFlow/Songs/Other/"))
        assertTrue(DownloadFiles.isFolder("Music/Lumen/Playlists/Family/"))
    }

    @Test
    fun fullVideoIdTakesPriorityOverNamesAcrossBothProducts() {
        val track = DownloadFiles.Track("Title", "Artist", "a_b-C")
        val old = audio("Download/Lumen/Songs/Title - Artist.mp3")
        val revised = audio("Music/SpatialFlow/Playlists/Live/Renamed - Credit [a_b-C].flac")
        assertEquals(revised, DownloadFiles.find(storage.root, track))
        assertTrue(revised.delete())
        assertEquals(old, DownloadFiles.find(storage.root, track))
        assertFalse(track.matches("Title - Artist [axb-C].flac"))
        assertFalse(track.matches("Title - Artist [a_b-c].opus"))
        assertFalse(track.matches("Title - Artist [a_b-C].lrc"))
        assertTrue(track.matches("Title - Artist [a_b-C] (1).opus"))
        assertNull(DownloadFiles.find(storage.root, DownloadFiles.Track("Title", "Another artist", "other")))
    }
}
