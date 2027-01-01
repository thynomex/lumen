package com.codetrio.spatialflow.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupReaderTest {
    private val all = BackupSelection(true, true, true, true, true)

    @Test fun previewCountsRowsWithoutRetainingThemAndRejectsChangedContent() {
        val json = """{"history":[{"songId":"A"}],"favorites":[1,"2"],"playlists":[]}"""
        val preview = json.byteInputStream().readBackup()
        assertNull(preview.history)
        assertNull(preview.favorites)
        assertEquals(mapOf("history" to 1, "favorites" to 2, "playlists" to 0), preview.counts)
        val selected = json.byteInputStream().readBackup(all.copy(history = false))
        assertEquals(preview.fingerprint, selected.fingerprint)
        assertEquals(setOf("1", "2"), selected.favorites)
        assertEquals(emptyList<Any>(), selected.playlists)
        assertNotEquals(preview.fingerprint, json.replace("A", "B").byteInputStream().readBackup().fingerprint)
    }

    @Test fun malformedSelectedSectionsCannotProduceARestorePlan() {
        for (invalid in listOf(
            """"downloads_manifest":[42]""", """"downloads_manifest":[null]""",
            """"downloads_manifest":[{}]""", """"favorites":["invalid"]""",
            """"history":[{}]""", """"playlists":[],"playlists":[]"""
        )) {
            assertThrows(Exception::class.java) { "{$invalid}".byteInputStream().readBackup(all) }
        }
        val json = """{"playlists":[],"downloads_manifest":[42]}"""
        assertEquals(1, json.byteInputStream().readBackup().counts["downloads_manifest"])
        assertEquals(emptyList<Any>(), json.byteInputStream().readBackup(all.copy(downloads = false)).downloads)
    }

    @Test fun settingsAreValidatedBeforeWritingEvenOnACleanInstall() {
        for (invalid in listOf(
            """"dark_mode":"yes"""", """"song_cache_max_size":1.2""",
            """"smart_preload_depth":"2"""", """"animation_speed":1e99"""
        )) {
            val data = """{"settings":{$invalid}}""".byteInputStream().readBackup(all)
            assertThrows(IllegalArgumentException::class.java) { data.settings!!.decodeSettings(emptyMap<String, Any>()) }
        }
    }
}
