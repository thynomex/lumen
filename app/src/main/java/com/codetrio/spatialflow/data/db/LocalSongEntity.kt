package com.codetrio.spatialflow.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "local_songs",
    indices = [
        Index(value = ["title"]),
        Index(value = ["dateModified", "fileSize"])
    ]
)
data class LocalSongEntity(
    @PrimaryKey val mediaStoreId: Long,
    val title: String,
    val artist: String,
    val albumId: Long,
    val albumName: String?,
    val path: String?,
    val duration: Long,
    val dateAdded: Long,
    val dateModified: Long,
    val fileSize: Long
)
