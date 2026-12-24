package com.lumen.audio.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface LocalSongDao {
    @Query("SELECT * FROM local_songs ORDER BY title COLLATE NOCASE ASC")
    suspend fun getAll(): List<LocalSongEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(songs: List<LocalSongEntity>)

    @Query("DELETE FROM local_songs WHERE mediaStoreId IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("UPDATE local_songs SET title = :title, artist = :artist WHERE mediaStoreId = :mediaStoreId")
    suspend fun updateMetadata(mediaStoreId: Long, title: String, artist: String)

    @Query("DELETE FROM local_songs")
    suspend fun clearAll()

    @Transaction
    suspend fun applyDelta(upserts: List<LocalSongEntity>, removedIds: List<Long>) {
        if (removedIds.isNotEmpty()) {
            removedIds.chunked(SQLITE_BIND_CHUNK).forEach { chunk ->
                deleteByIds(chunk)
            }
        }
        if (upserts.isNotEmpty()) {
            upserts.chunked(SQLITE_BIND_CHUNK).forEach { chunk ->
                upsertAll(chunk)
            }
        }
    }

    companion object {
        private const val SQLITE_BIND_CHUNK = 500
    }
}
