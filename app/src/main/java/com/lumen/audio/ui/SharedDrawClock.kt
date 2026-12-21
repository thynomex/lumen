package com.lumen.audio.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private class DrawClock(private val scope: CoroutineScope) {
    val millis = mutableLongStateOf(0L)
    private var consumers = 0
    private var frames: Job? = null
    private var enabled = true

    fun acquire() {
        if (consumers++ != 0) return
        startIfNeeded()
    }

    private fun startIfNeeded() {
        if (!enabled || consumers == 0 || frames != null) return
        frames = scope.launch {
            var origin = 0L
            while (isActive) withFrameNanos { now ->
                if (origin == 0L) origin = now
                millis.longValue = (now - origin) / 1_000_000L
            }
        }
    }

    fun release() {
        consumers = (consumers - 1).coerceAtLeast(0)
        if (consumers == 0) {
            frames?.cancel()
            frames = null
        }
    }

    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (!enabled) {
            frames?.cancel()
            frames = null
        } else startIfNeeded()
    }

    fun releaseAll() {
        consumers = 0
        frames?.cancel()
        frames = null
    }
}

private val LocalDrawClock = staticCompositionLocalOf<DrawClock?> { null }

/** One frame callback for every attached shimmer/equalizer, stopped when there are none. */
@Composable
internal fun SharedDrawClock(content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState(initial = lifecycle.currentState)
    val clock = remember(scope) { DrawClock(scope) }
    androidx.compose.runtime.SideEffect {
        clock.setEnabled(lifecycleState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))
    }
    DisposableEffect(clock) {
        onDispose(clock::releaseAll)
    }
    CompositionLocalProvider(LocalDrawClock provides clock) {
        content()
    }
}

@Composable
internal fun rememberDrawTimeMillis(): () -> Long {
    val shared = LocalDrawClock.current
    val clock = if (shared != null) shared else {
        val scope = rememberCoroutineScope()
        remember(scope) { DrawClock(scope) }
    }
    DisposableEffect(clock) {
        clock.acquire()
        onDispose { clock.release() }
    }
    return remember(clock) { { clock.millis.longValue } }
}

internal fun trianglePulse(millis: Long, halfPeriodMillis: Long): Float {
    val phase = (millis.coerceAtLeast(0L) % (halfPeriodMillis * 2)).toFloat() / halfPeriodMillis
    return if (phase <= 1f) phase else 2f - phase
}
