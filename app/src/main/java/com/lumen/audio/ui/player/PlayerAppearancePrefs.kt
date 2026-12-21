package com.lumen.audio.ui.player

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.lumen.audio.ui.canvas.CanvasTransitionStyle
import kotlin.math.abs

enum class NowPlayingBackgroundStyle {
    SOLID, ADAPTIVE_GRADIENT, BLURRED_ARTWORK, CANVAS, FLUID;

    fun toPreference(): String = name
    fun persist(preferences: SharedPreferences) {
        preferences.edit().putString(PREFERENCE_KEY, toPreference()).apply()
    }

    companion object {
        const val PREFERENCE_KEY = "now_playing_background_v2"
        fun fromPreference(value: String?): NowPlayingBackgroundStyle = when (value) {
            "Blurred" -> BLURRED_ARTWORK
            "Fluid", "fluid" -> FLUID
            "Static", "static" -> SOLID
            else -> entries.firstOrNull { it.name == value } ?: CANVAS
        }
        fun load(preferences: SharedPreferences): NowPlayingBackgroundStyle =
            fromPreference(preferences.all[PREFERENCE_KEY] as? String)
    }
}

enum class SeekbarStyle {
    WAVY, EXPRESSIVE, CLASSIC, MINIMAL, APPLE;

    fun toPreference(): String = name
    fun persist(preferences: SharedPreferences) {
        preferences.edit().putString(PREFERENCE_KEY, toPreference()).apply()
    }

    companion object {
        const val PREFERENCE_KEY = "seekbar_style"
        fun fromPreference(value: String?): SeekbarStyle = when (value) {
            null, "apple", "apple_music" -> APPLE
            "classic", "line" -> CLASSIC
            "liquid", "spatialwave" -> EXPRESSIVE
            else -> entries.firstOrNull { it.name == value } ?: WAVY
        }
        fun load(preferences: SharedPreferences): SeekbarStyle =
            fromPreference(preferences.all[PREFERENCE_KEY] as? String)
    }
}

enum class MiniPlayerTheme {
    STANDARD, GLASS, DYNAMIC, MINIMAL;

    fun toPreference(): String = name
    fun persist(preferences: SharedPreferences) {
        preferences.edit().putString(PREFERENCE_KEY, toPreference()).apply()
    }

    companion object {
        const val PREFERENCE_KEY = "mini_player_theme"
        fun fromPreference(value: String?): MiniPlayerTheme = when (value) {
            "static", "solid", "none" -> STANDARD
            "liquid", "blur" -> GLASS
            else -> entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: DYNAMIC
        }
        fun load(preferences: SharedPreferences): MiniPlayerTheme =
            fromPreference(preferences.all[PREFERENCE_KEY] as? String)
    }
}

enum class PlayerThemeStyle {
    STANDARD, GLASS, MINIMAL;

    fun toPreference(): String = name
    fun persist(preferences: SharedPreferences) {
        preferences.edit().putString(PREFERENCE_KEY, toPreference()).apply()
    }

    companion object {
        const val PREFERENCE_KEY = "player_theme"
        fun fromPreference(value: String?): PlayerThemeStyle = entries.firstOrNull { it.name == value } ?: STANDARD
        fun load(preferences: SharedPreferences): PlayerThemeStyle =
            fromPreference(preferences.all[PREFERENCE_KEY] as? String)
    }
}

@Immutable
data class PlayerAppearanceState(
    val backgroundStyle: NowPlayingBackgroundStyle = NowPlayingBackgroundStyle.CANVAS,
    val seekbarStyle: SeekbarStyle = SeekbarStyle.APPLE,
    val miniPlayerTheme: MiniPlayerTheme = MiniPlayerTheme.DYNAMIC,
    val playerTheme: PlayerThemeStyle = PlayerThemeStyle.STANDARD,
    val swipeToSkipEnabled: Boolean = true,
    val artworkSwipeGesturesEnabled: Boolean = true,
    val allInOneLiquidGlass: Boolean = false,
    val expressiveShapeMorph: Boolean = true,
    val forceHighRefreshRate: Boolean = false,
    val canvasTransitionStyle: CanvasTransitionStyle = CanvasTransitionStyle.SHUFFLE
) {
    val useGlassPlayer: Boolean get() = allInOneLiquidGlass || playerTheme == PlayerThemeStyle.GLASS
    val useGlassMiniPlayer: Boolean get() = allInOneLiquidGlass || miniPlayerTheme == MiniPlayerTheme.GLASS
}

object PlayerAppearancePrefs {
    fun legacyGlassQuality(value: String?): String = when (value) {
        "static", "solid", "none" -> "off"
        "liquid" -> "liquid"
        else -> "balanced"
    }

    const val PREFERENCES_NAME = "AppSettings"
    const val SWIPE_TO_SKIP = "swipe_to_skip"
    const val ARTWORK_SWIPE_GESTURES = "artwork_swipe_gestures"
    const val ALL_IN_ONE_LIQUID_GLASS = "all_in_one_liquid_glass"
    const val EXPRESSIVE_SHAPE_MORPH = "expressive_shape_morph"
    const val FORCE_HIGH_REFRESH_RATE = "force_high_refresh_rate"

    /** Pure decoder accepts strings and booleans without depending on Android preference stubs. */
    fun fromValues(read: (String) -> Any?): PlayerAppearanceState = PlayerAppearanceState(
        backgroundStyle = NowPlayingBackgroundStyle.fromPreference(read(NowPlayingBackgroundStyle.PREFERENCE_KEY) as? String
            ?: (read(PlayerThemeStyle.PREFERENCE_KEY) as? String)?.takeIf { it == "fluid" || it == "static" }),
        seekbarStyle = SeekbarStyle.fromPreference(read(SeekbarStyle.PREFERENCE_KEY) as? String),
        miniPlayerTheme = MiniPlayerTheme.fromPreference(read(MiniPlayerTheme.PREFERENCE_KEY) as? String),
        playerTheme = PlayerThemeStyle.fromPreference(read(PlayerThemeStyle.PREFERENCE_KEY) as? String),
        swipeToSkipEnabled = booleanValue(read(SWIPE_TO_SKIP), true),
        artworkSwipeGesturesEnabled = booleanValue(read(ARTWORK_SWIPE_GESTURES), true),
        allInOneLiquidGlass = booleanValue(read(ALL_IN_ONE_LIQUID_GLASS), false),
        expressiveShapeMorph = booleanValue(read(EXPRESSIVE_SHAPE_MORPH), true),
        forceHighRefreshRate = booleanValue(read(FORCE_HIGH_REFRESH_RATE), false),
        canvasTransitionStyle = CanvasTransitionStyle.fromSettings(
            read(CanvasTransitionStyle.PREFERENCE_KEY), read("artwork_transition"))
    )

    private fun booleanValue(value: Any?, default: Boolean): Boolean = when (value) {
        is Boolean -> value
        is String -> value.toBooleanStrictOrNull() ?: default
        else -> default
    }

    fun load(preferences: SharedPreferences): PlayerAppearanceState {
        val snapshot = preferences.all
        return fromValues { snapshot[it] }
    }
}

@Composable
fun rememberPlayerAppearanceState(context: Context): PlayerAppearanceState {
    val preferences = remember(context.applicationContext) {
        context.applicationContext.getSharedPreferences(PlayerAppearancePrefs.PREFERENCES_NAME, Context.MODE_PRIVATE)
    }
    var state by remember(preferences) { mutableStateOf(PlayerAppearancePrefs.load(preferences)) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            state = PlayerAppearancePrefs.load(preferences)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        // Close the read/subscribe gap, including a Settings update during first composition.
        state = PlayerAppearancePrefs.load(preferences)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}

internal enum class MiniPlayerSwipeAction { NONE, NEXT, PREVIOUS }

internal object MiniPlayerSwipe {
    const val THRESHOLD_DP = 80f

    fun action(offsetPx: Float, density: Float): MiniPlayerSwipeAction {
        if (!offsetPx.isFinite() || !density.isFinite() || density <= 0f) return MiniPlayerSwipeAction.NONE
        val threshold = THRESHOLD_DP * density
        return when {
            offsetPx <= -threshold -> MiniPlayerSwipeAction.NEXT
            offsetPx >= threshold -> MiniPlayerSwipeAction.PREVIOUS
            else -> MiniPlayerSwipeAction.NONE
        }
    }
}

/** Scalar helpers avoid allocating a transform object on each graphics-layer update. */
internal object ArtworkPageTransition {
    fun offset(currentPage: Int, page: Int, fraction: Float): Float =
        if (fraction.isFinite()) (currentPage - page).toFloat() + fraction else 0f

    private fun distance(offset: Float): Float = if (offset.isFinite()) abs(offset).coerceIn(0f, 1f) else 1f

    fun alpha(style: CanvasTransitionStyle, offset: Float): Float = when (style) {
        CanvasTransitionStyle.CROSSFADE, CanvasTransitionStyle.SHUFFLE -> 1f - distance(offset)
        CanvasTransitionStyle.FLIP -> if (distance(offset) < 0.5f) 1f else 0f
        CanvasTransitionStyle.SLIDE -> 1f - 0.45f * distance(offset)
        CanvasTransitionStyle.PUSH -> 1f
    }

    // Counteract the pager's built-in slide except for PUSH.
    fun translation(style: CanvasTransitionStyle, offset: Float): Float {
        val safe = if (offset.isFinite()) offset else 0f
        return when (style) {
            CanvasTransitionStyle.PUSH -> 0f
            CanvasTransitionStyle.SLIDE -> safe * 0.20f
            CanvasTransitionStyle.SHUFFLE -> safe * 0.86f
            else -> safe
        }
    }

    fun rotation(style: CanvasTransitionStyle, offset: Float): Float {
        val safe = if (offset.isFinite()) offset.coerceIn(-1f, 1f) else 0f
        return when (style) {
            CanvasTransitionStyle.FLIP -> -safe * 180f
            CanvasTransitionStyle.SLIDE -> -safe * 20f
            CanvasTransitionStyle.SHUFFLE -> -safe * 7f
            else -> 0f
        }
    }

    fun scale(style: CanvasTransitionStyle, offset: Float): Float = when (style) {
        CanvasTransitionStyle.SHUFFLE -> 1f - 0.08f * distance(offset)
        CanvasTransitionStyle.SLIDE -> 1f - 0.28f * distance(offset)
        else -> 1f
    }
}
