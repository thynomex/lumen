package com.lumen.audio.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class PlaybackDatabaseMigrationTest {
    private fun captureMigration(block: (SupportSQLiteDatabase) -> Unit): List<String> {
        val statements = mutableListOf<String>()
        val db = Proxy.newProxyInstance(SupportSQLiteDatabase::class.java.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, args ->
            when (method.name) {
                "execSQL" -> { statements += args!![0] as String; null }
                else -> error("Unexpected database operation: ${method.name}")
            }
        } as SupportSQLiteDatabase
        block(db)
        return statements
    }

    @Test fun versionThreeToFourAddsEveryQueryIndexWithoutMutatingData() {
        val migration = MusicDatabase.MIGRATION_3_4
        assertEquals(3, migration.startVersion); assertEquals(4, migration.endVersion)
        val statements = captureMigration(migration::migrate)
        assertEquals(5, statements.size)
        assertTrue(statements.all { it.startsWith("CREATE INDEX IF NOT EXISTS ") })
        val indexedColumns = statements.map { it.substringAfter(" ON ") }.toSet()
        assertEquals(setOf("playlist_songs (playlistId, position, addedAt)", "playlist_songs (songId)",
            "history_events (timestamp)", "history_events (songId)", "history_events (artist)"), indexedColumns)
        assertTrue(statements.none { it.contains("UNIQUE") || it.contains("DROP") || it.contains("DELETE") })
    }

    @Test fun versionTwoRetainsItsExistingNonDestructiveMigrationPath() {
        assertEquals(2, MusicDatabase.MIGRATION_2_3.startVersion)
        assertEquals(3, MusicDatabase.MIGRATION_2_3.endVersion)
        val statements = captureMigration { db ->
            MusicDatabase.MIGRATION_2_3.migrate(db); MusicDatabase.MIGRATION_3_4.migrate(db)
        }
        assertEquals("ALTER TABLE playlist_songs ADD COLUMN lufs REAL DEFAULT NULL", statements.first())
        assertTrue(statements.none { it.contains("DROP TABLE") || it.contains("DELETE FROM") })
    }

    @Test fun versionSevenToEightCreatesLocalSongsTableAndIndexesNonDestructively() {
        val migration = MusicDatabase.MIGRATION_7_8
        assertEquals(7, migration.startVersion)
        assertEquals(8, migration.endVersion)
        val statements = captureMigration(migration::migrate)
        assertEquals(8, statements.size)
        assertTrue(statements[0].contains("CREATE TABLE IF NOT EXISTS `local_songs`"))
        assertTrue(statements[0].contains("PRIMARY KEY(`mediaStoreId`)"))
        val expectedIndexes = setOf(
            "CREATE INDEX IF NOT EXISTS `index_local_songs_title` ON `local_songs` (`title`)",
            "CREATE INDEX IF NOT EXISTS `index_local_songs_dateModified_fileSize` ON `local_songs` (`dateModified`, `fileSize`)",
            "CREATE INDEX IF NOT EXISTS `index_history_events_hourOfDay` ON `history_events` (`hourOfDay`)",
            "CREATE INDEX IF NOT EXISTS `index_history_events_songId_timestamp_duration` ON `history_events` (`songId`, `timestamp`, `duration`)",
            "CREATE INDEX IF NOT EXISTS `index_playlist_songs_playlistId_songId` ON `playlist_songs` (`playlistId`, `songId`)",
            "CREATE INDEX IF NOT EXISTS `index_playlists_createdAt` ON `playlists` (`createdAt`)",
            "CREATE INDEX IF NOT EXISTS `index_pending_scrobbles_attemptCount` ON `pending_scrobbles` (`attemptCount`)"
        )
        assertEquals(expectedIndexes, statements.drop(1).toSet())
        assertTrue(statements.none { it.contains("DROP") || it.contains("DELETE") })
    }

    @Test fun versionEightToNineAddsNullableHistoryMetadataWithoutReplacingRows() {
        val migration = MusicDatabase.MIGRATION_8_9
        assertEquals(8, migration.startVersion)
        assertEquals(9, migration.endVersion)
        val statements = captureMigration(migration::migrate)
        assertEquals(
            listOf(
                "ALTER TABLE `history_events` ADD COLUMN `albumId` TEXT",
                "ALTER TABLE `history_events` ADD COLUMN `albumName` TEXT",
                "ALTER TABLE `history_events` ADD COLUMN `artistId` TEXT"
            ),
            statements
        )
        assertTrue(statements.none { it.contains("DROP") || it.contains("DELETE") || it.contains("NOT NULL") })
    }
}
