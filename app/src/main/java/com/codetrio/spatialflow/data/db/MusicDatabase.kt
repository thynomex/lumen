package com.codetrio.spatialflow.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// Lumen 1.x shipped schema 9. Preserve the existing database identity, including the
// local index cache, even though the upstream media scanner does not consume that table.
@Database(
    entities = [
        PlaylistEntity::class,
        PlaylistSongEntity::class,
        HistoryEventEntity::class,
        PendingScrobbleEntity::class,
        LocalSongEntity::class
    ],
    version = 9,
    exportSchema = false
)
abstract class MusicDatabase : RoomDatabase() {

    abstract fun playlistDao(): PlaylistDao
    abstract fun lastFmScrobbleDao(): LastFmScrobbleDao

    companion object {
        @Volatile
        private var INSTANCE: MusicDatabase? = null

        fun getDatabase(context: Context): MusicDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = open(context, "spatialflow_music_database")
                INSTANCE = instance
                instance
            }
        }

        internal fun open(context: Context, name: String): MusicDatabase =
                Room.databaseBuilder(
                    context.applicationContext,
                    MusicDatabase::class.java,
                    name
                )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        db.execSQL("PRAGMA synchronous = NORMAL")
                    }
                })
                .addMigrations(
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    mergeReleaseSchema(5),
                    mergeReleaseSchema(6),
                    MIGRATION_7_8,
                    MIGRATION_8_9
                )
                .build()

        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlist_songs ADD COLUMN lufs REAL DEFAULT NULL")
            }
        }
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                PlaybackDatabaseIndexes.statements.forEach(db::execSQL)
            }
        }
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                createPendingQueue(db)
            }
        }
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_songs` (
                        `mediaStoreId` INTEGER NOT NULL,
                        `title` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        `albumId` INTEGER NOT NULL,
                        `albumName` TEXT,
                        `path` TEXT,
                        `duration` INTEGER NOT NULL,
                        `dateAdded` INTEGER NOT NULL,
                        `dateModified` INTEGER NOT NULL,
                        `fileSize` INTEGER NOT NULL,
                        PRIMARY KEY(`mediaStoreId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_songs_title` ON `local_songs` (`title`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_songs_dateModified_fileSize` ON `local_songs` (`dateModified`, `fileSize`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_history_events_hourOfDay` ON `history_events` (`hourOfDay`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_history_events_songId_timestamp_duration` ON `history_events` (`songId`, `timestamp`, `duration`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_songs_playlistId_songId` ON `playlist_songs` (`playlistId`, `songId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlists_createdAt` ON `playlists` (`createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_scrobbles_attemptCount` ON `pending_scrobbles` (`attemptCount`)")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `history_events` ADD COLUMN `albumId` TEXT")
                db.execSQL("ALTER TABLE `history_events` ADD COLUMN `albumName` TEXT")
                db.execSQL("ALTER TABLE `history_events` ADD COLUMN `artistId` TEXT")
            }
        }

        private fun createPendingQueue(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS pending_scrobbles (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, artist TEXT NOT NULL, track TEXT NOT NULL, album TEXT NOT NULL, albumArtist TEXT NOT NULL, durationSec INTEGER NOT NULL, timestampSec INTEGER NOT NULL, attemptCount INTEGER NOT NULL, lastAttemptMs INTEGER NOT NULL, lastError TEXT)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_pending_scrobbles_timestampSec ON pending_scrobbles (timestampSec)")
        }

        // Version 5 exists in two lineages. The distributed v6 database also needs an
        // upgrade so Room can validate this branch's queue schema and playlist indexes.
        internal fun mergeReleaseSchema(from: Int) = object : Migration(from, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("playlist_songs", "history_events")) {
                    val hasExplicit = db.query("PRAGMA table_info($table)").use { cursor ->
                        val name = cursor.getColumnIndexOrThrow("name")
                        var found = false
                        while (cursor.moveToNext()) if (cursor.getString(name) == "isExplicit") found = true
                        found
                    }
                    if (!hasExplicit) db.execSQL("ALTER TABLE $table ADD COLUMN isExplicit INTEGER NOT NULL DEFAULT 0")
                }
                PlaybackDatabaseIndexes.statements.forEach(db::execSQL)
                createPendingQueue(db)
                val hasReleaseQueue = db.query("SELECT 1 FROM sqlite_master WHERE type='table' AND name='lastfm_scrobbles'").use { it.moveToFirst() }
                if (hasReleaseQueue) {
                    db.execSQL("""
                        INSERT INTO pending_scrobbles (artist, track, album, albumArtist, durationSec, timestampSec, attemptCount, lastAttemptMs, lastError)
                        SELECT artist, title, COALESCE(album, ''), '', durationSec, timestampSec, 0, 0, NULL
                        FROM lastfm_scrobbles ORDER BY timestampSec, id
                    """.trimIndent())
                    db.execSQL("DROP TABLE lastfm_scrobbles")
                }
            }
        }
    }
}

internal object PlaybackDatabaseIndexes {
    val statements = listOf(
        "CREATE INDEX IF NOT EXISTS index_playlist_songs_playlistId_position_addedAt ON playlist_songs (playlistId, position, addedAt)",
        "CREATE INDEX IF NOT EXISTS index_playlist_songs_songId ON playlist_songs (songId)",
        "CREATE INDEX IF NOT EXISTS index_history_events_timestamp ON history_events (timestamp)",
        "CREATE INDEX IF NOT EXISTS index_history_events_songId ON history_events (songId)",
        "CREATE INDEX IF NOT EXISTS index_history_events_artist ON history_events (artist)"
    )
}
