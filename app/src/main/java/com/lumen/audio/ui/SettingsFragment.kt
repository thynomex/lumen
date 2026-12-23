@file:Suppress("DEPRECATION")
@file:OptIn(
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalMaterial3Api::class
)

package com.lumen.audio.ui

import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.OutlinedButton
import com.lumen.audio.ui.theme.observeKey
import com.lumen.audio.service.sponsorblock.SponsorCategory
import com.lumen.audio.util.tvFocusHighlight
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.lumen.audio.BuildConfig
import com.lumen.audio.MainActivity
import com.lumen.audio.R
import com.lumen.audio.service.automix.CrossfadePolicy
import com.lumen.audio.ui.player.SleepTimerBottomSheet
import com.lumen.audio.update.UpdateManager
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLEncoder
import java.text.DecimalFormat
import kotlin.math.log10
import kotlin.math.pow

private val SmoothSpring = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow
)

// ═══════════════════════════════════════════════════════════════════════════════
// SETTINGS VIEW MODEL
// ═══════════════════════════════════════════════════════════════════════════════

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    @SuppressLint("StaticFieldLeak")
    private val context: Context = application.applicationContext
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val sliderPreferences = DebouncedPreferenceWrites(viewModelScope) { values ->
        prefs.edit {
            values.forEach { (key, value) ->
                when (value) {
                    is Float -> putFloat(key, value)
                    is Int -> putInt(key, value)
                }
            }
        }
    }

    override fun onCleared() {
        sliderPreferences.flush()
        super.onCleared()
    }

    // ── Dark Mode ────────────────────────────────────────────────────────────
    private val _darkMode = MutableStateFlow(
        prefs.getString("theme_mode", "system").let {
            if (it == "system") prefs.getBoolean(KEY_DARK_MODE, true) else it == "dark"
        }
    )
    val darkMode: StateFlow<Boolean> = _darkMode.asStateFlow()

    fun setDarkMode(enabled: Boolean) {
        _darkMode.value = enabled
        prefs.edit {putBoolean(KEY_DARK_MODE, enabled)}
        prefs.edit {putString("theme_mode", if (enabled) "dark" else "light")}
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
            if (enabled) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
        )
    }

    // ── YouTube Music Cookies ──────────────────────────────────────────────────
    private val _ytCookies = MutableStateFlow(prefs.getString("yt_cookies", null))
    val ytCookies: StateFlow<String?> = _ytCookies.asStateFlow()

    fun setYtCookies(cookies: String?) {
        _ytCookies.value = cookies
        if (cookies != null) {
            com.lumen.audio.data.innertube.AccountManager.saveLoginState(context, cookies)
        } else {
            com.lumen.audio.data.innertube.AccountManager.logout(context)
        }
    }

    // ── Haptics ──────────────────────────────────────────────────────────────
    private val _vibrationStrength =
        MutableStateFlow(prefs.getFloat(KEY_VIBRATION_STRENGTH, 80f))
    val vibrationStrength: StateFlow<Float> = _vibrationStrength.asStateFlow()

    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    val hasHaptics: Boolean = vibrator?.hasVibrator() == true

    fun setVibrationStrength(strength: Float) {
        _vibrationStrength.value = strength
        sliderPreferences.set(KEY_VIBRATION_STRENGTH, strength)
        if (strength > 0 && hasHaptics && vibrator != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val amplitude = (strength / 100f * 255).toInt().coerceIn(1, 255)
                vibrator.vibrate(VibrationEffect.createOneShot(50, amplitude))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(50)
            }
        }
    }

    // ── Crossfade ────────────────────────────────────────────────────────────
    private val _autoMixEnabled = MutableStateFlow(prefs.getBoolean(KEY_AUTOMIX_ENABLED, false))
    val autoMixEnabled = _autoMixEnabled.asStateFlow()
    private val _crossfadeEnabled =
        MutableStateFlow(!_autoMixEnabled.value && prefs.getBoolean(KEY_CROSSFADE_ENABLED, false))
    val crossfadeEnabled: StateFlow<Boolean> = _crossfadeEnabled.asStateFlow()

    private fun usesAutomaticCrossfade() = CrossfadePolicy.usesAutomaticDuration(
        prefs.getString(KEY_CROSSFADE_MODE, null), prefs.contains(KEY_CROSSFADE_DURATION)
    )

    private val _automaticCrossfade = MutableStateFlow(usesAutomaticCrossfade())
    val automaticCrossfade = _automaticCrossfade.asStateFlow()

    private val _crossfadeDuration =
        MutableStateFlow(prefs.getFloat(KEY_CROSSFADE_DURATION, 3f))
    val crossfadeDuration: StateFlow<Float> = _crossfadeDuration.asStateFlow()

    fun setCrossfadeEnabled(enabled: Boolean) {
        setTransitionModes(crossfade = enabled, autoMix = !enabled && _autoMixEnabled.value)
    }

    fun setAutoMixEnabled(enabled: Boolean) {
        setTransitionModes(crossfade = !enabled && _crossfadeEnabled.value, autoMix = enabled)
    }

    private fun setTransitionModes(crossfade: Boolean, autoMix: Boolean) {
        _crossfadeEnabled.value = crossfade
        _autoMixEnabled.value = autoMix
        prefs.edit {
            putBoolean(KEY_CROSSFADE_ENABLED, crossfade)
            putBoolean(KEY_AUTOMIX_ENABLED, autoMix)
        }
    }

    fun setAutomaticCrossfade(automatic: Boolean) {
        _automaticCrossfade.value = automatic
        prefs.edit { putString(KEY_CROSSFADE_MODE, if (automatic) "auto" else "custom") }
    }

    fun setCrossfadeDuration(duration: Float) {
        _crossfadeDuration.value = duration
        sliderPreferences.set(KEY_CROSSFADE_DURATION, duration)
    }

    // ── Crossmix & Transitions ───────────────────────────────────────────────
    private val _dacBitPerfect = MutableStateFlow(prefs.getBoolean("dac_bit_perfect", true))
    val dacBitPerfect: StateFlow<Boolean> = _dacBitPerfect.asStateFlow()

    private val _dacDirectMode = MutableStateFlow(prefs.getBoolean("dac_direct_mode", true))
    val dacDirectMode: StateFlow<Boolean> = _dacDirectMode.asStateFlow()

    private val _transitionMode = MutableStateFlow(
        runCatching {
            com.lumen.audio.crossmix.CrossmixMode.valueOf(
                prefs.getString(KEY_CROSSMIX_MODE, null)
                    ?: when {
                        prefs.getBoolean(KEY_AUTOMIX_ENABLED, false) -> com.lumen.audio.crossmix.CrossmixMode.CROSSMIX.name
                        prefs.getBoolean(KEY_CROSSFADE_ENABLED, false) && usesAutomaticCrossfade() -> com.lumen.audio.crossmix.CrossmixMode.AUTO_CROSSFADE.name
                        prefs.getBoolean(KEY_CROSSFADE_ENABLED, false) -> com.lumen.audio.crossmix.CrossmixMode.MANUAL_CROSSFADE.name
                        else -> com.lumen.audio.crossmix.CrossmixMode.OFF.name
                    }
            )
        }.getOrDefault(com.lumen.audio.crossmix.CrossmixMode.OFF)
    )
    val transitionMode: StateFlow<com.lumen.audio.crossmix.CrossmixMode> = _transitionMode.asStateFlow()

    fun setTransitionMode(mode: com.lumen.audio.crossmix.CrossmixMode) {
        _transitionMode.value = mode
        val enableCrossfade = mode == com.lumen.audio.crossmix.CrossmixMode.AUTO_CROSSFADE ||
            mode == com.lumen.audio.crossmix.CrossmixMode.MANUAL_CROSSFADE
        val enableAutoMix = mode == com.lumen.audio.crossmix.CrossmixMode.CROSSMIX
        _crossfadeEnabled.value = enableCrossfade
        _autoMixEnabled.value = enableAutoMix
        _automaticCrossfade.value = mode == com.lumen.audio.crossmix.CrossmixMode.AUTO_CROSSFADE
        prefs.edit {
            putString(KEY_CROSSMIX_MODE, mode.name)
            putBoolean(KEY_CROSSFADE_ENABLED, enableCrossfade)
            putBoolean(KEY_AUTOMIX_ENABLED, enableAutoMix)
            if (enableCrossfade) {
                putString(
                    KEY_CROSSFADE_MODE,
                    if (mode == com.lumen.audio.crossmix.CrossmixMode.AUTO_CROSSFADE) "auto" else "custom"
                )
            }
        }
    }

    private val _crossmixStyle = MutableStateFlow(prefs.getString(KEY_CROSSMIX_STYLE, "auto") ?: "auto")
    val crossmixStyle: StateFlow<String> = _crossmixStyle.asStateFlow()

    fun setCrossmixStyle(style: String) {
        _crossmixStyle.value = style
        prefs.edit { putString(KEY_CROSSMIX_STYLE, style) }
    }

    private val _crossmixLength = MutableStateFlow(
        runCatching {
            com.lumen.audio.crossmix.CrossmixLength.valueOf(
                prefs.getString(KEY_CROSSMIX_LENGTH, com.lumen.audio.crossmix.CrossmixLength.MEDIUM.name)
                    ?: com.lumen.audio.crossmix.CrossmixLength.MEDIUM.name
            )
        }.getOrDefault(com.lumen.audio.crossmix.CrossmixLength.MEDIUM)
    )
    val crossmixLength: StateFlow<com.lumen.audio.crossmix.CrossmixLength> = _crossmixLength.asStateFlow()

    fun setCrossmixLength(length: com.lumen.audio.crossmix.CrossmixLength) {
        _crossmixLength.value = length
        prefs.edit { putString(KEY_CROSSMIX_LENGTH, length.name) }
    }

    private val _crossmixTempoMatch = MutableStateFlow(
        runCatching {
            com.lumen.audio.crossmix.CrossmixTempoMatch.valueOf(
                prefs.getString(KEY_CROSSMIX_TEMPO_MATCH, com.lumen.audio.crossmix.CrossmixTempoMatch.OFF.name)
                    ?: com.lumen.audio.crossmix.CrossmixTempoMatch.OFF.name
            )
        }.getOrDefault(com.lumen.audio.crossmix.CrossmixTempoMatch.OFF)
    )
    val crossmixTempoMatch: StateFlow<com.lumen.audio.crossmix.CrossmixTempoMatch> = _crossmixTempoMatch.asStateFlow()

    fun setCrossmixTempoMatch(tempo: com.lumen.audio.crossmix.CrossmixTempoMatch) {
        _crossmixTempoMatch.value = tempo
        prefs.edit { putString(KEY_CROSSMIX_TEMPO_MATCH, tempo.name) }
    }

    private val _crossmixAlwaysMix = MutableStateFlow(prefs.getBoolean(KEY_CROSSMIX_ALWAYS_MIX, false))
    val crossmixAlwaysMix: StateFlow<Boolean> = _crossmixAlwaysMix.asStateFlow()

    fun setCrossmixAlwaysMix(enabled: Boolean) {
        _crossmixAlwaysMix.value = enabled
        prefs.edit { putBoolean(KEY_CROSSMIX_ALWAYS_MIX, enabled) }
    }

    private val _crossmixStunts = MutableStateFlow(prefs.getBoolean(KEY_CROSSMIX_STUNTS, false))
    val crossmixStunts: StateFlow<Boolean> = _crossmixStunts.asStateFlow()

    fun setCrossmixStunts(enabled: Boolean) {
        _crossmixStunts.value = enabled
        prefs.edit { putBoolean(KEY_CROSSMIX_STUNTS, enabled) }
    }

    private val _crossfadeGapless = MutableStateFlow(prefs.getBoolean(KEY_CROSSFADE_GAPLESS, true))
    val crossfadeGapless: StateFlow<Boolean> = _crossfadeGapless.asStateFlow()

    fun setCrossfadeGapless(enabled: Boolean) {
        _crossfadeGapless.value = enabled
        prefs.edit { putBoolean(KEY_CROSSFADE_GAPLESS, enabled) }
    }

    private val _transportEffect = MutableStateFlow(
        runCatching {
            com.lumen.audio.crossmix.TransportEffect.valueOf(
                prefs.getString(KEY_TRANSPORT_EFFECT, com.lumen.audio.crossmix.TransportEffect.OFF.name)
                    ?: com.lumen.audio.crossmix.TransportEffect.OFF.name
            )
        }.getOrDefault(com.lumen.audio.crossmix.TransportEffect.OFF)
    )
    val transportEffect: StateFlow<com.lumen.audio.crossmix.TransportEffect> = _transportEffect.asStateFlow()

    fun setTransportEffect(effect: com.lumen.audio.crossmix.TransportEffect) {
        _transportEffect.value = effect
        prefs.edit { putString(KEY_TRANSPORT_EFFECT, effect.name) }
    }

    // ── Volume Normalization ─────────────────────────────────────────────────
    private val _volumeNormalizationEnabled = MutableStateFlow(prefs.getBoolean(KEY_VOLUME_NORMALIZATION_ENABLED, false))
    val volumeNormalizationEnabled: StateFlow<Boolean> = _volumeNormalizationEnabled.asStateFlow()

    private val _targetLufs = MutableStateFlow(prefs.getFloat(KEY_TARGET_LUFS, -14f))
    val targetLufs: StateFlow<Float> = _targetLufs.asStateFlow()

    fun setVolumeNormalizationEnabled(enabled: Boolean) {
        _volumeNormalizationEnabled.value = enabled
        prefs.edit {putBoolean(KEY_VOLUME_NORMALIZATION_ENABLED, enabled)}
    }

    fun setTargetLufs(lufs: Float) {
        _targetLufs.value = lufs
        sliderPreferences.set(KEY_TARGET_LUFS, lufs)
    }

    // ── Audio Focus ──────────────────────────────────────────────────────────
    private val _audioFocus = MutableStateFlow(prefs.getBoolean(KEY_AUDIO_FOCUS, true))
    val audioFocus: StateFlow<Boolean> = _audioFocus.asStateFlow()

    fun setAudioFocus(enabled: Boolean) {
        _audioFocus.value = enabled
        prefs.edit {putBoolean(KEY_AUDIO_FOCUS, enabled)}
    }

    // ── Pure AMOLED Black ──────────────────────────────────────────────────
    private val _amoledBlack = MutableStateFlow(prefs.getBoolean(KEY_AMOLED_BLACK, false))
    val amoledBlack: StateFlow<Boolean> = _amoledBlack.asStateFlow()

    fun setAmoledBlack(enabled: Boolean) {
        _amoledBlack.value = enabled
        prefs.edit {putBoolean(KEY_AMOLED_BLACK, enabled)}
    }

    // ── Hide Nav Labels ──────────────────────────────────────────────────
    private val _hideNavLabels = MutableStateFlow(prefs.getBoolean("hide_nav_labels", false))
    val hideNavLabels: StateFlow<Boolean> = _hideNavLabels.asStateFlow()

    fun setHideNavLabels(hide: Boolean) {
        _hideNavLabels.value = hide
        prefs.edit {putBoolean("hide_nav_labels", hide)}
    }

    // ── Dynamic Nav Style ──────────────────────────────────────────────────
    private val _dynamicNavStyle = MutableStateFlow(prefs.getBoolean("dynamic_nav_style", false))
    val dynamicNavStyle: StateFlow<Boolean> = _dynamicNavStyle.asStateFlow()

    fun setDynamicNavStyle(enabled: Boolean) {
        _dynamicNavStyle.value = enabled
        prefs.edit {putBoolean("dynamic_nav_style", enabled)}
    }

    // ── Dynamic Album Theme ────────────────────────────────────────────────
    private val _dynamicAlbumTheme = MutableStateFlow(prefs.getBoolean(KEY_DYNAMIC_ALBUM_THEME, true))
    val dynamicAlbumTheme: StateFlow<Boolean> = _dynamicAlbumTheme.asStateFlow()

    fun setDynamicAlbumTheme(enabled: Boolean) {
        _dynamicAlbumTheme.value = enabled
        prefs.edit {putBoolean(KEY_DYNAMIC_ALBUM_THEME, enabled)}
    }

    // ── Ignore Short Audio ──────────────────────────────────────────────────
    private val _ignoreShortAudio = MutableStateFlow(prefs.getBoolean(KEY_IGNORE_SHORT_AUDIO, false))
    val ignoreShortAudio: StateFlow<Boolean> = _ignoreShortAudio.asStateFlow()

    private val _ignoreShortAudioDuration = MutableStateFlow(prefs.getFloat(KEY_IGNORE_SHORT_AUDIO_DURATION, 30f))
    val ignoreShortAudioDuration: StateFlow<Float> = _ignoreShortAudioDuration.asStateFlow()

    fun setIgnoreShortAudio(enabled: Boolean) {
        _ignoreShortAudio.value = enabled
        prefs.edit {putBoolean(KEY_IGNORE_SHORT_AUDIO, enabled)}
    }

    fun setIgnoreShortAudioDuration(duration: Float) {
        _ignoreShortAudioDuration.value = duration
        sliderPreferences.set(KEY_IGNORE_SHORT_AUDIO_DURATION, duration)
    }

    // ── Data Saver ──────────────────────────────────────────────────────────
    private val _dataSaver = MutableStateFlow(prefs.getBoolean(KEY_DATA_SAVER, false))
    val dataSaver: StateFlow<Boolean> = _dataSaver.asStateFlow()

    fun setDataSaver(enabled: Boolean) {
        _dataSaver.value = enabled
        prefs.edit {putBoolean(KEY_DATA_SAVER, enabled)}
        com.lumen.audio.data.innertube.YouTubeMusic.clearStreamCache()
    }

    // ── Audio Quality ────────────────────────────────────────────────────────
    private val _audioQuality = MutableStateFlow(prefs.getString(KEY_AUDIO_QUALITY, "High") ?: "High")
    val audioQuality: StateFlow<String> = _audioQuality.asStateFlow()

    fun setAudioQuality(quality: String) {
        _audioQuality.value = quality
        prefs.edit {putString(KEY_AUDIO_QUALITY, quality)}
        com.lumen.audio.data.innertube.YouTubeMusic.clearStreamCache()
    }

    // ── Pause Listening History ────────────────────────────────────────────────
    private val _pauseHistory = MutableStateFlow(prefs.getBoolean("pause_history", false))
    val pauseHistory: StateFlow<Boolean> = _pauseHistory.asStateFlow()

    fun setPauseHistory(pause: Boolean) {
        _pauseHistory.value = pause
        prefs.edit {putBoolean("pause_history", pause)}
    }

    // ── Haptics Granular ─────────────────────────────────────────────────────
    private val _hapticPlayPause = MutableStateFlow(prefs.getBoolean(KEY_HAPTIC_PLAY_PAUSE, true))
    val hapticPlayPause: StateFlow<Boolean> = _hapticPlayPause.asStateFlow()

    private val _hapticQueue = MutableStateFlow(prefs.getBoolean(KEY_HAPTIC_QUEUE, true))
    val hapticQueue: StateFlow<Boolean> = _hapticQueue.asStateFlow()

    private val _hapticFavorite = MutableStateFlow(prefs.getBoolean(KEY_HAPTIC_FAVORITE, true))
    val hapticFavorite: StateFlow<Boolean> = _hapticFavorite.asStateFlow()

    // Shared haptics state used by the full three-mode settings and test bench.
    // Keep these values in AppSettings so the playback engine and settings stay in sync.
    private val _hasHapticsState = MutableStateFlow(hasHaptics)
    val hasHapticsState: StateFlow<Boolean> = _hasHapticsState.asStateFlow()
    private val _hapticsEnabled = MutableStateFlow(prefs.getBoolean("haptics_enabled", false))
    val hapticsEnabled: StateFlow<Boolean> = _hapticsEnabled.asStateFlow()
    private val _hapticAudioMode = MutableStateFlow(prefs.getString("haptic_audio_mode", "full") ?: "full")
    val hapticAudioMode: StateFlow<String> = _hapticAudioMode.asStateFlow()
    private val _hapticPunchBoost = MutableStateFlow(prefs.getBoolean("haptic_punch_boost", false))
    val hapticPunchBoost: StateFlow<Boolean> = _hapticPunchBoost.asStateFlow()
    private val _hapticUiFeedback = MutableStateFlow(prefs.getBoolean("haptic_ui_feedback", true))
    val hapticUiFeedback: StateFlow<Boolean> = _hapticUiFeedback.asStateFlow()
    private val _hapticSliderTicks = MutableStateFlow(prefs.getBoolean("haptic_slider_ticks", true))
    val hapticSliderTicks: StateFlow<Boolean> = _hapticSliderTicks.asStateFlow()
    private val _hapticPauseInBackground = MutableStateFlow(prefs.getBoolean("haptic_pause_background", true))
    val hapticPauseInBackground: StateFlow<Boolean> = _hapticPauseInBackground.asStateFlow()
    private val _hapticBatterySaver = MutableStateFlow(prefs.getBoolean("haptic_battery_saver", true))
    val hapticBatterySaver: StateFlow<Boolean> = _hapticBatterySaver.asStateFlow()

    fun setHapticPlayPause(enabled: Boolean) {
        _hapticPlayPause.value = enabled
        prefs.edit {putBoolean(KEY_HAPTIC_PLAY_PAUSE, enabled)}
    }

    fun setHapticQueue(enabled: Boolean) {
        _hapticQueue.value = enabled
        prefs.edit {putBoolean(KEY_HAPTIC_QUEUE, enabled)}
    }

    fun setHapticFavorite(enabled: Boolean) {
        _hapticFavorite.value = enabled
        prefs.edit {putBoolean(KEY_HAPTIC_FAVORITE, enabled)}
    }

    fun setHapticsEnabled(enabled: Boolean) {
        _hapticsEnabled.value = enabled
        prefs.edit { putBoolean("haptics_enabled", enabled) }
    }

    fun setHapticAudioMode(mode: String) {
        val normalized = mode.takeIf { it in setOf("full", "beats", "subbass") } ?: "full"
        _hapticAudioMode.value = normalized
        prefs.edit { putString("haptic_audio_mode", normalized) }
    }

    fun setHapticPunchBoost(enabled: Boolean) {
        _hapticPunchBoost.value = enabled
        prefs.edit { putBoolean("haptic_punch_boost", enabled) }
    }

    fun setHapticUiFeedback(enabled: Boolean) {
        _hapticUiFeedback.value = enabled
        prefs.edit { putBoolean("haptic_ui_feedback", enabled) }
    }

    fun setHapticSliderTicks(enabled: Boolean) {
        _hapticSliderTicks.value = enabled
        prefs.edit { putBoolean("haptic_slider_ticks", enabled) }
    }

    fun setHapticPauseInBackground(enabled: Boolean) {
        _hapticPauseInBackground.value = enabled
        prefs.edit { putBoolean("haptic_pause_background", enabled) }
    }

    fun setHapticBatterySaver(enabled: Boolean) {
        _hapticBatterySaver.value = enabled
        prefs.edit { putBoolean("haptic_battery_saver", enabled) }
    }



    // ── Library Paths ────────────────────────────────────────────────────────
    private val _libraryPaths = MutableStateFlow(
        (prefs.getString(KEY_LIBRARY_PATHS, "") ?: "").split("||").filter { it.isNotEmpty() }
    )
    val libraryPaths: StateFlow<List<String>> = _libraryPaths.asStateFlow()

    fun addLibraryPath(path: String) {
        val current = _libraryPaths.value
        if (current.contains(path)) return
        val newList = current + path
        _libraryPaths.value = newList
        prefs.edit {putString(KEY_LIBRARY_PATHS, newList.joinToString("||"))}
    }

    fun removeLibraryPath(path: String) {
        val current = _libraryPaths.value
        val newList = current.filter { it != path }
        _libraryPaths.value = newList
        prefs.edit {putString(KEY_LIBRARY_PATHS, newList.joinToString("||"))}
    }

    // ── Hidden Folders ────────────────────────────────────────────────────────
    private val _hiddenFolders = MutableStateFlow(
        (prefs.getString(KEY_HIDDEN_FOLDERS, "") ?: "").split("||").filter { it.isNotEmpty() }
    )
    val hiddenFolders: StateFlow<List<String>> = _hiddenFolders.asStateFlow()

    fun addHiddenFolder(path: String) {
        val current = _hiddenFolders.value
        if (current.contains(path)) return
        val newList = current + path
        _hiddenFolders.value = newList
        prefs.edit {putString(KEY_HIDDEN_FOLDERS, newList.joinToString("||"))}
    }

    fun removeHiddenFolder(path: String) {
        val current = _hiddenFolders.value
        val newList = current.filter { it != path }
        _hiddenFolders.value = newList
        prefs.edit {putString(KEY_HIDDEN_FOLDERS, newList.joinToString("||"))}
    }

    // ── Cache & Downloads ───────────────────────────────────────────────────
    private val _downloadFolder = MutableStateFlow(prefs.getString("download_folder", null))
    val downloadFolder: StateFlow<String?> = _downloadFolder.asStateFlow()

    fun setDownloadFolder(uri: String?) {
        _downloadFolder.value = uri
        if (uri != null) {
            prefs.edit {putString("download_folder", uri)}
        } else {
            prefs.edit {remove("download_folder")}
        }
    }

    // Sizes in MB. -1 or 0 could mean unlimited, or we can use large numbers. We'll use Int (MB). 0 = unlimited.
    private val _songCacheMaxSize = MutableStateFlow(prefs.getInt("song_cache_max_size", 256))
    val songCacheMaxSize: StateFlow<Int> = _songCacheMaxSize.asStateFlow()

    fun setSongCacheMaxSize(sizeMb: Int) {
        _songCacheMaxSize.value = sizeMb
        sliderPreferences.set("song_cache_max_size", sizeMb)
    }

    private val _imageCacheMaxSize = MutableStateFlow(prefs.getInt("image_cache_max_size", 128))
    val imageCacheMaxSize: StateFlow<Int> = _imageCacheMaxSize.asStateFlow()

    fun setImageCacheMaxSize(sizeMb: Int) {
        _imageCacheMaxSize.value = sizeMb
        sliderPreferences.set("image_cache_max_size", sizeMb)
    }

    // ── Backup & Restore ──────────────────────────────────────────────────────
    fun flushBackupSettings() = sliderPreferences.flush()

    fun reloadBackupSettings() {
        sliderPreferences.discard()
        val mode = prefs.getString("theme_mode", "system")
        _darkMode.value = if (mode == "system") prefs.getBoolean(KEY_DARK_MODE, true) else mode == "dark"
        _amoledBlack.value = prefs.getBoolean(KEY_AMOLED_BLACK, false)
        _hideNavLabels.value = prefs.getBoolean("hide_nav_labels", false)
        _dynamicNavStyle.value = prefs.getBoolean("dynamic_nav_style", false)
        _dynamicAlbumTheme.value = prefs.getBoolean(KEY_DYNAMIC_ALBUM_THEME, true)
        _ignoreShortAudio.value = prefs.getBoolean(KEY_IGNORE_SHORT_AUDIO, false)
        _ignoreShortAudioDuration.value = prefs.getFloat(KEY_IGNORE_SHORT_AUDIO_DURATION, 30f)
        _libraryPaths.value = prefs.getString(KEY_LIBRARY_PATHS, "").orEmpty().split("||").filter(String::isNotEmpty)
        _hiddenFolders.value = prefs.getString(KEY_HIDDEN_FOLDERS, "").orEmpty().split("||").filter(String::isNotEmpty)
        _vibrationStrength.value = prefs.getFloat(KEY_VIBRATION_STRENGTH, 80f)
        _autoMixEnabled.value = prefs.getBoolean(KEY_AUTOMIX_ENABLED, false)
        _crossfadeEnabled.value = !_autoMixEnabled.value && prefs.getBoolean(KEY_CROSSFADE_ENABLED, false)
        _automaticCrossfade.value = usesAutomaticCrossfade()
        _crossfadeDuration.value = prefs.getFloat(KEY_CROSSFADE_DURATION, 3f)
        _audioFocus.value = prefs.getBoolean(KEY_AUDIO_FOCUS, true)
        _dataSaver.value = prefs.getBoolean(KEY_DATA_SAVER, false)
        _audioQuality.value = prefs.getString(KEY_AUDIO_QUALITY, "High") ?: "High"
        com.lumen.audio.data.innertube.YouTubeMusic.clearStreamCache()
        _pauseHistory.value = prefs.getBoolean("pause_history", false)
        _downloadFolder.value = prefs.getString("download_folder", null)
        _songCacheMaxSize.value = prefs.getInt("song_cache_max_size", 256)
        _imageCacheMaxSize.value = prefs.getInt("image_cache_max_size", 128)
        _hapticPlayPause.value = prefs.getBoolean(KEY_HAPTIC_PLAY_PAUSE, true)
        _hapticQueue.value = prefs.getBoolean(KEY_HAPTIC_QUEUE, true)
        _hapticFavorite.value = prefs.getBoolean(KEY_HAPTIC_FAVORITE, true)
        _hapticsEnabled.value = prefs.getBoolean("haptics_enabled", false)
        _hapticAudioMode.value = prefs.getString("haptic_audio_mode", "full") ?: "full"
        _hapticPunchBoost.value = prefs.getBoolean("haptic_punch_boost", false)
        _hapticUiFeedback.value = prefs.getBoolean("haptic_ui_feedback", true)
        _hapticSliderTicks.value = prefs.getBoolean("haptic_slider_ticks", true)
        _hapticPauseInBackground.value = prefs.getBoolean("haptic_pause_background", true)
        _hapticBatterySaver.value = prefs.getBoolean("haptic_battery_saver", true)
        _volumeNormalizationEnabled.value = prefs.getBoolean(KEY_VOLUME_NORMALIZATION_ENABLED, false)
        _targetLufs.value = prefs.getFloat(KEY_TARGET_LUFS, -14f)
    }

    // ── Cache ────────────────────────────────────────────────────────────────
    private val _songCacheSize = MutableStateFlow("Calculating...")
    val songCacheSize: StateFlow<String> = _songCacheSize.asStateFlow()

    private val _imageCacheSize = MutableStateFlow("Calculating...")
    val imageCacheSize: StateFlow<String> = _imageCacheSize.asStateFlow()

    fun calculateCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            val imageSize = com.lumen.audio.ui.library.LibraryCache.IMAGES.bytes(context)
            val songSize = com.lumen.audio.ui.library.LibraryCache.AUDIO.bytes(context)
            _imageCacheSize.value = formatFileSize(imageSize)
            _songCacheSize.value = formatFileSize(songSize)
        }
    }

    fun clearSongCache(onComplete: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            com.lumen.audio.ui.library.LibraryCache.AUDIO.clear(context)
            calculateCacheSize()
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    fun clearImageCache(onComplete: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            com.lumen.audio.ui.library.LibraryCache.IMAGES.clear(context)
            calculateCacheSize()
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────
    private fun formatFileSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        val digitGroups =
            (log10(bytes.toDouble()) / log10(1024.0)).toInt()
                .coerceAtMost(units.size - 1)
        return DecimalFormat("#.##")
            .format(bytes / 1024.0.pow(digitGroups.toDouble())) + " " + units[digitGroups]
    }

    companion object {
        const val PREFS_NAME = "AppSettings"
        const val KEY_DARK_MODE = "dark_mode"
        const val KEY_VIBRATION_STRENGTH = "vibration_strength"
        const val KEY_CROSSFADE_ENABLED = "crossfade_enabled"
        const val KEY_CROSSFADE_DURATION = "crossfade_duration"
        const val KEY_CROSSFADE_MODE = "crossfade_mode"
        const val KEY_AUTOMIX_ENABLED = "automix_enabled"
        const val KEY_AUDIO_FOCUS = "audio_focus"
        const val KEY_LIBRARY_PATHS = "library_paths"
        const val KEY_HIDDEN_FOLDERS = "hidden_folders"
        const val KEY_AMOLED_BLACK = "amoled_black"
        const val KEY_IGNORE_SHORT_AUDIO = "ignore_short_audio"
        const val KEY_IGNORE_SHORT_AUDIO_DURATION = "ignore_short_audio_duration"
        const val KEY_DATA_SAVER = "data_saver"
        const val KEY_AUDIO_QUALITY = "audio_quality"
        const val KEY_SYNC_FREQUENCY = "sync_frequency"
        const val KEY_HAPTIC_PLAY_PAUSE = "haptic_play_pause"
        const val KEY_HAPTIC_QUEUE = "haptic_queue"
        const val KEY_HAPTIC_FAVORITE = "haptic_favorite"
        const val KEY_DYNAMIC_ALBUM_THEME = "dynamic_album_theme"
        const val KEY_VOLUME_NORMALIZATION_ENABLED = "volume_normalization_enabled"
        const val KEY_TARGET_LUFS = "target_lufs"
        const val KEY_CROSSMIX_MODE = "crossmix_mode"
        const val KEY_CROSSMIX_STYLE = "crossmix_style"
        const val KEY_CROSSMIX_LENGTH = "crossmix_length"
        const val KEY_CROSSMIX_TEMPO_MATCH = "crossmix_tempo_match"
        const val KEY_CROSSMIX_ALWAYS_MIX = "crossmix_always_mix"
        const val KEY_CROSSMIX_STUNTS = "crossmix_stunts"
        const val KEY_CROSSFADE_GAPLESS = "crossfade_gapless"
        const val KEY_TRANSPORT_EFFECT = "transport_effect"
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// SETTINGS FRAGMENT
// ═══════════════════════════════════════════════════════════════════════════════

// ═══════════════════════════════════════════════════════════════════════════════
// COMPOSE UI — ENTRY POINT
// ═══════════════════════════════════════════════════════════════════════════════

private fun getPathFromUri(uri: Uri): String {
    if (android.provider.DocumentsContract.isTreeUri(uri)) {
        val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
        val split = docId.split(":")
        if (split.size >= 2) {
            val type = split[0]
            val relativePath = split[1]
            return if ("primary" == type.lowercase()) {
                android.os.Environment.getExternalStorageDirectory().toString() + "/" + relativePath
            } else {
                "/storage/$type/$relativePath"
            }
        }
    }
    return uri.path ?: uri.toString()
}

private fun Context.findActivity(): Activity? {
    var context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}

@RequiresApi(Build.VERSION_CODES.Q)
@Composable
fun SettingsScreenContent(
    viewModel: SettingsViewModel = androidx.lifecycle.viewmodel.compose.viewModel(LocalContext.current.findActivity() as androidx.activity.ComponentActivity),
    playerSharedViewModel: PlayerSharedViewModel = androidx.lifecycle.viewmodel.compose.viewModel(LocalContext.current.findActivity() as androidx.activity.ComponentActivity),
    openAccount: Boolean = false,
    onAccountOpened: () -> Unit = {},
    onSubScreenChanged: (Boolean) -> Unit = {}
) {
    val darkMode by viewModel.darkMode.collectAsStateWithLifecycle()
    val isPlayerExpanded by playerSharedViewModel.isPlayerExpanded.collectAsStateWithLifecycle()
    val amoledBlack by viewModel.amoledBlack.collectAsStateWithLifecycle()
    val dynamicAlbumTheme by viewModel.dynamicAlbumTheme.collectAsStateWithLifecycle()
    val hideNavLabels by viewModel.hideNavLabels.collectAsStateWithLifecycle()
    val dynamicNavStyle by viewModel.dynamicNavStyle.collectAsStateWithLifecycle()
    val vibrationStrength by viewModel.vibrationStrength.collectAsStateWithLifecycle()
    val audioFocus by viewModel.audioFocus.collectAsStateWithLifecycle()
    val sleepTimerEndTime by playerSharedViewModel.sleepTimerEndTime.collectAsStateWithLifecycle()
    val sleepTimerMode by playerSharedViewModel.sleepTimerMode.collectAsStateWithLifecycle()
    val volumeNormalizationEnabled by viewModel.volumeNormalizationEnabled.collectAsStateWithLifecycle()
    val targetLufs by viewModel.targetLufs.collectAsStateWithLifecycle()
    val libraryPaths by viewModel.libraryPaths.collectAsStateWithLifecycle()
    val songCacheSize by viewModel.songCacheSize.collectAsStateWithLifecycle()
    val imageCacheSize by viewModel.imageCacheSize.collectAsStateWithLifecycle()

    val ignoreShortAudio by viewModel.ignoreShortAudio.collectAsStateWithLifecycle()
    val ignoreShortAudioDuration by viewModel.ignoreShortAudioDuration.collectAsStateWithLifecycle()
    val hiddenFolders by viewModel.hiddenFolders.collectAsStateWithLifecycle()

    val dataSaver by viewModel.dataSaver.collectAsStateWithLifecycle()
    val audioQuality by viewModel.audioQuality.collectAsStateWithLifecycle()
    val pauseHistory by viewModel.pauseHistory.collectAsStateWithLifecycle()
    val downloadFolder by viewModel.downloadFolder.collectAsStateWithLifecycle()
    val songCacheMaxSize by viewModel.songCacheMaxSize.collectAsStateWithLifecycle()
    val imageCacheMaxSize by viewModel.imageCacheMaxSize.collectAsStateWithLifecycle()

    val hapticPlayPause by viewModel.hapticPlayPause.collectAsStateWithLifecycle()
    val hapticQueue by viewModel.hapticQueue.collectAsStateWithLifecycle()
    val hapticFavorite by viewModel.hapticFavorite.collectAsStateWithLifecycle()

    val ytCookies by viewModel.ytCookies.collectAsStateWithLifecycle()

    val context = LocalContext.current

    val directoryPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            context.contentResolver.takePersistableUriPermission(
                it, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            viewModel.addLibraryPath(it.toString())
        }
    }

    val downloadFolderPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            try {
                context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                viewModel.setDownloadFolder(it.toString())
            } catch (error: SecurityException) {
                SnackbarController.showMessage("Couldn't get write access to this folder")
            }
        }
    }

    val hiddenFolderPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            try {
                context.contentResolver.takePersistableUriPermission(
                    it, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                val path = getPathFromUri(it)
                viewModel.addHiddenFolder(path)
            } catch (e: Exception) {
                android.util.Log.e("SettingsScreenContent", "Failed to resolve hidden folder path", e)
            }
        }
    }



    LaunchedEffect(Unit) { viewModel.calculateCacheSize() }

    val navController = rememberNavController()
    LaunchedEffect(openAccount) {
        if (openAccount) {
            navController.navigate(SettingsRoute.Account.route) { launchSingleTop = true }
            onAccountOpened()
        }
    }
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val canPop = currentBackStackEntry?.destination?.route != SettingsRoute.Main.route
    LaunchedEffect(canPop) {
        onSubScreenChanged(canPop)
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { onSubScreenChanged(false) }
    }

    NavHost(
        navController = navController, 
        startDestination = SettingsRoute.Main.route,
        enterTransition = { slideInHorizontally(initialOffsetX = { it }) },
        exitTransition = { slideOutHorizontally(targetOffsetX = { -it }) },
        popEnterTransition = { slideInHorizontally(initialOffsetX = { -it }) },
        popExitTransition = { slideOutHorizontally(targetOffsetX = { it }) }
    ) {
        composable("developer_logs") { com.lumen.audio.ui.settings.DeveloperLoggerScreen(navController) }
        composable(SettingsRoute.Main.route) {
            SettingsMainScreen(navController = navController)
        }
        composable(SettingsRoute.Downloads.route) {
            Scaffold(topBar = { SettingsDetailTopBar("Downloads") { navController.popBackStack() } }) { insets ->
                Box(Modifier.padding(insets)) {
                    com.lumen.audio.ui.library.DownloadsScreen(playerSharedViewModel) { downloadFolderPickerLauncher.launch(null) }
                }
            }
        }
        composable(SettingsRoute.MusicManagement.route) {
            MusicManagementScreen(
                player = playerSharedViewModel,
                navController = navController,
                libraryPaths = libraryPaths,
                onRemovePath = { viewModel.removeLibraryPath(it) },
                onAddPathClick = { directoryPickerLauncher.launch(null) },
                songCacheSize = songCacheSize,
                imageCacheSize = imageCacheSize,
                onClearSongCache = {
                    viewModel.clearSongCache {
                        (context as? MainActivity)?.showSnackbar("Song cache cleared", 0)
                    }
                },
                onClearImageCache = {
                    viewModel.clearImageCache {
                        (context as? MainActivity)?.showSnackbar("Image cache cleared", 0)
                    }
                },
                songCacheMaxSize = songCacheMaxSize,
                onSongCacheMaxSizeChange = { viewModel.setSongCacheMaxSize(it) },
                imageCacheMaxSize = imageCacheMaxSize,
                onImageCacheMaxSizeChange = { viewModel.setImageCacheMaxSize(it) },
                downloadFolder = downloadFolder?.let { if (it.startsWith("content://")) getPathFromUri(Uri.parse(it)) else it },
                onDownloadFolderClick = { downloadFolderPickerLauncher.launch(null) },
                ignoreShortAudio = ignoreShortAudio,
                onIgnoreShortAudioChange = { viewModel.setIgnoreShortAudio(it) },
                ignoreShortAudioDuration = ignoreShortAudioDuration,
                onIgnoreShortAudioDurationChange = { viewModel.setIgnoreShortAudioDuration(it) },
                hiddenFolders = hiddenFolders,
                onAddHiddenFolderClick = { hiddenFolderPickerLauncher.launch(null) },
                onRemoveHiddenFolder = { viewModel.removeHiddenFolder(it) }
            )
        }
        composable(SettingsRoute.BackupRestore.route) {
            BackupRestoreScreen(
                navController = navController,
                flushSettings = viewModel::flushBackupSettings,
                reloadSettings = viewModel::reloadBackupSettings,
                reloadFavorites = playerSharedViewModel::refreshFavorites
            )
        }
        composable(SettingsRoute.Account.route) {
            AccountScreen(
                navController = navController,
                ytCookies = ytCookies,
                onYtCookiesChange = { viewModel.setYtCookies(it) },
                dataSaver = dataSaver,
                onDataSaverChange = { viewModel.setDataSaver(it) },
                pauseHistory = pauseHistory,
                onPauseHistoryChange = { viewModel.setPauseHistory(it) }
            )
        }
        composable(SettingsRoute.LastFm.route) {
            com.lumen.audio.ui.lastfm.LastFmScreen(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoute.Appearance.route) {
            AppearanceScreen(
                navController = navController,
                darkMode = darkMode,
                onDarkModeChange = { viewModel.setDarkMode(it) },
                amoledBlack = amoledBlack,
                onAmoledBlackChange = { viewModel.setAmoledBlack(it) },
                dynamicAlbumTheme = dynamicAlbumTheme,
                onDynamicAlbumThemeChange = { viewModel.setDynamicAlbumTheme(it) },
                hideNavLabels = hideNavLabels,
                onHideNavLabelsChange = { viewModel.setHideNavLabels(it) },
                dynamicNavStyle = dynamicNavStyle,
                onDynamicNavStyleChange = { viewModel.setDynamicNavStyle(it) }
            )
        }
        composable(SettingsRoute.LiquidGlassSettings.route) {
            com.lumen.audio.ui.settings.LiquidGlassSettingsScreen(navController)
        }
        composable(SettingsRoute.Playback.route) {
            PlaybackScreen(
                navController = navController,
                settings = viewModel,
                audioFocus = audioFocus,
                onAudioFocusToggle = { viewModel.setAudioFocus(it) },
                sleepTimerEndTime = sleepTimerEndTime,
                sleepTimerMode = sleepTimerMode,
                onStartSleepTimer = { playerSharedViewModel.startCustomSleepTimer(it) },
                onCancelSleepTimer = { playerSharedViewModel.cancelSleepTimer() },
                onSetEndOfSong = { enable ->
                    if (enable) playerSharedViewModel.setSleepTimerMode(PlayerSharedViewModel.SleepTimerMode.END_OF_SONG)
                    else playerSharedViewModel.cancelSleepTimer()
                },
                audioQuality = audioQuality,
                onAudioQualityChange = { viewModel.setAudioQuality(it) },
                volumeNormalizationEnabled = volumeNormalizationEnabled,
                onVolumeNormalizationChange = { viewModel.setVolumeNormalizationEnabled(it) },
                targetLufs = targetLufs,
                onTargetLufsChange = { viewModel.setTargetLufs(it) }
            )
        }
        composable(SettingsRoute.Haptics.route) {
            HapticsScreen(
                navController = navController,
                hasHaptics = viewModel.hasHaptics,
                vibrationStrength = vibrationStrength,
                onVibrationStrengthChange = { viewModel.setVibrationStrength(it) },
                hapticPlayPause = hapticPlayPause,
                onHapticPlayPauseChange = { viewModel.setHapticPlayPause(it) },
                hapticQueue = hapticQueue,
                onHapticQueueChange = { viewModel.setHapticQueue(it) },
                hapticFavorite = hapticFavorite,
                onHapticFavoriteChange = { viewModel.setHapticFavorite(it) }
            )
        }
        composable(SettingsRoute.About.route) {
            AboutScreen(
                navController = navController,
                onCheckUpdate = {
                    (context as? Activity)?.let { activity ->
                        (context as? MainActivity)?.updateManager?.checkForUpdate(
                            activity.findViewById(android.R.id.content),
                            BuildConfig.VERSION_NAME
                        )
                    }
                },
                onWhatsNew = { navController.navigate(SettingsRoute.WhatsNew.route) },
                onOpenUrl = { url ->
                    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                }
            )
        }
        composable(SettingsRoute.Feedback.route) {
            FeedbackScreen(navController = navController)
        }
        composable(SettingsRoute.WhatsNew.route) {
            WhatsNewScreen(navController = navController)
        }
    }

    androidx.activity.compose.BackHandler(enabled = canPop && !isPlayerExpanded) {
        navController.popBackStack()
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// COMPOSE UI — MAIN SETTINGS BODY
// ═══════════════════════════════════════════════════════════════════════════════

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDetailTopBar(title: String, onBack: () -> Unit) {
    LargeTopAppBar(
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
        },
        colors = TopAppBarDefaults.largeTopAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.primary,
            navigationIconContentColor = MaterialTheme.colorScheme.onSurface
        )
    )
}

sealed class SettingsRoute(val route: String) {
    object Main : SettingsRoute("main")
    object MusicManagement : SettingsRoute("music_management")
    object Downloads : SettingsRoute("downloads")
    object Account : SettingsRoute("account")
    object LastFm : SettingsRoute("lastfm")
    object Appearance : SettingsRoute("appearance")
    object LiquidGlassSettings : SettingsRoute("liquid_glass_settings")
    object Playback : SettingsRoute("playback")
    object Haptics : SettingsRoute("haptics")
    object About : SettingsRoute("about")
    object Feedback : SettingsRoute("feedback")
    object WhatsNew : SettingsRoute("whats_new")
    object BackupRestore : SettingsRoute("backup_restore")
}

@Composable
private fun SettingsMainScreen(navController: androidx.navigation.NavController) {
    val scrollState = rememberScrollState()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val context = LocalContext.current
    val mainActivity = context as? MainActivity

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset, available: Offset, source: NestedScrollSource
            ): Offset {
                if (!isLandscape && mainActivity != null) {
                    val delta = consumed.y
                    if (delta < -30f) mainActivity.hideBottomNavWithAnimation()
                    else if (delta > 30f) mainActivity.showBottomNavWithAnimation()
                }
                return super.onPostScroll(consumed, available, source)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .statusBarsPadding()
            .then(if (isLandscape) Modifier.padding(start = 88.dp) else Modifier)
            .nestedScroll(nestedScrollConnection)
            .verticalScroll(scrollState)
            .padding(horizontal = 24.dp)
            .padding(bottom = 120.dp)
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp, bottom = 16.dp)
        )

        com.lumen.audio.ui.settings.SettingsSearchBar(
            onNavigateRoute = { route -> navController.navigate(route) },
            modifier = Modifier.padding(bottom = 16.dp)
        )

        val primaryBadge = MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        val secondaryBadge = MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        val tertiaryBadge = MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer

        SettingsGroupCard(
            items = listOf(
                {
                    SettingsCategoryItem(
                        title = "Account & Sync",
                        subtitle = "YouTube Music, Spotify, Last.fm & history sync",
                        icon = Icons.Rounded.AccountCircle,
                        badgeColors = primaryBadge,
                        onClick = { navController.navigate(SettingsRoute.Account.route) }
                    )
                },
                {
                    SettingsCategoryItem(
                        title = "Playback",
                        subtitle = "Lossless, USB DAC, Dolby, crossfade & AutoMix",
                        icon = Icons.Rounded.PlayCircle,
                        badgeColors = tertiaryBadge,
                        onClick = { navController.navigate(SettingsRoute.Playback.route) }
                    )
                },
                {
                    SettingsCategoryItem(
                        title = "Music Management",
                        subtitle = "Manage folders, refresh library & storage cache",
                        icon = Icons.Rounded.LibraryMusic,
                        badgeColors = secondaryBadge,
                        onClick = { navController.navigate(SettingsRoute.MusicManagement.route) }
                    )
                },
                {
                    SettingsCategoryItem(
                        title = "Downloads",
                        subtitle = "Offline tracks, formats and storage",
                        icon = Icons.Rounded.Download,
                        badgeColors = primaryBadge,
                        onClick = { navController.navigate(SettingsRoute.Downloads.route) }
                    )
                },
                {
                    SettingsCategoryItem(
                        title = "Appearance",
                        subtitle = "Themes, layout, visual styles",
                        icon = Icons.Rounded.Palette,
                        badgeColors = tertiaryBadge,
                        onClick = { navController.navigate(SettingsRoute.Appearance.route) }
                    )
                },
                {
                    SettingsCategoryItem(
                        title = "Haptics",
                        subtitle = "Vibration strength, haptic feedback",
                        icon = Icons.Rounded.Vibration,
                        badgeColors = secondaryBadge,
                        onClick = { navController.navigate(SettingsRoute.Haptics.route) }
                    )
                },
                {
                    SettingsCategoryItem(
                        title = "Backup & Restore",
                        subtitle = "Export and import your library and settings",
                        icon = Icons.Rounded.SettingsBackupRestore,
                        badgeColors = primaryBadge,
                        onClick = { navController.navigate(SettingsRoute.BackupRestore.route) }
                    )
                },
                {
                    SettingsCategoryItem(
                        title = "Feedback & Bug Reports",
                        subtitle = "Report issues, request features, export logs",
                        icon = Icons.Rounded.BugReport,
                        badgeColors = tertiaryBadge,
                        onClick = { navController.navigate(SettingsRoute.Feedback.route) }
                    )
                },
                {
                    SettingsCategoryItem(
                        title = "About",
                        subtitle = "App version, credits, updates",
                        icon = Icons.Rounded.Info,
                        badgeColors = secondaryBadge,
                        onClick = { navController.navigate(SettingsRoute.About.route) }
                    )
                }
            )
        )

        AppLogoSection(isLandscape = isLandscape)
    }
}

@Composable
private fun SettingsCategoryItem(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    badgeColors: Pair<Color, Color> = MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = {
            Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        },
        supportingContent = {
            Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(badgeColors.first),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = badgeColors.second,
                    modifier = Modifier.size(26.dp)
                )
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.tvFocusHighlight().clickable { onClick() }
    )
}

@Composable
private fun MusicManagementScreen(
    player: PlayerSharedViewModel,
    navController: androidx.navigation.NavController,
    libraryPaths: List<String>,
    onRemovePath: (String) -> Unit,
    onAddPathClick: () -> Unit,
    songCacheSize: String,
    imageCacheSize: String,
    onClearSongCache: () -> Unit,
    onClearImageCache: () -> Unit,
    ignoreShortAudio: Boolean,
    onIgnoreShortAudioChange: (Boolean) -> Unit,
    ignoreShortAudioDuration: Float,
    onIgnoreShortAudioDurationChange: (Float) -> Unit,
    songCacheMaxSize: Int,
    onSongCacheMaxSizeChange: (Int) -> Unit,
    imageCacheMaxSize: Int,
    onImageCacheMaxSizeChange: (Int) -> Unit,
    downloadFolder: String?,
    onDownloadFolderClick: () -> Unit,
    hiddenFolders: List<String>,
    onAddHiddenFolderClick: () -> Unit,
    onRemoveHiddenFolder: (String) -> Unit
) {
    Scaffold(
        topBar = { SettingsDetailTopBar("Music Management") { navController.popBackStack() } }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 120.dp)
        ) {
            SettingsHeader(stringResource(R.string.settings_header_library))
            SettingsGroupCard(buildList {
                add { LibrarySourceHeader() }
                libraryPaths.forEach { path ->
                    add { LibraryPathRow(path, onRemovePath) }
                }
                if (libraryPaths.isEmpty()) {
                    add { LibraryPathRow(stringResource(R.string.setting_music_source_default), null) }
                }
                add { AddMorePathRow(onAddPathClick) }
            })

            SettingsHeader("Audio Filtering")
            SettingsGroupCard(buildList {
                add {
                    IgnoreShortAudioRow(ignoreShortAudio, onIgnoreShortAudioChange)
                }
                if (ignoreShortAudio) {
                    add {
                        IgnoreShortAudioDurationRow(ignoreShortAudioDuration, onIgnoreShortAudioDurationChange)
                    }
                }
            })

            SettingsHeader("Hidden Folders")
            SettingsGroupCard(buildList {
                hiddenFolders.forEach { folder ->
                    add { HiddenFolderRow(folder, onRemoveHiddenFolder) }
                }
                if (hiddenFolders.isEmpty()) {
                    add {
                        ListItem(
                            headlineContent = { Text("No folders blacklisted", style = MaterialTheme.typography.bodyLarge) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                    }
                }
                add {
                    AddHiddenFolderRow(onAddHiddenFolderClick)
                }
            })

            SettingsHeader("Downloads")
            SettingsGroupCard(listOf(
                { DownloadFolderRow(downloadFolder, onDownloadFolderClick) }
            ))

            val mmContext = LocalContext.current
            val filterStore = remember(mmContext) {
                com.lumen.audio.data.personalization.ContentFilterStore.getInstance(mmContext)
            }
            val filterState by filterStore.state.collectAsStateWithLifecycle()

            SettingsHeader("Personalization & Filters")
            SettingsGroupCard(buildList {
                add {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("Default Library Tab", style = MaterialTheme.typography.bodyLarge)
                        Text("Choose which tab opens first in Library", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            com.lumen.audio.data.personalization.ContentFilterStore.LIBRARY_TABS.forEach { tab ->
                                androidx.compose.material3.FilterChip(
                                    selected = filterState.defaultLibraryTab == tab,
                                    onClick = { filterStore.setDefaultLibraryTab(tab) },
                                    label = { Text(tab.ifBlank { "Overview" }, maxLines = 1) }
                                )
                            }
                        }
                    }
                }
                add {
                    ListItem(
                        headlineContent = { Text("Blocked Artists (${filterState.blockedArtists.size})", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = {
                            if (filterState.blockedArtists.isEmpty()) {
                                Text("Hide any artist from the 3-dot song menu in Explore", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 6.dp)) {
                                    filterState.blockedArtists.sorted().forEach { artist ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(artist, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                            TextButton(onClick = { filterStore.unblockArtist(artist) }) { Text("Unblock") }
                                        }
                                    }
                                }
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                if (filterState.notInterestedIds.isNotEmpty()) {
                    add {
                        ListItem(
                            onClick = {
                                filterStore.clearNotInterested()
                                (mmContext as? MainActivity)?.showSnackbar("Cleared hidden tracks", 0)
                            },
                            content = { Text("Clear Not Interested (${filterState.notInterestedIds.size})", style = MaterialTheme.typography.bodyLarge) },
                            supportingContent = { Text("Show previously hidden tracks in Explore again", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                    }
                }
            })

            SettingsHeader(stringResource(R.string.settings_header_storage))
            com.lumen.audio.ui.library.LibraryMaintenancePanel(player,
                remember(libraryPaths) { libraryPaths.map { if (it.startsWith("content://")) getPathFromUri(Uri.parse(it)) else it } })
            SettingsGroupCard(buildList {
                add { SongCacheSizeRow(songCacheSize, songCacheMaxSize, onSongCacheMaxSizeChange, onClearSongCache) }
                add { ImageCacheSizeRow(imageCacheSize, imageCacheMaxSize, onImageCacheMaxSizeChange, onClearImageCache) }
            })
        }
    }
}

@Composable
private fun BackupRestoreScreen(
    navController: androidx.navigation.NavController,
    flushSettings: () -> Unit,
    reloadSettings: () -> Unit,
    reloadFavorites: () -> Unit
) {
    Scaffold(
        topBar = { SettingsDetailTopBar("Backup & Restore") { navController.popBackStack() } }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 120.dp)
        ) {
            SettingsHeader("Backup & Restore")
            var selectedBackup by remember { mutableStateOf<Uri?>(null) }
            val backupContext = LocalContext.current
            val backupScope = rememberCoroutineScope()
            val backupPrefs = remember(backupContext) { backupContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
            var autoBackupEnabled by remember { mutableStateOf(backupPrefs.getBoolean(com.lumen.audio.util.AutoBackupManager.ENABLED_KEY, false)) }
            var autoBackupFreq by remember { mutableStateOf(backupPrefs.getString(com.lumen.audio.util.AutoBackupManager.FREQUENCY_KEY, "WEEKLY") ?: "WEEKLY") }
            var localBackups by remember { mutableStateOf(com.lumen.audio.util.AutoBackupManager.listBackups(backupContext)) }
            var busyBackup by remember { mutableStateOf(false) }

            com.lumen.audio.ui.settings.BackupDocuments(selectedBackup, { selectedBackup = null }, flushSettings,
                reloadSettings = {
                    autoBackupEnabled = backupPrefs.getBoolean(com.lumen.audio.util.AutoBackupManager.ENABLED_KEY, false)
                    autoBackupFreq = backupPrefs.getString(com.lumen.audio.util.AutoBackupManager.FREQUENCY_KEY, "WEEKLY") ?: "WEEKLY"
                    reloadSettings()
                }, reloadFavorites = reloadFavorites)

            SettingsHeader("Scheduled Local Auto-Backup")
            SettingsGroupCard(buildList {
                add {
                    ListItem(
                        onClick = {
                            autoBackupEnabled = !autoBackupEnabled
                            backupPrefs.edit { putBoolean(com.lumen.audio.util.AutoBackupManager.ENABLED_KEY, autoBackupEnabled) }
                        },
                        content = { Text("Enable Automatic Backups", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Saves up to 5 rotating local JSON backups on app launch", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = {
                            Switch(checked = autoBackupEnabled, onCheckedChange = {
                                autoBackupEnabled = it
                                backupPrefs.edit { putBoolean(com.lumen.audio.util.AutoBackupManager.ENABLED_KEY, it) }
                            })
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text("Backup Frequency", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(8.dp))
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("DAILY" to "Daily", "WEEKLY" to "Weekly", "MONTHLY" to "Monthly", "MANUAL" to "Manual").forEach { (key, label) ->
                                androidx.compose.material3.FilterChip(
                                    selected = autoBackupFreq == key,
                                    onClick = {
                                        autoBackupFreq = key
                                        backupPrefs.edit { putString(com.lumen.audio.util.AutoBackupManager.FREQUENCY_KEY, key) }
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
                add {
                    ListItem(
                        onClick = {
                            if (!busyBackup) {
                                busyBackup = true
                                backupScope.launch {
                                    flushSettings()
                                    val res = com.lumen.audio.util.AutoBackupManager.createLocalBackup(backupContext)
                                    localBackups = com.lumen.audio.util.AutoBackupManager.listBackups(backupContext)
                                    busyBackup = false
                                    val msg = if (res.isSuccess) "Local backup saved" else "Backup failed: ${res.exceptionOrNull()?.message}"
                                    (backupContext as? MainActivity)?.showSnackbar(msg, 0)
                                }
                            }
                        },
                        content = { Text(if (busyBackup) "Creating local backup…" else "Create Local Backup Now", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("${localBackups.size} local snapshots stored on device", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                localBackups.forEach { file ->
                    add {
                        ListItem(
                            headlineContent = { Text(file.name.removePrefix("lumen_backup_").removePrefix("spatialflow_backup_").removeSuffix(".json"), style = MaterialTheme.typography.bodyMedium) },
                            supportingContent = { Text("${(file.length() / 1024).coerceAtLeast(1)} KB", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(enabled = !busyBackup, onClick = {
                                        selectedBackup = Uri.fromFile(file)
                                    }) { Text("Restore") }
                                    com.lumen.audio.ui.settings.BackupFileActions(file.name, Uri.fromFile(file)) {
                                        localBackups = com.lumen.audio.util.AutoBackupManager.listBackups(backupContext)
                                    }
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                    }
                }
            })
        }
    }
}

@Composable
private fun IgnoreShortAudioRow(checked: Boolean, onToggle: (Boolean) -> Unit) {
    ListItem(
        onClick = { onToggle(!checked) },
        content = {
            Column {
                Text(
                    text = "Ignore Short Audio (Voice Notes)",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "Hide voice notes and short recordings from library",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onToggle
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun IgnoreShortAudioDurationRow(
    value: Float, onValueChange: (Float) -> Unit
) {
    ListItem(
        onClick = { },
        content = {
            Column {
                Text(
                    text = "Minimum Duration Threshold",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "Ignore tracks under ${value.toInt()} seconds",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        supportingContent = {
            Slider(
                value = value.coerceIn(10f, 120f),
                onValueChange = onValueChange,
                valueRange = 10f..120f,
                steps = 10,
                modifier = Modifier.fillMaxWidth()
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun HiddenFolderRow(path: String, onRemove: (String) -> Unit) {
    ListItem(
        onClick = { },
        content = {
            Text(
                text = path.substringAfterLast("/"),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = {
            Text(
                text = path,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_folder_open),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        },
        trailingContent = {
            Text(
                text = "Remove",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onRemove(path) }
                    .padding(8.dp)
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun AddHiddenFolderRow(onClick: () -> Unit) {
    ListItem(
        onClick = onClick,
        content = {
            Text(
                text = "Add Hidden Folder",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary
            )
        },
        leadingContent = {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun AccountScreen(
    navController: androidx.navigation.NavController,
    ytCookies: String?,
    onYtCookiesChange: (String?) -> Unit,
    dataSaver: Boolean,
    onDataSaverChange: (Boolean) -> Unit,
    pauseHistory: Boolean,
    onPauseHistoryChange: (Boolean) -> Unit
) {
    Scaffold(
        topBar = { SettingsDetailTopBar("Account & Sync") { navController.popBackStack() } }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 120.dp)
        ) {
            val accountContext = LocalContext.current
            val hostActivity = accountContext as? MainActivity
            val accountVm: com.lumen.audio.viewmodel.AccountViewModel =
                androidx.lifecycle.viewmodel.compose.viewModel(accountContext.findActivity() as androidx.activity.ComponentActivity)
            val ytProfile by accountVm.userProfile.collectAsStateWithLifecycle()
            val spotifyVm: com.lumen.audio.viewmodel.SpotifyViewModel =
                androidx.lifecycle.viewmodel.compose.viewModel(accountContext.findActivity() as androidx.activity.ComponentActivity)
            val spotifyAuth by spotifyVm.authState.collectAsStateWithLifecycle()
            val spotifyName by spotifyVm.accountName.collectAsStateWithLifecycle()
            val spotifyAvatar by spotifyVm.accountAvatarUrl.collectAsStateWithLifecycle()
            val isSpotifyConnected = spotifyAuth == com.lumen.audio.data.spotify.SpotifyAuthState.Connected
            val lastFmVm: com.lumen.audio.viewmodel.LastFmViewModel =
                androidx.lifecycle.viewmodel.compose.viewModel(accountContext.findActivity() as androidx.activity.ComponentActivity)
            val isLastFmLoggedIn by lastFmVm.isLoggedIn.collectAsStateWithLifecycle()
            val lastFmUsername by lastFmVm.username.collectAsStateWithLifecycle()
            val lastFmAvatar by lastFmVm.avatarUrl.collectAsStateWithLifecycle()

            var showLoginDialog by remember { mutableStateOf(false) }
            if (showLoginDialog) {
                YouTubeMusicLoginDialog(
                    accountViewModel = accountVm,
                    onDismissRequest = { showLoginDialog = false },
                    onLoginSuccess = { cookies ->
                        onYtCookiesChange(cookies)
                        showLoginDialog = false
                    }
                )
            }

            SettingsHeader("Connected Accounts")
            SettingsGroupCard(listOf(
                {
                    val ytProfileName = remember(accountContext, ytCookies, ytProfile) {
                        ytProfile?.name?.takeIf { it.isNotBlank() }
                            ?: com.lumen.audio.data.innertube.AccountManager.getAccountName(accountContext)
                                .takeIf { it.isNotBlank() && !it.equals("Guest", ignoreCase = true) }
                            ?: if (ytCookies != null) "YouTube Music" else "YouTube Music (Not Linked)"
                    }
                    val ytInitial = ytProfileName.firstOrNull()?.uppercaseChar()?.toString() ?: "Y"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { if (ytCookies == null) showLoginDialog = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF0A5C44)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (ytCookies != null && !ytProfile?.avatarUrl.isNullOrBlank()) {
                                coil.compose.AsyncImage(
                                    model = ytProfile?.avatarUrl,
                                    contentDescription = ytProfileName,
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Text(
                                    text = ytInitial,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ytProfileName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (ytCookies != null) "YouTube Library & History Synced" else "Tap to link YouTube Music",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = {
                                if (ytCookies != null) onYtCookiesChange(null) else showLoginDialog = true
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (ytCookies != null) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.primary,
                                contentColor = if (ytCookies != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Text(if (ytCookies != null) "Log Out" else "Log In", fontWeight = FontWeight.SemiBold)
                        }
                    }
                },
                {
                    val displaySpotifyName = if (isSpotifyConnected) {
                        spotifyName?.takeIf { it.isNotBlank() } ?: "Spotify Account"
                    } else {
                        "Spotify (Not Linked)"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (isSpotifyConnected) hostActivity?.navigateToSpotify()
                                else hostActivity?.navigateToSpotifyLogin()
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF1DB954).copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSpotifyConnected && !spotifyAvatar.isNullOrBlank()) {
                                coil.compose.AsyncImage(
                                    model = spotifyAvatar,
                                    contentDescription = displaySpotifyName,
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Text(
                                    text = "S",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF1DB954)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = displaySpotifyName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isSpotifyConnected) "Spotify Library & Playlists Synced" else "Tap to connect Spotify playlists",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = {
                                if (isSpotifyConnected) {
                                    spotifyVm.logout()
                                    com.lumen.audio.ui.spotify.clearSpotifyWebCookies()
                                } else {
                                    hostActivity?.navigateToSpotifyLogin()
                                }
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isSpotifyConnected) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.primary,
                                contentColor = if (isSpotifyConnected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Text(if (isSpotifyConnected) "Log Out" else "Log In", fontWeight = FontWeight.SemiBold)
                        }
                    }
                },
                {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { navController.navigate(SettingsRoute.LastFm.route) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.tertiaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isLastFmLoggedIn && !lastFmAvatar.isNullOrBlank()) {
                                coil.compose.AsyncImage(
                                    model = lastFmAvatar,
                                    contentDescription = lastFmUsername,
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Text(
                                    text = "as",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isLastFmLoggedIn) (lastFmUsername?.takeIf { it.isNotBlank() } ?: "Last.fm") else "Last.fm (Not Linked)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isLastFmLoggedIn) "Last.fm Scrobbler Active" else "Tap to connect Last.fm scrobbler",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = { navController.navigate(SettingsRoute.LastFm.route) },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isLastFmLoggedIn) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.primary,
                                contentColor = if (isLastFmLoggedIn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Text(if (isLastFmLoggedIn) "Manage" else "Log In", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            ))

            SettingsHeader("Data Saving")
            SettingsGroupCard(listOf(
                { DataSaverRow(dataSaver, onDataSaverChange) }
            ))

            SettingsHeader("Sync & Privacy")
            com.lumen.audio.ui.settings.ListenerPresencePreferences()
            SettingsGroupCard(listOf(
                { PauseHistoryRow(pauseHistory, onPauseHistoryChange) },
                { ManualSyncRow() }
            ))
        }
    }
}

@Composable
private fun DataSaverRow(checked: Boolean, onToggle: (Boolean) -> Unit) {
    ListItem(
        onClick = { onToggle(!checked) },
        content = {
            Column {
                Text(
                    text = "Data Saver (Wi-Fi Only)",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "Restrict streaming and high-res cover art downloads to Wi-Fi only",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onToggle
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun PauseHistoryRow(checked: Boolean, onToggle: (Boolean) -> Unit) {
    ListItem(
        onClick = { onToggle(!checked) },
        content = {
            Column {
                Text(
                    text = "Pause Listening History",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "Stop tracking played songs for recommendations",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onToggle
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun ManualSyncRow() {
    var isSyncing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    ListItem(
        onClick = {
            if (!isSyncing) {
                isSyncing = true
                scope.launch {
                    delay(2000) // Simulate sync
                    isSyncing = false
                }
            }
        },
        content = {
            Column {
                Text(text = "Manual Sync", style = MaterialTheme.typography.bodyLarge)
                Text(text = "Sync playlists and favorites with server", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        trailingContent = {
            if (isSyncing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Sync Now",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun AppearanceScreen(
    navController: androidx.navigation.NavController,
    darkMode: Boolean,
    onDarkModeChange: (Boolean) -> Unit,
    amoledBlack: Boolean,
    onAmoledBlackChange: (Boolean) -> Unit,
    dynamicAlbumTheme: Boolean,
    onDynamicAlbumThemeChange: (Boolean) -> Unit,
    hideNavLabels: Boolean,
    onHideNavLabelsChange: (Boolean) -> Unit,
    dynamicNavStyle: Boolean,
    onDynamicNavStyleChange: (Boolean) -> Unit
) {
    Scaffold(
        topBar = { SettingsDetailTopBar("Appearance") { navController.popBackStack() } }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 120.dp)
        ) {
            SettingsHeader(stringResource(R.string.settings_header_general))
            SettingsGroupCard(buildList {
                add { ThemeRow(darkMode, onDarkModeChange) }
                if (darkMode) {
                    add { AmoledBlackRow(amoledBlack, onAmoledBlackChange) }
                }
                add { DynamicAlbumThemeRow(dynamicAlbumTheme, onDynamicAlbumThemeChange) }
            })

            val appearanceContext = LocalContext.current
            val appearancePrefs = remember(appearanceContext) {
                appearanceContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
            }
            val animationsEnabled by appearancePrefs.observeKey(com.lumen.audio.ui.animation.AppMotion.KEY_ANIMATIONS_ENABLED, true)
            val animationSpeed by appearancePrefs.observeKey(com.lumen.audio.ui.animation.AppMotion.KEY_ANIMATION_SPEED, 1f)
            val splashShapeId by appearancePrefs.observeKey("splash_animation_shape", "sunny")
            val artworkDisplayStyle by appearancePrefs.observeKey("artwork_display_style", "canvas_only")
            var showFontPicker by remember { mutableStateOf(false) }
            var showSplashShapePicker by remember { mutableStateOf(false) }
            var showArtworkStylePicker by remember { mutableStateOf(false) }
            val navStylePref by appearancePrefs.observeKey("nav_style", "")
            val legacyGlass by appearancePrefs.observeKey("nav_bar_blur_option", "blur")
            val glassQualityPref by appearancePrefs.observeKey("glass_quality", com.lumen.audio.ui.player.PlayerAppearancePrefs.legacyGlassQuality(legacyGlass))
            val isFloatingNavbar = com.lumen.audio.ui.components.GlassNavigationDefaults.isFloating(navStylePref, glassQualityPref)
            var glassQualityName by remember(glassQualityPref) { mutableStateOf(glassQualityPref) }
            var canvasStyle by remember {
                mutableStateOf(com.lumen.audio.ui.canvas.CanvasTransitionStyle.load(appearancePrefs))
            }

            SettingsHeader("Motion")
            SettingsGroupCard(buildList {
                add {
                    ListItem(
                        modifier = Modifier.clickable {
                            appearancePrefs.edit {
                                putBoolean(com.lumen.audio.ui.animation.AppMotion.KEY_ANIMATIONS_ENABLED, !animationsEnabled)
                            }
                        },
                        headlineContent = { Text("Animations", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = {
                            Text("Use animated screen and player transitions", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        },
                        trailingContent = {
                            Switch(checked = animationsEnabled, onCheckedChange = { enabled ->
                                appearancePrefs.edit {
                                    putBoolean(com.lumen.audio.ui.animation.AppMotion.KEY_ANIMATIONS_ENABLED, enabled)
                                }
                            })
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Animation speed", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                com.lumen.audio.ui.animation.animationSpeedLabel(animationSpeed),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = animationSpeed.coerceIn(0.5f, 2f),
                            onValueChange = { speed ->
                                appearancePrefs.edit {
                                    putFloat(com.lumen.audio.ui.animation.AppMotion.KEY_ANIMATION_SPEED, speed)
                                }
                            },
                            valueRange = 0.5f..2f,
                            steps = 5,
                            enabled = animationsEnabled
                        )
                    }
                }
            })

            SettingsHeader("Typography & Splash")
            SettingsGroupCard(items = listOf(
                {
                    ListItem(
                        modifier = Modifier.clickable { showFontPicker = true },
                        headlineContent = { Text("App font", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Choose a system or custom typeface", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                },
                {
                    ListItem(
                        modifier = Modifier.clickable { showSplashShapePicker = true },
                        headlineContent = { Text("Splash shape", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text(com.lumen.audio.ui.components.SplashShape.fromId(splashShapeId).displayName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                },
                {
                    ListItem(
                        modifier = Modifier.clickable { showArtworkStylePicker = true },
                        headlineContent = { Text("Artwork display style", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Choose how artwork fills the player", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            ))
            if (showFontPicker) {
                com.lumen.audio.ui.settings.FontPickerBottomSheet(onDismissRequest = { showFontPicker = false })
            }
            if (showSplashShapePicker) {
                com.lumen.audio.ui.components.SplashShapeBottomSheet(
                    onDismissRequest = { showSplashShapePicker = false },
                    currentShapeId = splashShapeId,
                    onShapeSelect = { shape -> appearancePrefs.edit { putString("splash_animation_shape", shape.id) } }
                )
            }
            if (showArtworkStylePicker) {
                com.lumen.audio.ui.player.ArtworkDisplayStyleBottomSheet(
                    onDismissRequest = { showArtworkStylePicker = false },
                    currentStyle = artworkDisplayStyle,
                    onStyleSelect = { style -> appearancePrefs.edit { putString("artwork_display_style", style) } }
                )
            }

            com.lumen.audio.ui.settings.AppIconPreference()
            SettingsHeader("Navigation Bar")
            com.lumen.audio.ui.settings.ReleaseAppearancePreferences(floating = isFloatingNavbar)
            SettingsGroupCard(buildList {
                add { HideNavLabelsRow(hideNavLabels, onHideNavLabelsChange, isFloatingNavbar = isFloatingNavbar) }
                add { DynamicNavStyleRow(dynamicNavStyle, onDynamicNavStyleChange) }
            })

            SettingsHeader("Glass & Visual Effects")
            SettingsGroupCard(items = listOf {
                ListItem(
                    modifier = Modifier.clickable { navController.navigate(SettingsRoute.LiquidGlassSettings.route) },
                    headlineContent = { Text("Liquid Glass settings", style = MaterialTheme.typography.bodyLarge) },
                    supportingContent = { Text("Tune refraction, blur, vibrancy and performance", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                )
            })
            SettingsGroupCard(buildList {
                listOf(
                    Triple("liquid", "Liquid Glass Refraction", "Live optical refraction across Floating Navigation Bar and Mini Player"),
                    Triple("balanced", "Frosted Glass Blur (Haze)", "Smooth translucent blur backdrop with balanced GPU overhead"),
                    Triple("off", "Solid State Surfaces", "Opaque album-harmonized surface across Navigation Bar and Mini Player")
                ).forEach { (key, title, desc) ->
                    add {
                        ListItem(
                            onClick = {
                                glassQualityName = key
                                appearancePrefs.edit { putString("glass_quality", key) }
                            },
                            content = { Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium) },
                            supportingContent = { Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                            trailingContent = {
                                RadioButton(
                                    selected = glassQualityName == key,
                                    onClick = {
                                        glassQualityName = key
                                        appearancePrefs.edit { putString("glass_quality", key) }
                                    }
                                )
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                    }
                }
                add {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("Canvas Backdrop Transition", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "GPU-accelerated track transition style behind Full Player",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            com.lumen.audio.ui.canvas.CanvasTransitionStyle.entries.forEach { style ->
                                androidx.compose.material3.FilterChip(
                                    selected = canvasStyle == style,
                                    onClick = {
                                        canvasStyle = style
                                        style.persist(appearancePrefs)
                                    },
                                    label = { Text(style.displayName) }
                                )
                            }
                        }
                    }
                }
            })

            val playerAppearance = com.lumen.audio.ui.player.rememberPlayerAppearanceState(appearanceContext)
            SettingsHeader("Player & Mini-Player Customization")
            SettingsGroupCard(buildList {
                add {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("Now Playing Background", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                com.lumen.audio.ui.player.NowPlayingBackgroundStyle.SOLID to "Solid",
                                com.lumen.audio.ui.player.NowPlayingBackgroundStyle.ADAPTIVE_GRADIENT to "Gradient",
                                com.lumen.audio.ui.player.NowPlayingBackgroundStyle.BLURRED_ARTWORK to "Blur",
                                com.lumen.audio.ui.player.NowPlayingBackgroundStyle.FLUID to "Fluid",
                                com.lumen.audio.ui.player.NowPlayingBackgroundStyle.CANVAS to "Canvas"
                            ).forEach { (style, label) ->
                                androidx.compose.material3.FilterChip(
                                    selected = playerAppearance.backgroundStyle == style,
                                    onClick = { style.persist(appearancePrefs) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
                add {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Seekbar Styles",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        val seekbarOptions = listOf(
                            Triple(
                                com.lumen.audio.ui.player.SeekbarStyle.APPLE,
                                "Apple Music" to "Capsule Scrub",
                                "Minimalist rounded capsule that smoothly expands with tactile spring physics when touched."
                            ),
                            Triple(
                                com.lumen.audio.ui.player.SeekbarStyle.WAVY,
                                "Wavy" to "Animated Sine",
                                "Animated sine wave that flattens into a precise linear track during active scrubbing."
                            ),
                            Triple(
                                com.lumen.audio.ui.player.SeekbarStyle.CLASSIC,
                                "Classic Line" to "Minimalist",
                                "Standard sleek line progress bar with a classic circular thumb indicator."
                            ),
                            Triple(
                                com.lumen.audio.ui.player.SeekbarStyle.EXPRESSIVE,
                                "Expressive Waves" to "Fluid Harmonic",
                                "Multi-layer volumetric fluid waves with dynamic harmonic flow and tactile seek ripple."
                            )
                        )
                        seekbarOptions.forEach { (style, titleAndTag, description) ->
                            val selected = playerAppearance.seekbarStyle == style
                            var previewPos by remember(style) { mutableStateOf(if (style == com.lumen.audio.ui.player.SeekbarStyle.EXPRESSIVE) 0.62f else 0.48f) }
                            Surface(
                                onClick = { style.persist(appearancePrefs) },
                                shape = RoundedCornerShape(20.dp),
                                color = if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = titleAndTag.first,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceContainerHighest
                                            ) {
                                                Text(
                                                    text = titleAndTag.second,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        RadioButton(
                                            selected = selected,
                                            onClick = { style.persist(appearancePrefs) }
                                        )
                                    }
                                    Text(
                                        text = description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = 14.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            com.lumen.audio.ui.player.WavyMusicSlider(
                                                value = previewPos,
                                                onValueChange = { previewPos = it },
                                                seekbarStyle = style,
                                                isPlaying = true,
                                                activeTrackColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                                                inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                                                thumbColor = MaterialTheme.colorScheme.onSurface,
                                                trackHeight = 4.dp,
                                                thumbRadius = 5.dp,
                                                waveAmplitudeWhenPlaying = 5.dp,
                                                waveLength = 40.dp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                add {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("Mini-Player Theme", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                com.lumen.audio.ui.player.MiniPlayerTheme.STANDARD to "Standard",
                                com.lumen.audio.ui.player.MiniPlayerTheme.GLASS to "Glass",
                                com.lumen.audio.ui.player.MiniPlayerTheme.DYNAMIC to "Dynamic",
                                com.lumen.audio.ui.player.MiniPlayerTheme.MINIMAL to "Minimal"
                            ).forEach { (style, label) ->
                                androidx.compose.material3.FilterChip(
                                    selected = playerAppearance.miniPlayerTheme == style,
                                    onClick = { style.persist(appearancePrefs) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
                add {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("Full-Player Style", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                com.lumen.audio.ui.player.PlayerThemeStyle.STANDARD to "Standard",
                                com.lumen.audio.ui.player.PlayerThemeStyle.GLASS to "Glass",
                                com.lumen.audio.ui.player.PlayerThemeStyle.MINIMAL to "Minimal"
                            ).forEach { (style, label) ->
                                androidx.compose.material3.FilterChip(
                                    selected = playerAppearance.playerTheme == style,
                                    onClick = { style.persist(appearancePrefs) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
                add {
                    ListItem(
                        onClick = { appearancePrefs.edit { putBoolean(com.lumen.audio.ui.player.PlayerAppearancePrefs.SWIPE_TO_SKIP, !playerAppearance.swipeToSkipEnabled) } },
                        content = { Text("Swipe to Skip on Mini-Player", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Swipe left or right on the mini-player bar to skip tracks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = {
                            Switch(checked = playerAppearance.swipeToSkipEnabled, onCheckedChange = {
                                appearancePrefs.edit { putBoolean(com.lumen.audio.ui.player.PlayerAppearancePrefs.SWIPE_TO_SKIP, it) }
                            })
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    ListItem(
                        onClick = { appearancePrefs.edit { putBoolean(com.lumen.audio.ui.player.PlayerAppearancePrefs.ALL_IN_ONE_LIQUID_GLASS, !playerAppearance.allInOneLiquidGlass) } },
                        content = { Text("All-in-One Liquid Glass", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Apply glass chrome consistently across player & mini-player", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = {
                            Switch(checked = playerAppearance.allInOneLiquidGlass, onCheckedChange = {
                                appearancePrefs.edit { putBoolean(com.lumen.audio.ui.player.PlayerAppearancePrefs.ALL_IN_ONE_LIQUID_GLASS, it) }
                            })
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    ListItem(
                        onClick = { appearancePrefs.edit { putBoolean(com.lumen.audio.ui.player.PlayerAppearancePrefs.EXPRESSIVE_SHAPE_MORPH, !playerAppearance.expressiveShapeMorph) } },
                        content = { Text("Expressive Shape Morph", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Morph play/pause controls smoothly between shapes", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = {
                            Switch(checked = playerAppearance.expressiveShapeMorph, onCheckedChange = {
                                appearancePrefs.edit { putBoolean(com.lumen.audio.ui.player.PlayerAppearancePrefs.EXPRESSIVE_SHAPE_MORPH, it) }
                            })
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    val maxDisplayRefreshHz = remember(appearanceContext) {
                        val activity = appearanceContext as? MainActivity
                        val supported = activity?.window?.decorView?.display?.supportedModes?.maxOfOrNull { it.refreshRate }
                        supported ?: 60f
                    }
                    val highRefreshSupported = maxDisplayRefreshHz > 61f
                    ListItem(
                        onClick = {
                            if (highRefreshSupported) {
                                val next = !playerAppearance.forceHighRefreshRate
                                appearancePrefs.edit { putBoolean(com.lumen.audio.ui.player.PlayerAppearancePrefs.FORCE_HIGH_REFRESH_RATE, next) }
                                (appearanceContext as? MainActivity)?.applyHighRefreshRatePreference()
                            }
                        },
                        content = { Text("Force High Refresh Rate", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = {
                            Text(
                                if (highRefreshSupported) "Request ${maxDisplayRefreshHz.toInt()} Hz display mode when supported by screen"
                                else "Not supported on this device (60 Hz panel)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = highRefreshSupported && playerAppearance.forceHighRefreshRate,
                                enabled = highRefreshSupported,
                                onCheckedChange = {
                                    appearancePrefs.edit { putBoolean(com.lumen.audio.ui.player.PlayerAppearancePrefs.FORCE_HIGH_REFRESH_RATE, it) }
                                    (appearanceContext as? MainActivity)?.applyHighRefreshRatePreference()
                                }
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    val filterStore = remember(appearanceContext) { com.lumen.audio.data.personalization.ContentFilterStore.getInstance(appearanceContext) }
                    val filterState by filterStore.state.collectAsStateWithLifecycle()
                    val providerPriority by appearancePrefs.observeKey("explore_provider_priority",
                        if (appearancePrefs.getString("explore_section_priority", "") == "spotify") "spotify" else "yt")
                    var showPriorityDialog by remember { mutableStateOf(false) }
                    val defaultSections = remember {
                        listOf("Quick picks", "Listen again", "Song mixes", "From the community", "Trending songs for you", "Albums for you", "Forgotten favorites")
                    }
                    val activeOrder = if (filterState.exploreSectionPriority.isNotEmpty()) filterState.exploreSectionPriority else defaultSections
                    ListItem(
                        onClick = { showPriorityDialog = true },
                        content = { Text("Explore Section Priority", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = {
                            Text(
                                (if (providerPriority == "spotify") "Spotify first" else "YouTube Music first") + " · " + activeOrder.take(3).joinToString(" → "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                    if (showPriorityDialog) {
                        var draftProvider by remember(providerPriority) { mutableStateOf(providerPriority) }
                        var draftOrder by remember(activeOrder) { mutableStateOf(activeOrder) }
                        AlertDialog(
                            onDismissRequest = { showPriorityDialog = false },
                            title = { Text("Explore Section Priority") },
                            text = {
                                Column(
                                    modifier = Modifier.verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf("yt" to "YouTube Music first", "spotify" to "Spotify first").forEach { (key, title) ->
                                        androidx.compose.material3.FilterChip(
                                            selected = draftProvider == key, onClick = { draftProvider = key },
                                            label = { Text(title) }
                                        )
                                    }
                                    Text(
                                        "Reorder which shelves appear first on your Explore feed.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    draftOrder.forEachIndexed { idx, label ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text("${idx + 1}. $label", modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Row {
                                                TextButton(enabled = idx > 0, onClick = {
                                                    val next = draftOrder.toMutableList()
                                                    val item = next.removeAt(idx)
                                                    next.add(idx - 1, item)
                                                    draftOrder = next
                                                }) { Text("↑") }
                                                TextButton(enabled = idx < draftOrder.lastIndex, onClick = {
                                                    val next = draftOrder.toMutableList()
                                                    val item = next.removeAt(idx)
                                                    next.add(idx + 1, item)
                                                    draftOrder = next
                                                }) { Text("↓") }
                                            }
                                        }
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    appearancePrefs.edit { putString("explore_provider_priority", draftProvider) }
                                    filterStore.setExploreSectionPriority(draftOrder)
                                    showPriorityDialog = false
                                }) { Text("Save") }
                            },
                            dismissButton = {
                                Row {
                                    TextButton(onClick = {
                                        appearancePrefs.edit { putString("explore_provider_priority", "yt") }
                                        filterStore.setExploreSectionPriority(emptyList())
                                        showPriorityDialog = false
                                    }) { Text("Reset") }
                                    TextButton(onClick = { showPriorityDialog = false }) { Text("Cancel") }
                                }
                            }
                        )
                    }
                }
            })

            val lyricsQol = com.lumen.audio.data.lyrics.rememberLyricsQolState(appearanceContext)
            SettingsHeader("Lyrics & Romanization")
            SettingsGroupCard(buildList {
                add { com.lumen.audio.ui.player.LyricsProviderSettings() }
                add {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text("Lyrics Visual Style", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Bloom: fixed-edge sweep, spring lift & held-word glow • Spring: bouncy word pop",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            com.lumen.audio.data.lyrics.SpicyVisualStyle.entries.forEach { style ->
                                androidx.compose.material3.FilterChip(
                                    selected = lyricsQol.visualStyle == style,
                                    onClick = { com.lumen.audio.data.lyrics.LyricsQolPreferences.setVisualStyle(appearanceContext, style) },
                                    label = { Text(style.label) }
                                )
                            }
                        }
                    }
                }
                add {
                    ListItem(
                        onClick = { com.lumen.audio.data.lyrics.LyricsQolPreferences.setFadePreviousLines(appearanceContext, !lyricsQol.fadePreviousLines) },
                        content = { Text("Fade Away Previous Lines", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Hide lines that have already been sung for cleaner focus", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = {
                            Switch(checked = lyricsQol.fadePreviousLines, onCheckedChange = {
                                com.lumen.audio.data.lyrics.LyricsQolPreferences.setFadePreviousLines(appearanceContext, it)
                            })
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    ListItem(
                        onClick = { appearancePrefs.edit { putBoolean("lyrics_romanization_enabled", !lyricsQol.romanizationEnabled) } },
                        content = { Text("Lyrics Romanization", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Show phonetic pronunciation under non-Latin lyrics", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = {
                            Switch(checked = lyricsQol.romanizationEnabled, onCheckedChange = {
                                appearancePrefs.edit { putBoolean("lyrics_romanization_enabled", it) }
                            })
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text("Romanization Display", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            com.lumen.audio.data.lyrics.RomanizationDisplayMode.entries.forEach { mode ->
                                androidx.compose.material3.FilterChip(
                                    selected = lyricsQol.romanizationDisplay == mode,
                                    onClick = { com.lumen.audio.data.lyrics.LyricsQolPreferences.setRomanizationDisplay(appearanceContext, mode) },
                                    label = { Text(mode.label) }
                                )
                            }
                        }
                    }
                }
                add {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text("Romanize Scripts", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                Triple("lyrics_romanize_japanese", "JP", lyricsQol.romanizeJapanese),
                                Triple("lyrics_romanize_korean", "KR", lyricsQol.romanizeKorean),
                                Triple("lyrics_romanize_chinese", "ZH", lyricsQol.romanizeChinese),
                                Triple("lyrics_romanize_hindi", "HI", lyricsQol.romanizeHindi),
                                Triple("lyrics_romanize_other", "Other", lyricsQol.romanizeOther)
                            ).forEach { (key, label, selected) ->
                                androidx.compose.material3.FilterChip(
                                    selected = selected,
                                    onClick = { appearancePrefs.edit { putBoolean(key, !selected) } },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
                add {
                    ListItem(
                        onClick = { appearancePrefs.edit { putBoolean("lyrics_blur_enabled", !lyricsQol.lyricsBlurEnabled) } },
                        content = { Text("Blur Inactive Lyrics", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Subtle focus blur on non-active lines (Android 12+)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = {
                            Switch(checked = lyricsQol.lyricsBlurEnabled, onCheckedChange = {
                                appearancePrefs.edit { putBoolean("lyrics_blur_enabled", it) }
                            })
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    ListItem(
                        onClick = { appearancePrefs.edit { putBoolean("lyrics_film_grain_enabled", !lyricsQol.lyricsFilmGrainEnabled) } },
                        content = { Text("Lyrics Film Grain", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Subtle shader grain texture on full-screen lyrics", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = {
                            Switch(checked = lyricsQol.lyricsFilmGrainEnabled, onCheckedChange = {
                                appearancePrefs.edit { putBoolean("lyrics_film_grain_enabled", it) }
                            })
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    ListItem(
                        onClick = { appearancePrefs.edit { putBoolean("offline_lyrics", !lyricsQol.offlineLyrics) } },
                        content = { Text("Save Offline Lyrics", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Keep synced lyrics cached locally for offline playback", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = {
                            Switch(checked = lyricsQol.offlineLyrics, onCheckedChange = {
                                appearancePrefs.edit { putBoolean("offline_lyrics", it) }
                            })
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            })
        }
    }
}

@Composable
private fun DynamicNavStyleRow(checked: Boolean, onToggle: (Boolean) -> Unit) {
    ListItem(
        onClick = { onToggle(!checked) },
        content = {
            Column {
                Text(
                    text = "Dynamic Navbar Style",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "Compact height with bold, elevated icons",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onToggle
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun HideNavLabelsRow(
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
    isFloatingNavbar: Boolean = false
) {
    ListItem(
        onClick = { if (!isFloatingNavbar) onToggle(!checked) },
        content = {
            Column {
                Text(
                    text = "Hide Navigation Labels",
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isFloatingNavbar) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isFloatingNavbar) "Always disabled in Floating Navbar mode"
                    else "Remove text labels from the bottom navigation bar",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        trailingContent = {
            Switch(
                checked = if (isFloatingNavbar) false else checked,
                enabled = !isFloatingNavbar,
                onCheckedChange = onToggle
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun DynamicAlbumThemeRow(checked: Boolean, onToggle: (Boolean) -> Unit) {
    ListItem(
        onClick = { onToggle(!checked) },
        content = {
            Column {
                Text(
                    text = "Dynamic colors",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "Extract theme colors from the currently playing album art",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        leadingContent = {
            Icon(
                imageVector = Icons.Rounded.Palette,
                contentDescription = null,
                tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onToggle
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun AmoledBlackRow(checked: Boolean, onToggle: (Boolean) -> Unit) {
    ListItem(
        onClick = { onToggle(!checked) },
        content = {
            Column {
                Text(
                    text = "Pure AMOLED Black",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "Pitch black background in dark mode to save battery",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onToggle
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun PlaybackScreen(
    navController: androidx.navigation.NavController,
    settings: SettingsViewModel,
    audioFocus: Boolean,
    onAudioFocusToggle: (Boolean) -> Unit,
    sleepTimerEndTime: Long,
    sleepTimerMode: PlayerSharedViewModel.SleepTimerMode,
    onStartSleepTimer: (Int) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onSetEndOfSong: (Boolean) -> Unit,
    audioQuality: String,
    onAudioQualityChange: (String) -> Unit,
    volumeNormalizationEnabled: Boolean,
    onVolumeNormalizationChange: (Boolean) -> Unit,
    targetLufs: Float,
    onTargetLufsChange: (Float) -> Unit
) {
    val crossfadeEnabled by settings.crossfadeEnabled.collectAsStateWithLifecycle()
    val crossfadeDuration by settings.crossfadeDuration.collectAsStateWithLifecycle()
    val automaticCrossfade by settings.automaticCrossfade.collectAsStateWithLifecycle()
    val autoMixEnabled by settings.autoMixEnabled.collectAsStateWithLifecycle()
    Scaffold(
        topBar = { SettingsDetailTopBar("Playback") { navController.popBackStack() } }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 120.dp)
        ) {
            SettingsHeader("Streaming Quality")
            SettingsGroupCard(listOf(
                { AudioQualityRow(audioQuality, onAudioQualityChange) }
            ))
            com.lumen.audio.ui.player.HiFiSourceSettings()

            SettingsHeader("Crossfade & Audio Engine")
            SettingsGroupCard(listOf(
                {
                    if (com.lumen.audio.ui.player.bitPerfectActive()) {
                        ListItem(headlineContent = { Text("Crossfade") },
                            supportingContent = { Text("Unavailable during bit-perfect playback") })
                    } else CrossfadeRow(
                        crossfadeEnabled, settings::setCrossfadeEnabled, automaticCrossfade,
                        crossfadeDuration, settings::setCrossfadeDuration
                    )
                }
            ))
            com.lumen.audio.ui.player.PlaybackEngineSettings(
                crossfadeEnabled, automaticCrossfade, settings::setAutomaticCrossfade,
                autoMixEnabled, settings::setAutoMixEnabled
            )
            
            SettingsHeader("Audio Focus")
            SettingsGroupCard(listOf(
                { AudioFocusRow(audioFocus, onAudioFocusToggle) }
            ))

            SettingsHeader("Volume Controls")
            SettingsGroupCard(listOf(
                { VolumeNormalizationRow(volumeNormalizationEnabled, onVolumeNormalizationChange, targetLufs, onTargetLufsChange) }
            ))

            SettingsHeader("Sleep Timer")
            SettingsGroupCard(listOf(
                { SleepTimerSection(sleepTimerEndTime, sleepTimerMode, onStartSleepTimer, onCancelSleepTimer, onSetEndOfSong) }
            ))

            val pbContext = LocalContext.current
            val pbQol = remember(pbContext) { com.lumen.audio.service.PlaybackQolPreferences(pbContext) }
            val pbFilter = remember(pbContext) { com.lumen.audio.data.personalization.ContentFilterStore.getInstance(pbContext) }
            var skipSilence by remember { mutableStateOf(pbQol.skipSilenceEnabled) }
            var sponsorBlock by remember(pbQol) { mutableStateOf(pbQol.sponsorBlockEnabled) }
            var sponsorCategories by remember(pbQol) { mutableStateOf(pbQol.sponsorBlockCategories) }
            var sponsorToast by remember(pbQol) { mutableStateOf(pbQol.sponsorBlockShowToast) }
            var autoplay by remember { mutableStateOf(pbQol.autoplayEnabled) }
            var resumeOnConnect by remember { mutableStateOf(pbQol.resumeOnConnect) }
            var offlineOnly by remember { mutableStateOf(pbQol.offlineOnlyMode) }
            var wifiOnlyDownload by remember { mutableStateOf(pbQol.wifiOnlyDownload) }
            var autoDownloadFavs by remember { mutableStateOf(pbQol.autoDownloadFavorites) }
            var forceOpus by remember { mutableStateOf(pbQol.forceOpus) }
            var dlQuality by remember { mutableStateOf(pbQol.downloadAudioQuality) }
            var dlFormat by remember { mutableStateOf(pbQol.downloadFormat) }

            SettingsHeader("Smart Playback")
            SettingsGroupCard(buildList {
                add {
                    ListItem(
                        onClick = { skipSilence = !skipSilence; pbQol.skipSilenceEnabled = skipSilence },
                        content = { Text("Skip Silence", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Automatically trim silent gaps in podcasts and tracks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = { Switch(checked = skipSilence, onCheckedChange = { skipSilence = it; pbQol.skipSilenceEnabled = it }) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    ListItem(
                        onClick = { sponsorBlock = !sponsorBlock; pbQol.sponsorBlockEnabled = sponsorBlock },
                        content = { Text("SponsorBlock (YouTube)") },
                        trailingContent = { Switch(checked = sponsorBlock, onCheckedChange = { sponsorBlock = it; pbQol.sponsorBlockEnabled = it }) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                if (sponsorBlock) {
                    add {
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SponsorCategory.entries.forEach { category ->
                                val selected = category.apiName in sponsorCategories
                                androidx.compose.material3.FilterChip(
                                    selected = selected,
                                    onClick = {
                                        sponsorCategories = if (selected) sponsorCategories - category.apiName else sponsorCategories + category.apiName
                                        pbQol.sponsorBlockCategories = sponsorCategories
                                    },
                                    label = { Text(category.label) }
                                )
                            }
                        }
                    }
                    add {
                        ListItem(
                            onClick = { sponsorToast = !sponsorToast; pbQol.sponsorBlockShowToast = sponsorToast },
                            content = { Text("Show skip notification with Undo") },
                            trailingContent = { Switch(checked = sponsorToast, onCheckedChange = { sponsorToast = it; pbQol.sponsorBlockShowToast = it }) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                    }
                }
                add {
                    ListItem(
                        onClick = { autoplay = !autoplay; pbQol.autoplayEnabled = autoplay },
                        content = { Text("Autoplay Similar Tracks", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Keep playing related songs after your queue ends", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = { Switch(checked = autoplay, onCheckedChange = { autoplay = it; pbQol.autoplayEnabled = it }) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    ListItem(
                        onClick = { resumeOnConnect = !resumeOnConnect; pbQol.resumeOnConnect = resumeOnConnect },
                        content = { Text("Resume on Headset Connect", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Auto-resume paused music when Bluetooth or wired headphones connect", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = { Switch(checked = resumeOnConnect, onCheckedChange = { resumeOnConnect = it; pbQol.resumeOnConnect = it }) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                add {
                    ListItem(
                        onClick = { offlineOnly = !offlineOnly; pbQol.offlineOnlyMode = offlineOnly; pbFilter.setOfflineOnlyMode(offlineOnly) },
                        content = { Text("Offline-Only Mode", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Prioritize downloaded and local tracks without streaming", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = { Switch(checked = offlineOnly, onCheckedChange = { offlineOnly = it; pbQol.offlineOnlyMode = it; pbFilter.setOfflineOnlyMode(it) }) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            })

            SettingsHeader("Codec Preference")
            SettingsGroupCard(listOf(
                {
                    ListItem(
                        onClick = { forceOpus = !forceOpus; pbQol.forceOpus = forceOpus },
                        content = { Text("Force OPUS Stream (Beta)", style = MaterialTheme.typography.bodyLarge) },
                        supportingContent = { Text("Favor Opus streams over AAC when available", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = { Switch(checked = forceOpus, onCheckedChange = { forceOpus = it; pbQol.forceOpus = it }) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            ))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AudioQualityRow(
    currentQuality: String,
    onQualityChange: (String) -> Unit
) {
    val options = listOf("Auto", "High", "Normal", "Data Saver")
    
    ListItem(
        headlineContent = {
            Column {
                Text(
                    text = "Streaming Quality",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "High uses more data, Data Saver uses lowest bitrate",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                
                Spacer(modifier = Modifier.height(12.dp))
                
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    options.forEach { option ->
                        val isSelected = option == currentQuality
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            onClick = { onQualityChange(option) }
                        ) {
                            Text(
                                text = option,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun VolumeNormalizationRow(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    targetLufs: Float,
    onTargetLufsChange: (Float) -> Unit
) {
    val options = listOf(
        Pair("Quiet", -19f),
        Pair("Normal", -14f),
        Pair("Loud", -11f)
    )

    Column {
        ListItem(
            headlineContent = {
                Text("Volume Normalization", style = MaterialTheme.typography.bodyLarge)
            },
            supportingContent = {
                Text(
                    "Automatically adjust playback volume so all songs sound equally loud.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            trailingContent = {
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggle
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
        )

        AnimatedVisibility(visible = enabled) {
            ListItem(
                headlineContent = {
                    Column {
                        Text(
                            text = "Target Loudness",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            options.forEach { option ->
                                val isSelected = option.second == targetLufs
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    onClick = { onTargetLufsChange(option.second) }
                                ) {
                                    Text(
                                        text = option.first,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            )
        }
    }
}

@Composable
private fun HapticsScreen(
    navController: androidx.navigation.NavController,
    hasHaptics: Boolean,
    vibrationStrength: Float,
    onVibrationStrengthChange: (Float) -> Unit,
    hapticPlayPause: Boolean,
    onHapticPlayPauseChange: (Boolean) -> Unit,
    hapticQueue: Boolean,
    onHapticQueueChange: (Boolean) -> Unit,
    hapticFavorite: Boolean,
    onHapticFavoriteChange: (Boolean) -> Unit
) {
    Scaffold(
        topBar = { SettingsDetailTopBar("Haptics") { navController.popBackStack() } }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 120.dp)
        ) {
            val hapticContext = LocalContext.current
            val vibrator = remember(hapticContext) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (hapticContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    hapticContext.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
                }
            }
            val supportsAmplitude = remember(vibrator) {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && (vibrator?.hasAmplitudeControl() == true)
            }
            val supportsPrimitives = remember(vibrator) {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (vibrator?.areAllPrimitivesSupported(android.os.VibrationEffect.Composition.PRIMITIVE_CLICK) == true)
            }

            SettingsHeader("Device Capabilities")
            SettingsGroupCard(listOf(
                {
                    ListItem(
                        headlineContent = { Text("Haptic Actuator", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(
                                if (supportsAmplitude) "Linear Resonant Actuator (LRA) — High-definition crisp tactile response"
                                else if (hasHaptics) "Standard Eccentric Rotating Mass (ERM) motor"
                                else "No hardware vibrator detected",
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        trailingContent = {
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                                Text(
                                    text = if (supportsAmplitude) "LRA Motor" else if (hasHaptics) "ERM Motor" else "None",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                },
                {
                    ListItem(
                        headlineContent = { Text("Amplitude Modulation", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(
                                if (supportsAmplitude) "256-Level Dynamic Control — Fine-grained sub-bass curves and velocity"
                                else "Fixed-amplitude pulses only",
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        trailingContent = {
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                                Text(
                                    text = if (supportsAmplitude) "256-Level" else "Binary",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                },
                {
                    ListItem(
                        headlineContent = { Text("Composition Primitives", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(
                                if (supportsPrimitives) "Hardware Primitive Composition supported (Android 11+)"
                                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) "Dynamic Waveform Envelopes supported (Android 8+)"
                                else "Legacy timed vibration",
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        trailingContent = {
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                                Text(
                                    text = if (supportsPrimitives) "Primitives" else "Waveforms",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            ))

            if (hasHaptics && vibrator != null) {
                SettingsHeader("Live Haptic Test Bench")
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Touch any preview to feel this device's tactile responses",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            fun triggerPreview(timings: LongArray, amps: IntArray) {
                                runCatching {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        val scaled = amps.map { (it * vibrationStrength.coerceIn(0.2f, 1f)).toInt().coerceIn(0, 255) }.toIntArray()
                                        val effect = if (supportsAmplitude) android.os.VibrationEffect.createWaveform(timings, scaled, -1)
                                        else android.os.VibrationEffect.createOneShot(timings.sum().coerceAtLeast(20L), android.os.VibrationEffect.DEFAULT_AMPLITUDE)
                                        vibrator.vibrate(effect)
                                    } else {
                                        @Suppress("DEPRECATION")
                                        vibrator.vibrate(timings, -1)
                                    }
                                }
                            }
                            OutlinedButton(onClick = { triggerPreview(longArrayOf(0, 42), intArrayOf(0, 240)) }, shape = CircleShape) {
                                Text("Kick Beat")
                            }
                            OutlinedButton(onClick = { triggerPreview(longArrayOf(0, 35, 90, 50), intArrayOf(0, 180, 0, 235)) }, shape = CircleShape) {
                                Text("Heartbeat")
                            }
                            OutlinedButton(onClick = { triggerPreview(longArrayOf(0, 14), intArrayOf(0, 145)) }, shape = CircleShape) {
                                Text("Detent")
                            }
                        }
                    }
                }
            }

            SettingsHeader(stringResource(R.string.settings_haptics_title))
            SettingsGroupCard(buildList {
                if (!hasHaptics) {
                    add { HapticsNotSupported() }
                }
                add { VibrationStrengthRow(vibrationStrength, onVibrationStrengthChange, hasHaptics) }
            })

            SettingsHeader("Granular Interactions")
            com.lumen.audio.ui.player.AudioHapticSettings()
            SettingsGroupCard(buildList {
                add { HapticToggleRow("Haptics on Play/Pause", "Vibrate when playing or pausing audio", hapticPlayPause, onHapticPlayPauseChange, hasHaptics) }
                add { HapticToggleRow("Haptics on Queue Reordering", "Vibrate when dragging items in the queue", hapticQueue, onHapticQueueChange, hasHaptics) }
                add { HapticToggleRow("Haptics on Heart/Favorite", "Vibrate when liking a song", hapticFavorite, onHapticFavoriteChange, hasHaptics) }
            })

            val hapticQol = remember(hapticContext) { com.lumen.audio.service.PlaybackQolPreferences(hapticContext) }
            var batterySaver by remember { mutableStateOf(hapticQol.hapticBatterySaver) }
            var pauseBg by remember { mutableStateOf(hapticQol.hapticPauseBackground) }
            var punchBoost by remember { mutableStateOf(hapticQol.hapticPunchBoost) }

            SettingsHeader("Power & Response")
            SettingsGroupCard(buildList {
                add { HapticToggleRow("Haptic Battery Saver", "Disable haptics automatically when Android Power Saver is on", batterySaver, { batterySaver = it; hapticQol.hapticBatterySaver = it }, hasHaptics) }
                add { HapticToggleRow("Pause in Background", "Stop live music haptics when app is backgrounded", pauseBg, { pauseBg = it; hapticQol.hapticPauseBackground = it }, hasHaptics) }
                add { HapticToggleRow("Bass Punch Boost", "Stronger low-frequency kick response for music haptics", punchBoost, { punchBoost = it; hapticQol.hapticPunchBoost = it }, hasHaptics) }
            })
        }
    }
}

@Composable
private fun HapticToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
    enabled: Boolean
) {
    val alpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.38f,
        animationSpec = SmoothSpring,
        label = "haptic_row_alpha"
    )

    ListItem(
        onClick = { if (enabled) onToggle(!checked) },
        content = {
            Column(modifier = Modifier.graphicsLayer { this.alpha = alpha }) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onToggle,
                enabled = enabled
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
// ── Whats New ───────────────────────────────────────────────────────────────

internal fun releaseImage(line: String): String? {
    val text = line.trim()
    val url = Regex("""!\s*\[.*?]\s*\((.*?)\)""").find(text)?.groupValues?.get(1)
        ?: Regex("""<img.*?src=["'](.*?)["']""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
        ?: text.takeIf { Regex("""https://\S+\.(gif|png|jpe?g|webp)(\?\S+)?""", RegexOption.IGNORE_CASE).matches(it) }
    return url?.takeIf { it.startsWith("https://", ignoreCase = true) }
}

@Composable
private fun ReleaseNotesBody(body: String) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        body.lineSequence().forEach { line ->
            val image = remember(line) { releaseImage(line) }
            if (image != null) {
                coil.compose.AsyncImage(model = image, contentDescription = "Release image",
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.fillMaxWidth())
            } else if (line.isNotBlank()) {
                Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun WhatsNewScreen(navController: androidx.navigation.NavController) {
    val releases by androidx.compose.runtime.produceState<List<com.lumen.audio.update.GitHubReleaseClient.ReleaseInfo>?>(initialValue = null) {
        withContext(Dispatchers.IO) {
            val client = com.lumen.audio.update.GitHubReleaseClient(
                com.lumen.audio.update.UpdateManager.GITHUB_OWNER,
                com.lumen.audio.update.UpdateManager.GITHUB_REPO
            )
            value = client.getAllReleases()
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            androidx.compose.material3.LargeTopAppBar(
                title = { Text("What's New") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.primary
                )
            )
        }
    ) { paddingValues ->
        if (releases == null) {
            Box(modifier = Modifier.fillMaxSize().padding(paddingValues), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (releases!!.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(paddingValues), contentAlignment = Alignment.Center) {
                Text("No releases found.", style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(top = 24.dp, bottom = 120.dp)
            ) {
                val groupedReleases = releases!!.groupBy { release ->
                    release.tagName.removePrefix("v").removePrefix("V").substringBefore('.')
                }

                groupedReleases.forEach { (majorVersion, majorReleases) ->
                    item(key = "header_$majorVersion") {
                        Text(
                            text = "Version $majorVersion Series",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)
                        )
                    }

                    itemsIndexed(majorReleases, key = { _, rel -> rel.tagName }) { _, release ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
                        ) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = getSettingsSegmentedShape(index = 0, count = 2),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                ListItem(
                                    headlineContent = {
                                        Text(
                                            text = release.tagName,
                                            style = MaterialTheme.typography.titleLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                                )
                            }

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = getSettingsSegmentedShape(index = 1, count = 2),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                val cleanedBody = release.changelog
                                    .replace(Regex("\\*\\*(.*?)\\*\\*"), "$1") // bold
                                    .replace(Regex("__(.*?)__"), "$1") // bold
                                    .replace(Regex("### (.*)"), "$1") // headers
                                    .replace(Regex("## (.*)"), "$1")
                                    .replace(Regex("# (.*)"), "$1")
                                    .trim()

                                ReleaseNotesBody(cleanedBody)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutScreen(
    navController: androidx.navigation.NavController,
    onCheckUpdate: () -> Unit,
    onWhatsNew: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    Scaffold(
        topBar = { SettingsDetailTopBar("About") { navController.popBackStack() } }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 120.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(16.dp))
            
            // Hero App Logo (Elegant Box)
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_applogo),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(72.dp)
                )
            }
            
            Spacer(modifier = Modifier.height(24.dp))
            
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )
            
            // Version Pills
            Row(
                modifier = Modifier.padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = BuildConfig.VERSION_NAME,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
            }
            
            // Action Buttons
            val updateContext = LocalContext.current
            val updatePrefs = remember(updateContext) { updateContext.getSharedPreferences("update_prefs", Context.MODE_PRIVATE) }
            var automaticUpdates by remember { mutableStateOf(!updatePrefs.getBoolean("update_check_disabled", false)) }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Check for updates automatically", Modifier.weight(1f))
                Switch(checked = automaticUpdates, onCheckedChange = {
                    automaticUpdates = it
                    updatePrefs.edit { putBoolean("update_check_disabled", !it) }
                })
            }
            androidx.compose.material3.ButtonGroup(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 32.dp)
            ) {
                Button(
                    onClick = onCheckUpdate,
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Icon(Icons.Rounded.Update, null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Updates", style = MaterialTheme.typography.labelLarge)
                }
                Button(
                    onClick = onWhatsNew,
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Icon(Icons.Rounded.Info, null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("What's New", style = MaterialTheme.typography.labelLarge)
                }
            }

            // System & Engine Specs 2x2 Grid (matching official 1.8.2)
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = "System & Engine Specs",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            )
            val targetSdk = remember(updateContext) { updateContext.applicationInfo.targetSdkVersion }
            val primaryAbi = remember { Build.SUPPORTED_ABIS.firstOrNull()?.uppercase() ?: "ARM64-V8A" }
            val is64Bit = remember { Build.SUPPORTED_64_BIT_ABIS.isNotEmpty() }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    AboutSpecCard("TARGET PLATFORM", "Android ${if (targetSdk >= 35) targetSdk - 20 else targetSdk}", "API $targetSdk", Modifier.weight(1f))
                    AboutSpecCard("AUDIO ENGINE", "ExoPlayer", "MEDIA3", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    AboutSpecCard("ARCHITECTURE", primaryAbi, if (is64Bit) "64-BIT" else "32-BIT", Modifier.weight(1f))
                    AboutSpecCard("DEVICE RUNTIME", "${Build.MANUFACTURER} ${Build.MODEL}", "API ${Build.VERSION.SDK_INT}", Modifier.weight(1f))
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            CreditsCard(onOpenUrl)
            com.lumen.audio.ui.settings.ReleaseAboutActions(
                onOpenUrl = onOpenUrl,
                onOpenLogs = { navController.navigate("developer_logs") }
            )
        }
    }
}

@Composable
private fun AboutSpecCard(
    eyebrow: String,
    value: String,
    badge: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = eyebrow,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    maxLines = 1
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// COMPOSE UI — COMPONENTS
// ═══════════════════════════════════════════════════════════════════════════════

@Composable
private fun SettingsHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 24.dp, bottom = 12.dp)
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SettingsGroupCard(items: List<@Composable () -> Unit>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
    ) {
        items.forEachIndexed { index, item ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = getSettingsSegmentedShape(index = index, count = items.size),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                item()
            }
        }
    }
}

private fun getSettingsSegmentedShape(index: Int, count: Int): androidx.compose.ui.graphics.Shape {
    val outer = 32.dp
    val inner = 4.dp
    return when {
        count <= 1 -> RoundedCornerShape(outer)
        index == 0 -> RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        index == count - 1 -> RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
        else -> RoundedCornerShape(inner)
    }
}

// ── Theme ────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ThemeRow(isDark: Boolean, onToggle: (Boolean) -> Unit) {
    ListItem(
        onClick = { onToggle(!isDark) },
        content = {
            Text(
                text = stringResource(R.string.setting_dark_mode),
                style = MaterialTheme.typography.bodyLarge
            )
        },
        trailingContent = { ThemeSwitch(isDark, onToggle) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun ThemeSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        thumbContent = {
            AnimatedContent(
                targetState = checked,
                transitionSpec = {
                    fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMedium)) togetherWith
                        fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium))
                },
                label = "theme_icon"
            ) { dark ->
                Icon(
                    imageVector = if (!dark) Icons.Default.WbSunny else Icons.Default.NightsStay,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize)
                )
            }
        }
    )
}



// ── Haptics ─────────────────────────────────────────────────────────────────

@Composable
private fun HapticsNotSupported() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.settings_haptics_not_supported),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun VibrationStrengthRow(
    value: Float, onValueChange: (Float) -> Unit, enabled: Boolean
) {
    val alpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.38f,
        animationSpec = SmoothSpring,
        label = "haptic_alpha"
    )

    ListItem(
        onClick = { /* Slider handles interaction */ },
        content = {
            Text(
                text = stringResource(R.string.setting_vibration_strength),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
            )
        },
        supportingContent = {
            Slider(
                value = value.coerceIn(0f, 100f),
                onValueChange = onValueChange,
                enabled = enabled,
                valueRange = 0f..100f,
                steps = 3,
                modifier = Modifier.fillMaxWidth()
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

// ── Wavy Divider ────────────────────────────────────────────────────────────

// ── Crossfade ───────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CrossfadeRow(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    automatic: Boolean,
    duration: Float,
    onDurationChange: (Float) -> Unit
) {
    ListItem(
        onClick = { onToggle(!enabled) },
        verticalAlignment = Alignment.CenterVertically,
        content = {
            Text(
                text = stringResource(R.string.setting_crossfade),
                style = MaterialTheme.typography.bodyLarge
            )
        },
        supportingContent = {
            Column {
                AnimatedContent(
                    targetState = when {
                        !enabled -> "Off"
                        automatic -> "Intelligent"
                        else -> "${duration.toInt()}s"
                    },
                    transitionSpec = {
                        fadeIn(spring(stiffness = Spring.StiffnessMedium)) togetherWith
                            fadeOut(spring(stiffness = Spring.StiffnessMedium))
                    },
                    label = "crossfade_label"
                ) { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                AnimatedVisibility(visible = enabled && !automatic) {
                    Slider(
                        value = duration,
                        onValueChange = onDurationChange,
                        enabled = enabled,
                        valueRange = 0f..12f,
                        steps = 11,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
        },
        trailingContent = { Switch(checked = enabled, onCheckedChange = onToggle) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

// ── Audio Focus ─────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AudioFocusRow(enabled: Boolean, onToggle: (Boolean) -> Unit) {
    ListItem(
        onClick = { onToggle(!enabled) },
        content = {
            Text(
                text = stringResource(R.string.setting_audio_focus),
                style = MaterialTheme.typography.bodyLarge
            )
        },
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_audio_focus),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        },
        trailingContent = { Switch(checked = enabled, onCheckedChange = onToggle) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

// ── Sleep Timer ─────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SleepTimerSection(
    endTime: Long, 
    mode: PlayerSharedViewModel.SleepTimerMode,
    onStart: (Int) -> Unit, 
    onCancel: () -> Unit,
    onSetEndOfSong: (Boolean) -> Unit
) {
    var showBottomSheet by remember { mutableStateOf(false) }

    val remaining by remember(endTime) {
        derivedStateOf { endTime - System.currentTimeMillis() }
    }

    Column {
        ListItem(
            onClick = { showBottomSheet = true },
            content = {
                Text(
                    text = stringResource(R.string.setting_sleep_timer),
                    style = MaterialTheme.typography.bodyLarge
                )
            },
            supportingContent = {
                val supportingText = when (mode) {
                    PlayerSharedViewModel.SleepTimerMode.OFF -> stringResource(R.string.setting_sleep_timer_off)
                    PlayerSharedViewModel.SleepTimerMode.END_OF_SONG -> "Stop at end of current song"
                    PlayerSharedViewModel.SleepTimerMode.END_OF_QUEUE -> "Stop at end of queue"
                    PlayerSharedViewModel.SleepTimerMode.CUSTOM -> {
                        if (remaining > 0) "${remaining / 60000} min remaining"
                        else stringResource(R.string.setting_sleep_timer_off)
                    }
                }
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            leadingContent = {
                Icon(
                    painter = painterResource(R.drawable.ic_timer),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            },
            trailingContent = {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
        )

        if (showBottomSheet) {
            SleepTimerBottomSheet(
                onDismissRequest = { showBottomSheet = false },
                sleepTimerEndTime = endTime,
                sleepTimerMode = mode,
                onStartTimer = { mins ->
                    onStart(mins)
                },
                onCancelTimer = {
                    onCancel()
                },
                onSetEndOfSong = { enable ->
                    onSetEndOfSong(enable)
                }
            )
        }
    }
}

// ── Library ─────────────────────────────────────────────────────────────────

@Composable
private fun LibrarySourceHeader() {
    ListItem(
        headlineContent = {
            Text(
                text = stringResource(R.string.setting_music_source),
                style = MaterialTheme.typography.bodyLarge
            )
        },
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_folder_open),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LibraryPathRow(path: String, onRemove: ((String) -> Unit)?) {
    ListItem(
        onClick = { },
        content = {
            Text(
                text = path.substringAfterLast(":"),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingContent = {
            Icon(
                painter = painterResource(
                    if (onRemove != null) R.drawable.ic_folder_music else R.drawable.ic_folder_open
                ),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        },
        trailingContent = if (onRemove != null) {
            {
                Text(
                    text = "Remove",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onRemove(path) }
                        .padding(8.dp)
                )
            }
        } else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AddMorePathRow(onClick: () -> Unit) {
    ListItem(
        onClick = onClick,
        content = {
            Text(
                text = stringResource(R.string.setting_add_more_path),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary
            )
        },
        leadingContent = {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

// ── Storage ─────────────────────────────────────────────────────────────────

@Composable
private fun DownloadFolderRow(path: String?, onClick: () -> Unit) {
    ListItem(
        onClick = onClick,
        content = {
            Column {
                Text(
                    text = "Download Location",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = path ?: "Not Set",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_folder_open),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun CacheSizeRow(
    title: String,
    currentSize: String, // from calculation, e.g. "120 MB"
    maxSize: Int,
    onMaxSizeChange: (Int) -> Unit,
    onClear: () -> Unit
) {
    var showDialog by remember { mutableStateOf(false) }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("Max $title Size") },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    listOf(100, 500, 1024, 2048, 0).forEach { sizeOption ->
                        val text = if (sizeOption == 0) "Unlimited" else if (sizeOption >= 1024) "${sizeOption / 1024} GB" else "$sizeOption MB"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onMaxSizeChange(sizeOption)
                                    showDialog = false
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = (maxSize == sizeOption),
                                onClick = {
                                    onMaxSizeChange(sizeOption)
                                    showDialog = false
                                }
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(text = text, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Extract numerical value roughly to show progress
    val currentBytes = parseCacheSize(currentSize)
    val maxBytes = if (maxSize == 0) 0L else maxSize * 1024L * 1024L
    val progress = if (maxBytes > 0) (currentBytes.toFloat() / maxBytes).coerceIn(0f, 1f) else 0f

    ListItem(
        onClick = { showDialog = true },
        content = {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AnimatedContent(
                        targetState = currentSize,
                        transitionSpec = {
                            fadeIn(spring(stiffness = Spring.StiffnessMedium)) togetherWith
                                fadeOut(spring(stiffness = Spring.StiffnessMedium))
                        },
                        label = "cache_size"
                    ) { size ->
                        Text(
                            text = size,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    
                    val maxText = if (maxSize == 0) "Unlimited" else if (maxSize >= 1024) "${maxSize / 1024} GB" else "$maxSize MB"
                    Text(
                        text = "Max: $maxText",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (maxBytes > 0) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(50)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                }
            }
        },
        trailingContent = {
            IconButton(onClick = onClear) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Clear Cache",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

// Very basic string parsing for cache size
private fun parseCacheSize(sizeStr: String): Long {
    try {
        val split = sizeStr.trim().split(" ")
        if (split.size != 2) return 0L
        val value = split[0].toFloatOrNull() ?: return 0L
        val unit = split[1].uppercase()
        return when (unit) {
            "KB" -> (value * 1024).toLong()
            "MB" -> (value * 1024 * 1024).toLong()
            "GB" -> (value * 1024 * 1024 * 1024).toLong()
            "B" -> value.toLong()
            else -> 0L
        }
    } catch (e: Exception) {
        return 0L
    }
}

@Composable
private fun SongCacheSizeRow(
    cacheSize: String,
    maxSize: Int,
    onMaxSizeChange: (Int) -> Unit,
    onClear: () -> Unit
) {
    CacheSizeRow(
        title = "Song Cache",
        currentSize = cacheSize,
        maxSize = maxSize,
        onMaxSizeChange = onMaxSizeChange,
        onClear = onClear
    )
}

@Composable
private fun ImageCacheSizeRow(
    cacheSize: String,
    maxSize: Int,
    onMaxSizeChange: (Int) -> Unit,
    onClear: () -> Unit
) {
    CacheSizeRow(
        title = "Image Cache",
        currentSize = cacheSize,
        maxSize = maxSize,
        onMaxSizeChange = onMaxSizeChange,
        onClear = onClear
    )
}

// ── Credits ─────────────────────────────────────────────────────────────────

@Composable
private fun CreditsCard(onOpenUrl: (String) -> Unit) {
    val maintainer = UpdateManager.GITHUB_OWNER
    val profileUrl = "https://github.com/$maintainer"
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            coil.compose.AsyncImage(
                model = "$profileUrl.png",
                contentDescription = null,
                error = painterResource(R.drawable.ic_github),
                modifier = Modifier.size(80.dp).clip(CircleShape),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop
            )
            Text(
                text = "@$maintainer",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 16.dp)
            )
            Text(
                text = "Lumen maintainer",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
            OutlinedButton(
                onClick = { onOpenUrl(profileUrl) },
                modifier = Modifier.padding(top = 16.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_github),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("GitHub profile")
            }
        }
    }
}

// ── App Logo ────────────────────────────────────────────────────────────────

@Composable
private fun AppLogoSection(isLandscape: Boolean) {
    val iconSize by animateDpAsState(
        targetValue = if (isLandscape) 160.dp else 250.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "logo_size"
    )
    val fontSize by animateFloatAsState(
        targetValue = if (isLandscape) 32f else 44f,
        animationSpec = SmoothSpring,
        label = "logo_text_size"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (isLandscape) 8.dp else 16.dp, bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_applogo),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(iconSize)
        )
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.displayLarge,
            color = MaterialTheme.colorScheme.primary,
            fontSize = fontSize.sp,
            letterSpacing = 0.sp
        )
        Text(
            text = "Lumen Audio",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeMusicLoginDialog(
    accountViewModel: com.lumen.audio.viewmodel.AccountViewModel,
    onDismissRequest: () -> Unit,
    onLoginSuccess: (String) -> Unit
) {
    val context = LocalContext.current
    var showManualCookieSheet by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text("Cancel", color = MaterialTheme.colorScheme.primary)
            }
        },
        title = {
            Text(
                text = "Log In to YouTube Music",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.7f).heightIn(max = 420.dp)) {
                Text(
                    text = "Sign in to access your real playlists, library, and personalized interests.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 8.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                TextButton(onClick = { showManualCookieSheet = true }, modifier = Modifier.align(Alignment.End)) {
                    Text("Manual cookie sign-in")
                }
                
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                ) {
                    AndroidView(
                        factory = { context ->
                            WebView(context).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.userAgentString = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
                                
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        val cookieManager = CookieManager.getInstance()
                                        val cookies = cookieManager.getCookie("https://music.youtube.com")
                                        if (cookies != null && cookies.contains("SAPISID") && cookies.contains("HSID")) {
                                            onLoginSuccess(cookies)
                                        }
                                    }
                                }
                                
                                // Load Google login continuing to YouTube Music
                                loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&passive=true&continue=https://music.youtube.com/")
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        },
        shape = RoundedCornerShape(28.dp),
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.systemBarsPadding().imePadding().padding(horizontal = 24.dp)
    )

    if (showManualCookieSheet) {
        com.lumen.audio.ui.explore.YouTubeManualCookieSheet(
            accountViewModel = accountViewModel,
            onDismissRequest = { showManualCookieSheet = false },
            onLoginSuccess = {
                onLoginSuccess(com.lumen.audio.data.innertube.AccountManager.getAuthCookie(context).orEmpty())
            }
        )
    }
}

// ── Feedback & Bug Reports ──────────────────────────────────────────────────

@Composable
private fun FeedbackScreen(navController: androidx.navigation.NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val debugInfo = remember {
        """
        Device: ${Build.MANUFACTURER} ${Build.MODEL}
        Android: ${Build.VERSION.RELEASE}
        SDK: ${Build.VERSION.SDK_INT}
        App Version: ${BuildConfig.VERSION_NAME}
        """.trimIndent()
    }

    Scaffold(
        topBar = { SettingsDetailTopBar("Feedback & Bug Reports") { navController.popBackStack() } }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 120.dp)
        ) {
            SettingsHeader("Report & Request")
            SettingsGroupCard(
                items = listOf(
                    {
                        ListItem(
                            headlineContent = { Text("Report a Bug", style = MaterialTheme.typography.bodyLarge) },
                            supportingContent = { Text("Open GitHub with pre-filled device information", style = MaterialTheme.typography.bodyMedium) },
                            leadingContent = { Icon(Icons.Rounded.BugReport, null, tint = MaterialTheme.colorScheme.error) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable {
                                val title = URLEncoder.encode("[Bug] ", "UTF-8")
                                val body = URLEncoder.encode("## Description\n\n\n## Device Information\n$debugInfo\n\n## Steps to Reproduce\n1.\n2.\n3.\n", "UTF-8")
                                val url = "https://github.com/thynomex/lumen/issues/new?title=$title&body=$body"
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                        )
                    },
                    {
                        ListItem(
                            headlineContent = { Text("Request Feature", style = MaterialTheme.typography.bodyLarge) },
                            supportingContent = { Text("Suggest a new feature for Lumen", style = MaterialTheme.typography.bodyMedium) },
                            leadingContent = { Icon(Icons.Rounded.OpenInNew, null, tint = MaterialTheme.colorScheme.primary) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable {
                                val title = URLEncoder.encode("[Feature] ", "UTF-8")
                                val body = URLEncoder.encode("## Feature Description\n\n\n## Why is this needed?\n\n", "UTF-8")
                                val url = "https://github.com/thynomex/lumen/issues/new?title=$title&body=$body"
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                        )
                    }
                )
            )

            SettingsHeader("Debug Information")
            SettingsGroupCard(
                items = listOf(
                    {
                        ListItem(
                            headlineContent = { Text("Developer Logger", style = MaterialTheme.typography.bodyLarge) },
                            supportingContent = { Text("Live on-device logcat viewer with Android Studio style filters", style = MaterialTheme.typography.bodyMedium) },
                            leadingContent = { Icon(Icons.Rounded.Terminal, null, tint = MaterialTheme.colorScheme.primary) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable {
                                navController.navigate("developer_logs")
                            }
                        )
                    },
                    {
                        ListItem(
                            headlineContent = { Text("Copy Debug Information", style = MaterialTheme.typography.bodyLarge) },
                            supportingContent = { Text("Copy device & app version to clipboard", style = MaterialTheme.typography.bodyMedium) },
                            leadingContent = { Icon(Icons.Rounded.ContentCopy, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable {
                                val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = ClipData.newPlainText("Debug Info", debugInfo)
                                clipboardManager.setPrimaryClip(clip)
                            }
                        )
                    },
                    {
                        ListItem(
                            headlineContent = { Text("Export Logs", style = MaterialTheme.typography.bodyLarge) },
                            supportingContent = { Text("Share raw debug logs to attach to an issue", style = MaterialTheme.typography.bodyMedium) },
                            leadingContent = { Icon(Icons.Rounded.Description, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable {
                                scope.launch {
                                    val file = com.lumen.audio.util.LogExportHelper.exportLogsToFile(
                                        context = context,
                                        additionalInfo = debugInfo
                                    )
                                    if (file != null) {
                                        com.lumen.audio.util.LogExportHelper.shareLogFile(context, file)
                                    } else {
                                        SnackbarController.showMessage("Could not export logs")
                                    }
                                }
                            }
                        )
                    }
                )
            )
        }
    }
}
