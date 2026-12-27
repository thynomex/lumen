@file:Suppress("DEPRECATION")

package com.codetrio.spatialflow.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.codetrio.spatialflow.domain.error.EmptyResult
import com.codetrio.spatialflow.domain.error.HapticError
import com.codetrio.spatialflow.domain.error.Result
import com.codetrio.spatialflow.util.haptics.HapticPlayout
import com.codetrio.spatialflow.util.haptics.HapticSettings
import com.codetrio.spatialflow.util.haptics.MusicHaptics
import com.codetrio.spatialflow.util.haptics.Pulse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal data class DeviceHapticCapabilities(
    val hasVibrator: Boolean,
    val hasAmplitudeControl: Boolean,
    val resonantFrequencyHz: Float,
    val supportedPrimitivesList: List<String>,
)

/** Adapts Lumen's player feedback to both decoded PCM and the optional post-EQ tap. */
class PlayerHapticManager(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val motor = vibrator(app)?.takeIf { it.hasVibrator() }
    private val lifecycle = ProcessLifecycleOwner.get().lifecycle
    private val power = app.getSystemService(PowerManager::class.java)
    private val scope = CoroutineScope(Dispatchers.Default)
    @Volatile private var playout = HapticPlayout(null)
    private val motorLock = Any()
    private var lastOutputUntil = 0L
    @Volatile private var settings = prefs.hapticSettings()
    @Volatile private var released = false
    @Volatile var musicAllowed = false
        private set
    @Volatile var eqBassTransientMultiplier = 1f
    @Volatile var eqMidTransientMultiplier = 1f
    @Volatile var loudnessTransientMultiplier = 1f
    @Volatile var playbackSpeedFactor = 1f
    var onHapticsEnabledChangedListener: (() -> Unit)? = null

    // Neither source owns its array after returning. Claim bounded storage without waiting for
    // a worker or a vibrator call, discarding a frame if the consumer falls behind.
    private class Block {
        val busy = AtomicBoolean(false)
        val samples = FloatArray(2048)
        var count = 0
        var rate = 0
        lateinit var playout: HapticPlayout
        var atMs = 0L
        var postEq = false
    }
    private val pool = Array(3) { Block() }
    private val blocks = Channel<Block>(Channel.CONFLATED, onUndeliveredElement = { it.busy.set(false) })

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = updateAvailability()
    }
    private val lifecycleObserver = LifecycleEventObserver { _, _ -> updateAvailability() }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { preferences, key ->
        if (key == null || key.startsWith("haptic") || key == STRENGTH) {
            settings = preferences.hapticSettings()
            updateAvailability()
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        lifecycle.addObserver(lifecycleObserver)
        ContextCompat.registerReceiver(app, powerReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        updateAvailability()
        scope.launch {
            val analyzer = MusicHaptics()
            var source: HapticPlayout? = null
            for (block in blocks) {
                try {
                    val now = SystemClock.elapsedRealtime()
                    if (!valid(block, now)) continue
                    if (block.playout !== source) {
                        analyzer.reset()
                        source = block.playout
                    }
                    val config = settings
                    // The visualizer has already applied the device's EQ and loudness.
                    val pulse = analyzer.analyze(
                        block.samples, block.count, block.rate, now, config.mode, playbackSpeedFactor,
                        if (block.postEq) 1f else eqBassTransientMultiplier * loudnessTransientMultiplier,
                        if (block.postEq) 1f else eqMidTransientMultiplier * loudnessTransientMultiplier,
                    ) ?: continue
                    synchronized(motorLock) {
                        if (valid(block, SystemClock.elapsedRealtime()) && motor != null) {
                            val amplitude = pulse.amplitude(settings.strength, settings.punchBoost, analyzer.level)
                            if (motor.play(pulse, amplitude)) lastOutputUntil = now + pulse.durationMs
                        }
                    }
                } finally {
                    block.busy.set(false)
                }
            }
        }
    }

    private fun updateAvailability() {
        val allowed = !released && motor != null && settings.allowsMusic(
            foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
            interactive = power?.isInteractive != false,
            powerSave = power?.isPowerSaveMode == true,
        )
        if (musicAllowed == allowed) return
        musicAllowed = allowed
        if (!allowed) setPlaybackSession(null)
        onHapticsEnabledChangedListener?.invoke()
    }

    fun setHapticsEnabled(enabled: Boolean) {
        if (released || enabled == settings.enabled) return
        settings = settings.copy(enabled = enabled)
        updateAvailability()
    }

    fun setPlaybackSession(sessionId: Int?) {
        if (playout.sessionId != sessionId) resetPlayoutState(sessionId)
    }

    fun resetPlayoutState(sessionId: Int? = playout.sessionId) {
        playout = HapticPlayout(sessionId)
        synchronized(motorLock) {
            if (lastOutputUntil > SystemClock.elapsedRealtime()) runCatching { motor?.cancel() }
            lastOutputUntil = 0L
        }
    }

    private fun valid(block: Block, now: Long): Boolean =
        musicAllowed && playout.accepts(block.playout, block.postEq, block.atMs, now)

    internal fun decodedSource(): HapticPlayout? {
        if (!musicAllowed) return null
        return playout.takeIf { it.acceptsDecoded(SystemClock.elapsedRealtime()) }
    }

    internal fun ingestPcmBlock(
        samples: FloatArray,
        count: Int,
        sampleRate: Int,
        source: HapticPlayout,
        postEq: Boolean = false,
    ) {
        if (!musicAllowed || count !in 1..samples.size || sampleRate <= 0) return
        val now = SystemClock.elapsedRealtime()
        if (!playout.accepts(source, postEq, now, now)) return
        if (postEq) source.markTap(now)
        val block = pool.firstOrNull { it.busy.compareAndSet(false, true) } ?: return
        block.playout = source
        block.atMs = now
        block.postEq = postEq
        block.count = minOf(count, block.samples.size)
        block.rate = sampleRate
        samples.copyInto(block.samples, 0, count - block.count, count)
        if (blocks.trySend(block).isFailure) block.busy.set(false)
    }

    internal fun ingestVisualizerPcm(samples: FloatArray, count: Int, sampleRate: Int, sessionId: Int) {
        val source = playout
        if (source.sessionId == sessionId) ingestPcmBlock(samples, count, sampleRate, source, postEq = true)
    }

    fun release() {
        if (released) return
        released = true
        onHapticsEnabledChangedListener = null
        musicAllowed = false
        resetPlayoutState(null)
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        lifecycle.removeObserver(lifecycleObserver)
        app.unregisterReceiver(powerReceiver)
        blocks.cancel()
        scope.cancel()
    }

    companion object {
        const val KEY_HAPTICS_ENABLED = "haptics_enabled"
        private const val PREFS_NAME = "AppSettings"
        private const val STRENGTH = "vibration_strength"
        private val lastDetentMs = AtomicLong(-1_000L)

        private fun SharedPreferences.hapticSettings() = HapticSettings(
            enabled = getBoolean(KEY_HAPTICS_ENABLED, false),
            strength = (getFloat(STRENGTH, 80f) / 100f).coerceIn(0f, 1f),
            mode = getString("haptic_audio_mode", "full") ?: "full",
            punchBoost = getBoolean("haptic_punch_boost", true),
            pauseInBackground = getBoolean("haptic_pause_background", true),
            batterySaver = getBoolean("haptic_battery_saver", true),
        )

        private fun vibrator(context: Context): Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            context.getSystemService(Vibrator::class.java)
        }

        internal suspend fun getDeviceCapabilitiesAsync(context: Context) = withContext(Dispatchers.Default) {
            val motor = vibrator(context)
            val primitives = if (motor != null && Build.VERSION.SDK_INT >= 31) {
                val support = motor.arePrimitivesSupported(
                    VibrationEffect.Composition.PRIMITIVE_CLICK,
                    VibrationEffect.Composition.PRIMITIVE_THUD,
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                )
                listOf("Click", "Thud", "Tick").filterIndexed { i, _ -> support.getOrNull(i) == true }
            } else emptyList()
            DeviceHapticCapabilities(
                hasVibrator = motor?.hasVibrator() == true,
                hasAmplitudeControl = Build.VERSION.SDK_INT >= 26 && motor?.hasAmplitudeControl() == true,
                resonantFrequencyHz = if (Build.VERSION.SDK_INT >= 34) motor?.resonantFrequency ?: Float.NaN else Float.NaN,
                supportedPrimitivesList = primitives,
            )
        }

        private fun Vibrator.play(pulse: Pulse, amplitude: Int, groove: Boolean = false): Boolean {
            if (amplitude <= 0) return false
            return try {
                if (groove) {
                    val timings = longArrayOf(0, 42, 208, 20, 230, 42, 208, 20)
                    if (Build.VERSION.SDK_INT >= 26) {
                        val soft = maxOf(1, amplitude / 2)
                        val amps = intArrayOf(0, amplitude, 0, soft, 0, amplitude, 0, soft)
                        vibrate(VibrationEffect.createWaveform(timings, amps, -1))
                    } else vibrate(timings, -1)
                } else if (Build.VERSION.SDK_INT >= 26) {
                    vibrate(VibrationEffect.createOneShot(pulse.durationMs, amplitude))
                } else vibrate(pulse.durationMs)
                true
            } catch (_: RuntimeException) {
                false
            }
        }

        fun triggerSliderTick(context: Context) = triggerInteractionHaptic(context, "haptic_slider_ticks")

        fun triggerInteractionHaptic(context: Context, preferenceKey: String) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_HAPTICS_ENABLED, false) || !prefs.getBoolean("haptic_ui_feedback", true) ||
                !prefs.getBoolean(preferenceKey, true)) return
            val pulse = when (preferenceKey) {
                "haptic_slider_ticks" -> {
                    val now = SystemClock.elapsedRealtime()
                    val previous = lastDetentMs.get()
                    if (now - previous < 35L || !lastDetentMs.compareAndSet(previous, now)) return
                    Pulse.DETENT
                }
                "haptic_favorite" -> Pulse.FAVORITE
                else -> Pulse.CONTROL
            }
            dispatch(context, pulse)
        }

        fun triggerTestKick(context: Context) = dispatch(context, Pulse.KICK)
        fun triggerTestBeatPattern(context: Context) = dispatch(context, Pulse.KICK, groove = true)
        fun triggerTestSliderTick(context: Context) = dispatch(context, Pulse.DETENT)

        private fun dispatch(context: Context, pulse: Pulse, groove: Boolean = false): EmptyResult<HapticError> {
            val settings = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).hapticSettings()
            if (settings.strength <= 0f) return Result.Error(HapticError.STRENGTH_MUTED)
            val power = context.getSystemService(PowerManager::class.java)
            if (settings.batterySaver && power?.isPowerSaveMode == true) return Result.Error(HapticError.BATTERY_SAVER_ACTIVE)
            if (settings.pauseInBackground && power?.isInteractive == false) return Result.Error(HapticError.BACKGROUND_PAUSED)
            val motor = vibrator(context)
            if (motor == null || !motor.hasVibrator()) return Result.Error(HapticError.NO_VIBRATOR)
            val amplitude = pulse.amplitude(settings.strength, settings.punchBoost)
            return if (motor.play(pulse, amplitude, groove)) Result.Success(Unit) else Result.Error(HapticError.DISPATCH_FAILED)
        }
    }
}
