package com.lumen.audio.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [PlaylistEntity::class, PlaylistSongEntity::class, HistoryEventEntity::class, PendingScrobbleEntity::class], version = 7, exportSchema = false)
abstract class MusicDatabase : RoomDatabase() {

    abstract fun playlistDao(): PlaylistDao
    abstract fun pendingScrobbleDao(): PendingScrobbleDao

    companion object {
        @Volatile
        private var INSTANCE: MusicDatabase? = null

        fun getDatabase(context: Context): MusicDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    MusicDatabase::class.java,
                    "spatialflow_music_database"
                )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        db.execSQL("PRAGMA synchronous = NORMAL")
                    }
                })
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, mergeReleaseSchema(5), mergeReleaseSchema(6))
                .build()
                INSTANCE = instance
                instance
            }
        }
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
