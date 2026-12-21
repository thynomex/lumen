package com.lumen.audio.ui.canvas

/** Separates background lookup from foreground video rendering. */
internal object CanvasResolutionPolicy {
    fun shouldResolve(enabled: Boolean, offline: Boolean, dataSaver: Boolean, quality: String): Boolean =
        enabled && (offline || (!dataSaver && quality != "Data Saver"))

    fun shouldRender(expanded: Boolean, playing: Boolean, foreground: Boolean): Boolean =
        expanded && playing && foreground
}
