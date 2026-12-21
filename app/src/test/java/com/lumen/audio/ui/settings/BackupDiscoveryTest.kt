package com.lumen.audio.ui.settings

import com.lumen.audio.util.BackupPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupDiscoveryTest {
    @Test fun searchesOnlyBackupNamesAndKnownLocations() {
        for (folder in listOf("Download/", "Documents/", "Download/SpatialFlow/", "Documents/SpatialFlow/Backups/",
            "Download/Lumen/Backups/", "Documents/Lumen/")) {
            assertTrue(isBackupCandidate(folder, "spatialflow_backup_20261012_091532.json"))
            assertTrue(isBackupCandidate(folder, "lumen_backup_123456.json"))
            assertTrue(isBackupCandidate(folder, "backup.json"))
        }
        assertTrue(isBackupCandidate("Download/Lumen/Backups/", "my mix.json"))
        assertFalse(isBackupCandidate("Documents/Other/", "spatialflow_backup_1.json"))
        assertFalse(isBackupCandidate("Download/", "other_backup.json"))
        assertFalse(isBackupCandidate("Download/", "lumen_backup_1.json.tmp"))
        assertFalse(isBackupCandidate("Download/Lumen/Backups/", "../another.json"))
    }

    @Test fun summaryUsesCreationTimeAndSectionSizesForBothBackupFormats() {
        val exported = """{"version":2,"app_version":"1.8.2","timestamp":42,
            "settings":{"appearance":"dark"},"favorites":["one","two"],"playlists":[{"title":"Mix"}],"history":[]}"""
        val info = checkNotNull(backupOverview(exported.reader(), 10L, true))
        assertEquals(42L, info.timestamp)
        assertEquals(2, info.sections[BackupPart.FAVORITES])
        assertEquals(1, info.sections[BackupPart.SETTINGS])
        assertEquals(1, info.sections[BackupPart.PLAYLISTS])
        assertEquals(0, info.sections[BackupPart.HISTORY])
        val legacy = """{"favorites":["one"]}"""
        assertEquals(10L, backupOverview(legacy.reader(), 10L, false)?.timestamp)
        assertNull(backupOverview(legacy.reader(), 10L, true))
    }

    @Test fun doesNotOfferUnrecognizedFilesOrUnsupportedVersions() {
        assertNull(backupOverview("""{"title":"unrelated"}""".reader(), 1L, false))
        assertNull(backupOverview("""{"version":999,"playlists":[]}""".reader(), 1L, false))
    }
}
