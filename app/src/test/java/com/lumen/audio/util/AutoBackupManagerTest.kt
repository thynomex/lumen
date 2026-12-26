package com.lumen.audio.util

import com.lumen.audio.data.db.PlaylistEntity
import com.lumen.audio.data.db.PlaylistSongEntity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AutoBackupManagerTest {
    @org.junit.Test fun scheduleMatchesDuePolicyAndMarkerStaysLocal() {
        org.junit.Assert.assertEquals(7L, AutoBackupManager.intervalDays("WEEKLY"))
        org.junit.Assert.assertEquals(1L, AutoBackupManager.intervalDays("daily"))
        org.junit.Assert.assertEquals(30L, AutoBackupManager.intervalDays("MONTHLY"))
        org.junit.Assert.assertNull(AutoBackupManager.intervalDays("MANUAL"))
        org.junit.Assert.assertFalse(AutoBackupManager.portableSetting("lumen_defaults_184"))
    }

    @get:Rule val temporary = TemporaryFolder()
    private val day = 86_400_000L

    @Test fun dailyRunsOnlyAtOrAfterOneDay() {
        assertFalse(AutoBackupManager.isBackupDue(true, "DAILY", 100, 100 + day - 1))
        assertTrue(AutoBackupManager.isBackupDue(true, "DAILY", 100, 100 + day))
        assertTrue(AutoBackupManager.isBackupDue(true, "DAILY", 100, 100 + 2 * day))
    }

    @Test fun weeklyRunsOnlyAtOrAfterSevenDays() {
        assertFalse(AutoBackupManager.isBackupDue(true, "WEEKLY", 100, 100 + 7 * day - 1))
        assertTrue(AutoBackupManager.isBackupDue(true, "WEEKLY", 100, 100 + 7 * day))
    }

    @Test fun disabledManualAndUnknownFrequenciesNeverRun() {
        assertFalse(AutoBackupManager.isBackupDue(false, "DAILY", 0, 100 * day))
        assertFalse(AutoBackupManager.isBackupDue(true, "MANUAL", 0, 100 * day))
        assertFalse(AutoBackupManager.isBackupDue(true, "unknown", 0, 100 * day))
    }

    @Test fun firstBackupIsDueButFutureTimestampDoesNotLoop() {
        assertTrue(AutoBackupManager.isBackupDue(true, "WEEKLY", 0, 100))
        assertFalse(AutoBackupManager.isBackupDue(true, "DAILY", 100, 99))
    }

    @Test fun rotationKeepsFiveNewestTimestampsAndIgnoresOtherFiles() {
        val directory = temporary.newFolder()
        (1..9).forEach { File(directory, "lumen_backup_" + it + ".json").writeText("{}") }
        val other = File(directory, "notes.json").apply { writeText("keep") }
        val partial = File(directory, ".backup-partial.tmp").apply { writeText("partial") }
        AutoBackupManager.pruneOldBackups(directory)
        assertEquals((9 downTo 5).map { "lumen_backup_" + it + ".json" }, AutoBackupManager.backupFiles(directory).map { it.name })
        assertTrue(other.exists())
        assertTrue(partial.exists())
    }

    @Test fun rotationSupportsCustomLimitAndMissingDirectory() {
        val directory = temporary.newFolder()
        (1..3).forEach { File(directory, "lumen_backup_" + it + ".json").writeText("{}") }
        AutoBackupManager.pruneOldBackups(directory, 1)
        assertEquals(1, AutoBackupManager.backupFiles(directory).size)
        assertTrue(AutoBackupManager.backupFiles(File(directory, "missing")).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { AutoBackupManager.pruneOldBackups(directory, 0) }
    }

    @Test fun rotationKeepsNewestBackupsAcrossBothBrandNames() {
        val directory = temporary.newFolder()
        val names = listOf("spatialflow_backup_9.json", "lumen_backup_10.json", "spatialflow_backup_11.json")
        names.forEach { File(directory, it).writeText("{}") }

        AutoBackupManager.pruneOldBackups(directory, 2)

        assertEquals(listOf("spatialflow_backup_11.json", "lumen_backup_10.json"),
            AutoBackupManager.backupFiles(directory).map { it.name })
        assertFalse(File(directory, names.first()).exists())
    }

    @Test fun jsonRoundTripPreservesEveryPreferenceTypeAndPlaylistField() {
        val settings = mapOf("bool" to true, "int" to 42, "long" to 9_007_199_254_740_993L,
            "float" to 0.25f, "string" to "Jazz / 日本語\n\"quoted\"", "set" to setOf("jazz", "rock"))
        val playlists = listOf(PlaylistEntity(7, "Favorites", 123, "image"))
        val songs = listOf(PlaylistSongEntity(9, 7, "video", "Song", "Artist", "Album", 321, "image", 456, 2, -14.2f))
        val decoded = AutoBackupManager.decodeBackup(AutoBackupManager.serializeBackup(settings, setOf("12", "-3"), playlists, songs))
        assertEquals(settings, decoded.settings)
        assertEquals(setOf("12", "-3"), decoded.favorites)
        assertEquals(playlists, decoded.playlists)
        assertEquals(songs, decoded.songs)
    }

    @Test fun atomicWriteReplacesCompleteJsonWithoutLeavingTemporaryFiles() {
        val directory = temporary.newFolder()
        val target = File(directory, "spatialflow_backup_1.json")
        target.writeText("old")
        val json = AutoBackupManager.serializeBackup(mapOf("text" to "音楽"), emptySet(), emptyList(), emptyList())
        AutoBackupManager.writeAtomically(target, json)
        assertEquals(json, target.readText())
        assertEquals("音楽", AutoBackupManager.decodeBackup(target.readText()).settings["text"])
        assertEquals(listOf(target), directory.listFiles()!!.toList())
    }

    @Test fun failedAtomicReplacementCleansTemporaryFileAndPreservesExistingTarget() {
        val directory = temporary.newFolder()
        val target = File(directory, "occupied").apply { mkdir(); File(this, "keep").writeText("original") }
        assertThrows(Exception::class.java) { AutoBackupManager.writeAtomically(target, "new") }
        assertEquals("original", File(target, "keep").readText())
        assertEquals(listOf(target), directory.listFiles()!!.toList())
    }

    @Test fun malformedOrUnsupportedBackupIsRejected() {
        assertThrows(Exception::class.java) { AutoBackupManager.decodeBackup("{broken") }
        assertThrows(IllegalArgumentException::class.java) { AutoBackupManager.decodeBackup("{\"version\":999}") }
    }

    @Test fun orphanPlaylistSongsAreRejectedBeforeRestore() {
        val songs = listOf(PlaylistSongEntity(1, 99, "id", "title", "artist", "album", 100))
        val json = AutoBackupManager.serializeBackup(emptyMap<String, Any>(), emptySet(), emptyList(), songs)
        assertThrows(IllegalArgumentException::class.java) { AutoBackupManager.decodeBackup(json) }
    }
}
