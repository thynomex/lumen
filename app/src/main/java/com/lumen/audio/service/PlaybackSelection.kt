package com.lumen.audio.service

import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.SongItem

/** Metadata owned by the service, including when a URI is opened without a bound view model. */
internal class PlaybackSelection {
    var song: SongItem? = null
        private set
    val mediaId get() = song?.id?.toString().orEmpty()
    val title get() = song?.title ?: "Lumen"
    val artist get() = ArtistCredit.display(song?.artist)

    fun select(next: SongItem?) {
        val previous = song?.takeIf { next?.sameTrackAs(it) == true }
        song = next?.withRecoveredMetadata(previous?.artist, previous?.artistId, previous?.title)
    }
}
