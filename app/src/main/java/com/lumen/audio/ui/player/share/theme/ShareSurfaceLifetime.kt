package com.lumen.audio.ui.player.share.theme

/** Main thread only. Reject delayed GL attach callbacks after detach or disposal. */
internal class ShareSurfaceLifetime {
    private var generation = 0L
    private var open = false
    private var closed = false

    fun begin(): Long? {
        if (closed) return null
        open = true
        return ++generation
    }

    fun accepts(token: Long): Boolean = open && !closed && token == generation

    fun detach(stopProducer: () -> Unit) {
        if (!open) return
        open = false
        stopProducer()
    }

    fun close(stopProducer: () -> Unit) {
        closed = true
        detach(stopProducer)
    }
}
