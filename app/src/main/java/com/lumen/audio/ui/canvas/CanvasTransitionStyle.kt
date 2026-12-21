package com.lumen.audio.ui.canvas

import android.content.SharedPreferences
import kotlin.math.abs

enum class CanvasTransitionStyle(val displayName: String) {
    CROSSFADE("Crossfade"), SHUFFLE("Shuffle"), PUSH("Push"), FLIP("Flip"), SLIDE("Slide");

    fun persist(preferences: SharedPreferences) {
        preferences.edit().putString(PREFERENCE_KEY, name).apply()
    }

    companion object {
        const val PREFERENCE_KEY = "canvas_transition_style"
        fun fromPreference(value: String?): CanvasTransitionStyle = entries.firstOrNull { it.name.equals(value, true) } ?: CROSSFADE
        fun fromSettings(current: Any?, legacy: Any?): CanvasTransitionStyle =
            if (current == null && legacy == null) SHUFFLE
            else fromPreference(current as? String ?: legacy as? String)

        fun load(preferences: SharedPreferences): CanvasTransitionStyle = try {
            preferences.all.let { fromSettings(it[PREFERENCE_KEY], it["artwork_transition"]) }
        } catch (_: ClassCastException) { CROSSFADE }
    }
}

internal object CanvasTransition {
    fun progress(value: Float): Float = if (value.isFinite()) value.coerceIn(0f, 1f) else 1f
    fun alpha(style: CanvasTransitionStyle, progress: Float, incoming: Boolean): Float {
        val position = progress(progress)
        return if (style == CanvasTransitionStyle.FLIP) {
            if (incoming) if (position >= 0.5f) 1f else 0f else if (position < 0.5f) 1f else 0f
        } else if (incoming) position else 1f - position
    }
    fun translation(style: CanvasTransitionStyle, progress: Float, incoming: Boolean): Float {
        val position = progress(progress)
        val distance = if (incoming) 1f - position else -position
        return when (style) {
            CanvasTransitionStyle.PUSH -> distance
            CanvasTransitionStyle.SLIDE -> distance * 0.8f
            CanvasTransitionStyle.SHUFFLE -> distance * 0.14f
            else -> 0f
        }
    }
    fun rotation(style: CanvasTransitionStyle, progress: Float, incoming: Boolean): Float {
        val distance = if (incoming) 1f - progress(progress) else -progress(progress)
        return when (style) {
            CanvasTransitionStyle.FLIP -> distance * 180f
            CanvasTransitionStyle.SHUFFLE -> distance * 7f
            else -> 0f
        }
    }
    fun scale(style: CanvasTransitionStyle, progress: Float): Float =
        if (style == CanvasTransitionStyle.SHUFFLE) 1f - 0.08f * (1f - abs(progress(progress) * 2f - 1f)) else 1f
    fun shouldAnimate(visible: Boolean, playing: Boolean, foreground: Boolean): Boolean = visible && playing && foreground
}
