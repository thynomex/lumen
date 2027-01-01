package com.codetrio.spatialflow.service

import com.codetrio.spatialflow.model.SongItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackReconnectTest {
    @Test fun reconnectResumesOnlyThePendingEntryOnceAndHonorsPauseOrNewSelection() {
        val song = SongItem(7L, "Track", "", 0, null, 0, 0, null)
        val reconnect = PlaybackReconnect()

        reconnect.waitFor(4, song, playWhenReady = false)
        assertFalse(reconnect.takeIfCurrent(4, song))
        reconnect.waitFor(4, song, playWhenReady = true)
        reconnect.cancel()
        assertFalse(reconnect.takeIfCurrent(4, song))
        reconnect.waitFor(4, song, playWhenReady = true)
        assertFalse(reconnect.takeIfCurrent(5, song))
        reconnect.waitFor(5, song, playWhenReady = true)
        assertFalse(reconnect.takeIfCurrent(5, song.copy()))
        assertFalse(reconnect.takeIfCurrent(5, song))

        reconnect.waitFor(6, song, playWhenReady = true)
        assertTrue(reconnect.takeIfCurrent(6, song))
        assertFalse(reconnect.takeIfCurrent(6, song))
    }
}
