package com.lumen.audio.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.lumen.audio.model.SongItem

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
) {
    fun toSongItem(): SongItem = SongItem(
        id = mediaStoreId,
        title = title,
        artist = artist,
        albumId = albumId,
        path = path,
        duration = duration,
        dateAdded = dateAdded,
        data = path
    ).apply {
        artworkVersion = 31L * dateModified + fileSize
        albumName = this@LocalSongEntity.albumName
    }
}
