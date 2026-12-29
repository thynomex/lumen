package com.codetrio.spatialflow.data.db

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.data.backup.BackupSelection
import com.codetrio.spatialflow.data.backup.addBackupSettings
import com.codetrio.spatialflow.data.backup.readBackup
import com.codetrio.spatialflow.data.backup.restore
import com.codetrio.spatialflow.data.backup.AutoBackupWorker
import com.codetrio.spatialflow.data.backup.backupDirectories
import com.codetrio.spatialflow.util.FavoritesManager
import com.codetrio.spatialflow.data.backup.repairRestoredNumbers
import com.codetrio.spatialflow.data.backup.restoreBackupSettings
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LumenUpgradeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val name = "lumen-upgrade-test.db"

    @After fun cleanUp() { context.deleteDatabase(name) }

    @Test fun opensLumen186Library() = checkLibrary(9)
    @Test fun migratesLumenSchemaEight() = checkLibrary(8)

    @Test fun backupRetainsPreferenceTypesAcrossJsonAndRepairsOlderImports() {
        val prefs = context.getSharedPreferences("lumen-test-settings", Context.MODE_PRIVATE)
        try {
            prefs.edit().clear().putFloat("animation_speed", 1.5f)
                .putFloat("lg_blur_radius_dp", 7.5f).putFloat("ignore_short_audio_duration", 30f)
                .putLong("lg_throttle_ms", 16L).putLong("large", 5_000_000_000L)
                .putLong("small", 2L).putInt("limit", 4).apply()
            val original = prefs.all
            val json = JsonObject().apply { addBackupSettings(prefs) }
            prefs.edit().clear().apply()
            prefs.restoreBackupSettings(JsonParser.parseString(json.toString()).asJsonObject)
            assertEquals(original, prefs.all)
            json.remove("number_types")
            prefs.edit().clear().apply()
            prefs.restoreBackupSettings(JsonParser.parseString(json.toString()).asJsonObject)
            assertEquals(1.5f, prefs.getFloat("animation_speed", 0f))
            assertEquals(7.5f, prefs.getFloat("lg_blur_radius_dp", 0f))
            assertEquals(16L, prefs.getLong("lg_throttle_ms", 0L))
            prefs.edit().putBoolean("has_restored_backup", true).putInt("animation_speed", 1).apply()
            prefs.repairRestoredNumbers()
            assertEquals(1f, prefs.getFloat("animation_speed", 0f))
        } finally {
            context.deleteSharedPreferences("lumen-test-settings")
        }
    }

    @Test fun failedOverwriteKeepsLibrarySettingsAndFavorites() = runBlocking {
        val db = MusicDatabase.open(context, name)
        val prefs = context.getSharedPreferences("lumen-test-restore", Context.MODE_PRIVATE)
        val favorites = FavoritesManager(context)
        val before = favorites.favoriteIds
        val selection = BackupSelection(true, true, true, true, true)
        try {
            val local = PlaylistEntity(1, "Keep me", 1)
            db.playlistDao().insertPlaylist(local)
            prefs.edit().putBoolean("dark_mode", false).apply()
            check(favorites.replaceFavoriteIds(setOf("7")))
            val json = """{"playlists":[],"favorites":["3"],"settings":{"dark_mode":true}}"""
            val backup = json.byteInputStream().readBackup(selection)
            val failing = object : FavoritesManager(context) {
                override fun replaceFavoriteIds(ids: Set<String>): Boolean {
                    super.replaceFavoriteIds(ids)
                    return ids != setOf("3")
                }
            }
            val failure = runCatching { backup.restore(db, prefs, failing, overwrite = true) }.exceptionOrNull()
            assertEquals("Could not write favorites", failure?.message)
            assertEquals(local, db.playlistDao().getPlaylistById(1))
            assertEquals(setOf("7"), favorites.favoriteIds)
            assertEquals(false, prefs.getBoolean("dark_mode", true))
            backup.restore(db, prefs, favorites, overwrite = false)
            assertEquals(setOf("7", "3"), favorites.favoriteIds)
            backup.restore(db, prefs, favorites, overwrite = true)
            assertEquals(setOf("3"), favorites.favoriteIds)
            assertTrue(db.playlistDao().backupPlaylists().isEmpty())
            assertTrue(prefs.getBoolean("dark_mode", false))
        } finally {
            db.close()
            context.deleteSharedPreferences("lumen-test-restore")
            check(favorites.replaceFavoriteIds(before))
        }
    }

    @Test fun emptyBackupSelectionDoesNotCreateAFile() = runBlocking {
        val existing = context.backupDirectories().flatMap { it.listFiles().orEmpty().toList() }.toSet()
        val failure = runCatching {
            AutoBackupWorker.writeBackupJson(
                context,
                context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE),
                includeSettings = false,
                includeFavorites = false,
                includePlaylists = false,
                includeHistory = false,
                includeDownloadsManifest = false
            )
        }.exceptionOrNull()
        assertEquals("Select at least one section to back up", failure?.message)
        assertEquals(existing, context.backupDirectories().flatMap { it.listFiles().orEmpty().toList() }.toSet())
    }

    @Test fun mergeRemapsCollisionsAndAppendUsesTheLastPositionAfterDeletes() = runBlocking {
        val db = MusicDatabase.open(context, name)
        try {
            val dao = db.playlistDao()
            val local = PlaylistEntity(1, "Local", 1)
            dao.insertPlaylist(local)
            fun track(id: String) = PlaylistSongEntity(
                playlistId = 1, songId = id, title = id, artist = "Artist", album = "", duration = 1000
            )
            dao.appendPlaylistSongs(listOf("A", "B", "C", "D", "E").map(::track))
            dao.deletePlaylistSong(1, "A")
            dao.deletePlaylistSong(1, "B")
            dao.appendPlaylistSongs(listOf(track("F"), track("G")))
            val event = HistoryEventEntity(1, "C", "C", "Artist", 1000, null, 10, 1)
            dao.insertHistoryEvent(event)
            val incoming = listOf(local.copy(title = "Imported", createdAt = 2))
            val entries = listOf(track("X").copy(id = 3), track("Y").copy(id = 4, position = 1))
            val history = listOf(event.copy(songId = "X"))
            repeat(2) { dao.restoreLibrary(incoming, entries, history, overwrite = false) }
            assertEquals(local, dao.getPlaylistById(1))
            assertEquals(listOf("C", "D", "E", "F", "G"), dao.playlistEntries(1).map { it.songId })
            val imported = dao.getAllPlaylists().first().single { it.title == "Imported" }
            assertEquals(listOf("X", "Y"), dao.playlistEntries(imported.id).map { it.songId })
            assertEquals(listOf("C", "X"), dao.getAllHistoryEventsSync().map { it.songId }.sorted())
            val deleted = PlaylistEntity(99, "Deleted", 3)
            dao.insertPlaylist(deleted)
            dao.insertPlaylistSong(track("orphan").copy(playlistId = deleted.id))
            dao.deletePlaylist(deleted)
            assertEquals(listOf("orphan"), dao.playlistEntries(deleted.id).map { it.songId })
            val backupPlaylists = dao.backupPlaylists()
            val backupEntries = dao.backupEntries()
            assertEquals(listOf("C", "D", "E", "F", "G", "X", "Y"), backupEntries.map { it.songId })
            dao.restoreLibrary(backupPlaylists, backupEntries, null, overwrite = true)
            assertEquals(listOf("C", "D", "E", "F", "G"), dao.playlistEntries(local.id).map { it.songId })
            assertEquals(listOf("X", "Y"), dao.playlistEntries(imported.id).map { it.songId })

            val invalid = runCatching {
                dao.restoreLibrary(incoming, listOf(track("bad").copy(playlistId = 5)), emptyList(), true)
            }
            assertTrue(invalid.isFailure)
            assertEquals(local, dao.getPlaylistById(1))
            dao.restoreLibrary(incoming, entries, null, overwrite = true)
            assertEquals(incoming, dao.getAllPlaylists().first())
            assertEquals(listOf("X", "Y"), dao.playlistEntries(1).map { it.songId })
            assertEquals(2, dao.getAllHistoryEventsSync().size)
        } finally {
            db.close()
        }
    }

    // Use the SQL generated by Lumen 1.8.6, independent of the current Room entities.
    private fun checkLibrary(version: Int) = runBlocking {
        context.deleteDatabase(name)
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            instrumentation.context.assets.open("lumen-1.8.6.sql").bufferedReader().useLines { lines ->
                for (sql in lines) {
                    if (version == 8 && "room_master_table" in sql) continue
                    db.execSQL(if (version == 8) sql.replace(", `albumId` TEXT, `albumName` TEXT, `artistId` TEXT", "") else sql)
                }
            }
            db.execSQL("INSERT INTO playlists VALUES(1,'Road trip',123,NULL)")
            db.execSQL("INSERT INTO playlist_songs VALUES(1,1,'x','First','A','B',120000,NULL,10,0,-12.5,1)")
            db.execSQL("INSERT INTO history_events (eventId,songId,title,artist,duration,timestamp,hourOfDay,isExplicit) VALUES(1,'x','First','A',120000,123,4,1)")
            if (version == 9) db.execSQL("UPDATE history_events SET artistId='artist-x'")
            db.execSQL("INSERT INTO local_songs VALUES(9,'Local','A',1,NULL,NULL,3000,10,20,1024)")
            db.execSQL("INSERT INTO pending_scrobbles VALUES(2,'A','Second','B','A',90,42,0,0,NULL),(1,'A','First','B','A',120,42,2,10,'offline')")
            db.version = version
        }
        val db = MusicDatabase.open(context, name)
        try {
            val playlists = db.playlistDao()
            assertEquals("Road trip", playlists.getPlaylistById(1)?.title)
            assertTrue(playlists.getSongsForPlaylist(1).first().single().isExplicit)
            val history = playlists.getAllHistoryEventsSync().single()
            assertEquals("x", history.songId)
            assertEquals(if (version == 9) "artist-x" else null, history.artistId)
            val queue = db.lastFmScrobbleDao().getPendingScrobblesList()
            assertEquals(listOf("First", "Second"), queue.map { it.toScrobbleItem().title })
            assertEquals(2, queue.first().attemptCount)
            assertEquals("offline", queue.first().lastError)
            db.openHelper.readableDatabase.query("SELECT title FROM local_songs WHERE mediaStoreId = 9").use {
                assertTrue(it.moveToFirst())
                assertEquals("Local", it.getString(0))
            }
        } finally {
            db.close()
        }
    }
}
