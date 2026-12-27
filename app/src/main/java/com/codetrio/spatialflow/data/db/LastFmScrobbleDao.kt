package com.codetrio.spatialflow.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LastFmScrobbleDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertScrobble(scrobble: PendingScrobbleEntity): Long

    @Query("SELECT * FROM pending_scrobbles ORDER BY timestampSec ASC, id ASC")
    fun getPendingScrobblesFlow(): Flow<List<PendingScrobbleEntity>>

    @Query("SELECT * FROM pending_scrobbles ORDER BY timestampSec ASC, id ASC")
    suspend fun getPendingScrobblesList(): List<PendingScrobbleEntity>

    @Query("SELECT COUNT(*) FROM pending_scrobbles")
    fun getPendingCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM pending_scrobbles")
    suspend fun getPendingCount(): Int

    @Query("DELETE FROM pending_scrobbles WHERE id IN (:ids)")
    suspend fun deleteScrobbles(ids: List<Long>)

    @Query("DELETE FROM pending_scrobbles")
    suspend fun clearAll()
}
