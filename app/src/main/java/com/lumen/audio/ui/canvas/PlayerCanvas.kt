package com.lumen.audio.ui.canvas

import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.theme.observeKey

internal class PlayerCanvas(val url: String, val cacheOnly: Boolean = false) {
}

internal val LocalPlayerCanvas = staticCompositionLocalOf<PlayerCanvas?> { null }

@Composable
internal fun ProvidePlayerCanvas(song: SongItem?, active: Boolean, playing: Boolean = active, content: @Composable () -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val prefs = remember(app) { app.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    val enabled by prefs.observeKey("show_animated_art", true)
    val offline by prefs.observeKey("offline_only_mode", false)
    val dataSaver by prefs.observeKey("data_saver", false)
    val order by prefs.observeKey("canvas_provider_order", "spotify,apple_music")
    val quality by prefs.observeKey("audio_quality", "High")
    val foreground = rememberCanvasForeground()
    val mayResolve = CanvasResolutionPolicy.shouldResolve(enabled, offline, dataSaver, quality)
    val renderCanvas = CanvasResolutionPolicy.shouldRender(active, playing, foreground)
    val resolver = remember(app) { TrackCanvasResolver(app) }
    var canvas by remember(song?.videoId, song?.id, song?.title, song?.artist, song?.albumName, order, mayResolve, offline) {
        mutableStateOf<PlayerCanvas?>(null)
    }
    LaunchedEffect(song?.videoId, song?.id, song?.title, song?.artist, song?.albumName, order, mayResolve, offline) {
        if (mayResolve && song != null) canvas = resolver.resolve(song, order, offline)?.let { PlayerCanvas(it, offline) }
    }
    // Keep canvas media fully gated by the visible, playing player. Resolving a URL
    // remains independent, but hidden/collapsed sheets must not warm a decoder or
    // fetch a multi-megabyte video in the background.
    CompositionLocalProvider(LocalPlayerCanvas provides canvas.takeIf { renderCanvas }, content = content)
}
