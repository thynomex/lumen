package com.codetrio.spatialflow.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "pending_scrobbles",
    indices = [
        Index(value = ["timestampSec"], name = "index_pending_scrobbles_timestampSec"),
        Index(value = ["attemptCount"])
    ]
)
data class PendingScrobbleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val artist: String,
    val track: String,
    val album: String = "",
    val albumArtist: String = "",
    val durationSec: Long = 0,
    val timestampSec: Long,
    val attemptCount: Int = 0,
    val lastAttemptMs: Long = 0,
    val lastError: String? = null
)
