package com.lumen.audio.ui.theme

import android.app.Activity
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

        val finalScheme = if (darkTheme && amoledEnabled && !(albumArtThemeEnabled && dynamicAlbumColor != null)) {
            baseScheme.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceContainerLowest = Color.Black,
                surfaceContainerLow = Color(0xFF0E0E11),
                surfaceContainer = Color(0xFF141418),
                surfaceContainerHigh = Color(0xFF1A1A20),
                surfaceContainerHighest = Color(0xFF22222A)
            )
        } else {
            baseScheme
        }

        if (albumArtThemeEnabled && dynamicAlbumColor != null) {
            val seedColor = Color(dynamicAlbumColor)
            val hsl = FloatArray(3)
            androidx.core.graphics.ColorUtils.colorToHSL(seedColor.toArgb(), hsl)
            
            val isMonochrome = hsl[1] < 0.06f
            val baseHue = hsl[0]
            val baseSat = if (isMonochrome) 0f else hsl[1]
            
            // Saturation calculations that respect monochrome
            val primarySat = if (isMonochrome) 0f else baseSat.coerceAtLeast(0.5f)
            val primaryContainerSat = if (isMonochrome) 0f else baseSat.coerceAtLeast(0.4f)
            val secondarySat = if (isMonochrome) 0f else (baseSat * 0.5f).coerceIn(0.2f, 0.35f)
            val secondaryContainerSat = if (isMonochrome) 0f else (baseSat * 0.5f).coerceIn(0.15f, 0.30f)
            val tertiarySat = if (isMonochrome) 0f else (baseSat * 0.6f).coerceIn(0.3f, 0.5f)
            val tertiaryContainerSat = if (isMonochrome) 0f else (baseSat * 0.6f).coerceIn(0.25f, 0.45f)
            
            fun colorAt(h: Float, s: Float, l: Float): Color {
                return Color(
                    androidx.core.graphics.ColorUtils.HSLToColor(floatArrayOf(h, s, l))
                )
            }

            val finalDynamicScheme = if (darkTheme) {
                // Dark Theme Tones
                val bgSat = (baseSat * 0.15f).coerceAtMost(0.1f)
                
                finalScheme.copy(
                    background = colorAt(baseHue, bgSat, 0.04f),
                    onBackground = colorAt(baseHue, bgSat, 0.90f),
                    
                    surface = colorAt(baseHue, bgSat, 0.06f),
                    onSurface = colorAt(baseHue, bgSat, 0.90f),
                    
                    surfaceContainerLowest = colorAt(baseHue, bgSat, 0.02f),
                    surfaceContainerLow = colorAt(baseHue, bgSat, 0.08f),
                    surfaceContainer = colorAt(baseHue, bgSat, 0.12f),
                    surfaceContainerHigh = colorAt(baseHue, bgSat, 0.16f),
                    surfaceContainerHighest = colorAt(baseHue, bgSat, 0.22f),
                    
                    surfaceVariant = colorAt(baseHue, bgSat, 0.28f),
                    onSurfaceVariant = colorAt(baseHue, bgSat, 0.80f),
                    
                    primary = colorAt(baseHue, primarySat, 0.75f),
                    onPrimary = colorAt(baseHue, primarySat, 0.20f),
                    primaryContainer = colorAt(baseHue, primaryContainerSat, 0.25f),
                    onPrimaryContainer = colorAt(baseHue, primaryContainerSat, 0.90f),
                    
                    secondary = colorAt(baseHue, secondarySat, 0.70f),
                    onSecondary = colorAt(baseHue, secondarySat, 0.20f),
                    secondaryContainer = colorAt(baseHue, secondaryContainerSat, 0.20f),
                    onSecondaryContainer = colorAt(baseHue, secondaryContainerSat, 0.85f),
                    
                    tertiary = colorAt((baseHue + 60f) % 360f, tertiarySat, 0.70f),
                    onTertiary = colorAt((baseHue + 60f) % 360f, tertiarySat, 0.20f),
                    tertiaryContainer = colorAt((baseHue + 60f) % 360f, tertiaryContainerSat, 0.20f),
                    onTertiaryContainer = colorAt((baseHue + 60f) % 360f, tertiaryContainerSat, 0.85f),
                    
                    outline = colorAt(baseHue, bgSat, 0.60f),
                    outlineVariant = colorAt(baseHue, bgSat, 0.30f),
                    
                    error = colorAt(0f, 0.60f, 0.65f),
                    onError = colorAt(0f, 0.60f, 0.20f),
                    errorContainer = colorAt(0f, 0.60f, 0.25f),
                    onErrorContainer = colorAt(0f, 0.60f, 0.90f)
                )
            } else {
                // Light Theme Tones
                val bgSat = (baseSat * 0.15f).coerceAtMost(0.15f)
                
                finalScheme.copy(
                    background = colorAt(baseHue, bgSat, 0.98f),
                    onBackground = colorAt(baseHue, bgSat, 0.10f),
                    
                    surface = colorAt(baseHue, bgSat, 0.98f),
                    onSurface = colorAt(baseHue, bgSat, 0.10f),
                    
                    surfaceContainerLowest = colorAt(baseHue, bgSat, 1.0f),
                    surfaceContainerLow = colorAt(baseHue, bgSat, 0.96f),
                    surfaceContainer = colorAt(baseHue, bgSat, 0.94f),
                    surfaceContainerHigh = colorAt(baseHue, bgSat, 0.90f),
                    surfaceContainerHighest = colorAt(baseHue, bgSat, 0.86f),
                    
                    surfaceVariant = colorAt(baseHue, bgSat, 0.80f),
                    onSurfaceVariant = colorAt(baseHue, bgSat, 0.30f),
                    
                    primary = colorAt(baseHue, primarySat, 0.40f),
                    onPrimary = colorAt(baseHue, primarySat, 0.95f),
                    primaryContainer = colorAt(baseHue, primaryContainerSat, 0.85f),
                    onPrimaryContainer = colorAt(baseHue, primaryContainerSat, 0.10f),
                    
                    secondary = colorAt(baseHue, secondarySat, 0.45f),
                    onSecondary = colorAt(baseHue, secondarySat, 0.95f),
                    secondaryContainer = colorAt(baseHue, secondaryContainerSat, 0.85f),
                    onSecondaryContainer = colorAt(baseHue, secondaryContainerSat, 0.10f),
                    
                    tertiary = colorAt((baseHue + 60f) % 360f, tertiarySat, 0.45f),
                    onTertiary = colorAt((baseHue + 60f) % 360f, tertiarySat, 0.95f),
                    tertiaryContainer = colorAt((baseHue + 60f) % 360f, tertiaryContainerSat, 0.85f),
                    onTertiaryContainer = colorAt((baseHue + 60f) % 360f, tertiaryContainerSat, 0.10f),
                    
                    outline = colorAt(baseHue, bgSat, 0.50f),
                    outlineVariant = colorAt(baseHue, bgSat, 0.80f),
                    
                    error = colorAt(0f, 0.60f, 0.45f),
                    onError = colorAt(0f, 0.60f, 0.95f),
                    errorContainer = colorAt(0f, 0.60f, 0.85f),
                    onErrorContainer = colorAt(0f, 0.60f, 0.10f)
                )
            }
            
            // AMOLED black override for dynamic theme (keep card containers subtly elevated so cards never vanish)
            if (darkTheme && amoledEnabled) {
                val bgSat = (baseSat * 0.14f).coerceAtMost(0.08f)
                finalDynamicScheme.copy(
                    background = Color.Black,
                    surface = Color.Black,
                    surfaceContainerLowest = Color.Black,
                    surfaceContainerLow = colorAt(baseHue, bgSat, 0.06f),
                    surfaceContainer = colorAt(baseHue, bgSat, 0.09f),
                    surfaceContainerHigh = colorAt(baseHue, bgSat, 0.13f),
                    surfaceContainerHighest = colorAt(baseHue, bgSat, 0.18f)
                )
            } else {
                finalDynamicScheme
            }
        } else {
            finalScheme
        }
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
