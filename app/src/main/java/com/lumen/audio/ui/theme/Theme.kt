package com.lumen.audio.ui.theme

import android.app.Activity
import com.google.android.material.color.utilities.MaterialDynamicColors
import androidx.compose.material3.ColorScheme
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.SchemeContent
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat.getInsetsController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lumen.audio.ui.SharedDrawClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.WeakHashMap

private class AppSettingsStateStore(private val preferences: SharedPreferences) {
    private data class EntryKey(val key: String, val defaultValue: Any?)
    private val entries = mutableMapOf<EntryKey, MutableStateFlow<Any?>>()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { changedPreferences, changedKey ->
        synchronized(entries) {
            if (changedKey == null) {
                entries.forEach { (entryKey, flow) -> flow.value = changedPreferences.readValue(entryKey.key, entryKey.defaultValue) }
            } else {
                entries.forEach { (entryKey, flow) ->
                    if (entryKey.key == changedKey) {
                        flow.value = changedPreferences.readValue(changedKey, entryKey.defaultValue)
                    }
                }
            }
        }
    }

    init { preferences.registerOnSharedPreferenceChangeListener(listener) }

    @Suppress("UNCHECKED_CAST")
    fun <T> state(key: String, defaultValue: T): StateFlow<T> = synchronized(entries) {
        val entryKey = EntryKey(key, defaultValue)
        val flow = entries.getOrPut(entryKey) {
            MutableStateFlow(preferences.readValue(key, defaultValue))
        }
        flow.value = preferences.readValue(key, defaultValue)
        flow as StateFlow<T>
    }
}

private val settingsStores = WeakHashMap<SharedPreferences, AppSettingsStateStore>()

private fun SharedPreferences.appSettingsStateStore(): AppSettingsStateStore = synchronized(settingsStores) {
    settingsStores.getOrPut(this) { AppSettingsStateStore(this) }
}

private fun SharedPreferences.readValue(key: String, defaultValue: Any?): Any? = when (defaultValue) {
    is Boolean -> getBoolean(key, defaultValue)
    is String -> getString(key, defaultValue)
    is Float -> getFloat(key, defaultValue)
    is Int -> getInt(key, defaultValue)
    is Long -> getLong(key, defaultValue)
    else -> defaultValue
}

@Composable
fun <T> SharedPreferences.observeKey(key: String, defaultValue: T): State<T> {
    val flow = remember(this, key, defaultValue) { appSettingsStateStore().state(key, defaultValue) }
    return flow.collectAsStateWithLifecycle()
}

/**
 * Lumen's root composable theme.
 *
 * @param darkTheme       Whether to use dark mode colors.
 * @param content         The composable content.
 */
@Suppress("DEPRECATION")
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LumenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicAlbumColor: Int? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences("AppSettings", android.content.Context.MODE_PRIVATE)
    }
    val amoledEnabled by prefs.observeKey("amoled_black", false)
    val albumArtThemeEnabled by prefs.observeKey("dynamic_album_theme", true)
    val appFontKey by prefs.observeKey(FontManager.KEY_APP_FONT, "google_sans_flex")
    val appTypography = remember(context, appFontKey) {
        runCatching { FontManager.getAppTypography(context, appFontKey) }.getOrDefault(Typography)
    }

    val themeAlbumColor = dynamicAlbumColor.takeIf { albumArtThemeEnabled }
    val colorScheme = remember(context, darkTheme, amoledEnabled, themeAlbumColor) {
        val baseScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (darkTheme) dynamicDarkColorScheme(context)
            else dynamicLightColorScheme(context)
        } else {
            if (darkTheme) darkColorScheme(
                primary = Primary,
                onPrimary = OnPrimary,
                primaryContainer = PrimaryContainer,
                onPrimaryContainer = OnPrimaryContainer,
                background = Surface,
                onBackground = OnSurface,
                surface = Surface,
                onSurface = OnSurface,
                surfaceVariant = SurfaceVariant,
                onSurfaceVariant = OnSurfaceVariant
            )
            else lightColorScheme()
        }

        val palette = themeAlbumColor?.let { expressiveSchemeFromSeed(it, darkTheme) } ?: baseScheme
        if (darkTheme && amoledEnabled) palette.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceContainerLowest = Color.Black
        ) else palette
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(darkTheme) {
            val activity = view.context.findActivity()
            activity?.window?.let { window ->
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
            }
        }
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        typography = appTypography,
        motionScheme = MotionScheme.expressive(),
        content = { SharedDrawClock(content) }
    )
}



internal tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

// Adapted for Lumen from SpatialFlow 1.8.4, ui/theme/Theme.kt (Apache License 2.0).
// Material 1.14 marks the HCT utilities library-only. Keep that dependency in this adapter.
// The seed and the Compose result are the only types exposed to callers.
@android.annotation.SuppressLint("RestrictedApi")
internal fun expressiveSchemeFromSeed(seedArgb: Int, darkTheme: Boolean): ColorScheme {
    // SchemeContent preserves the exact album hue and keeps B&W covers neutral monochrome
    // (SchemeExpressive rotates primary +240° away from the artwork and tints gray yellow).
    val seed = Hct.fromInt(seedArgb)
    val scheme = if (seed.chroma < 5.0) com.google.android.material.color.utilities.SchemeMonochrome(seed, darkTheme, 0.0)
        else SchemeContent(seed, darkTheme, 0.0)
    val c = MaterialDynamicColors()
    return ColorScheme(
        primary = Color(c.primary().getArgb(scheme)),
        onPrimary = Color(c.onPrimary().getArgb(scheme)),
        primaryContainer = Color(c.primaryContainer().getArgb(scheme)),
        onPrimaryContainer = Color(c.onPrimaryContainer().getArgb(scheme)),
        inversePrimary = Color(c.inversePrimary().getArgb(scheme)),
        secondary = Color(c.secondary().getArgb(scheme)),
        onSecondary = Color(c.onSecondary().getArgb(scheme)),
        secondaryContainer = Color(c.secondaryContainer().getArgb(scheme)),
        onSecondaryContainer = Color(c.onSecondaryContainer().getArgb(scheme)),
        tertiary = Color(c.tertiary().getArgb(scheme)),
        onTertiary = Color(c.onTertiary().getArgb(scheme)),
        tertiaryContainer = Color(c.tertiaryContainer().getArgb(scheme)),
        onTertiaryContainer = Color(c.onTertiaryContainer().getArgb(scheme)),
        background = Color(c.background().getArgb(scheme)),
        onBackground = Color(c.onBackground().getArgb(scheme)),
        surface = Color(c.surface().getArgb(scheme)),
        onSurface = Color(c.onSurface().getArgb(scheme)),
        surfaceVariant = Color(c.surfaceVariant().getArgb(scheme)),
        onSurfaceVariant = Color(c.onSurfaceVariant().getArgb(scheme)),
        surfaceTint = Color(c.surfaceTint().getArgb(scheme)),
        inverseSurface = Color(c.inverseSurface().getArgb(scheme)),
        inverseOnSurface = Color(c.inverseOnSurface().getArgb(scheme)),
        error = Color(c.error().getArgb(scheme)),
        onError = Color(c.onError().getArgb(scheme)),
        errorContainer = Color(c.errorContainer().getArgb(scheme)),
        onErrorContainer = Color(c.onErrorContainer().getArgb(scheme)),
        outline = Color(c.outline().getArgb(scheme)),
        outlineVariant = Color(c.outlineVariant().getArgb(scheme)),
        scrim = Color(c.scrim().getArgb(scheme)),
        surfaceBright = Color(c.surfaceBright().getArgb(scheme)),
        surfaceDim = Color(c.surfaceDim().getArgb(scheme)),
        surfaceContainer = Color(c.surfaceContainer().getArgb(scheme)),
        surfaceContainerLowest = Color(c.surfaceContainerLowest().getArgb(scheme)),
        surfaceContainerLow = Color(c.surfaceContainerLow().getArgb(scheme)),
        surfaceContainerHigh = Color(c.surfaceContainerHigh().getArgb(scheme)),
        surfaceContainerHighest = Color(c.surfaceContainerHighest().getArgb(scheme)),
    )
}
