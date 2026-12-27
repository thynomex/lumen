package com.codetrio.spatialflow.data.db

import com.codetrio.spatialflow.data.lastfm.ScrobbleItem

fun PendingScrobbleEntity.toScrobbleItem(): ScrobbleItem = ScrobbleItem(
    artist = this.artist,
    title = this.track,
    album = this.album.ifBlank { null },
    durationSec = this.durationSec,
    timestampSec = this.timestampSec
)

fun ScrobbleItem.toEntity(): PendingScrobbleEntity = PendingScrobbleEntity(
    artist = this.artist,
    track = this.title,
    album = this.album.orEmpty(),
    durationSec = this.durationSec,
    timestampSec = this.timestampSec
)
