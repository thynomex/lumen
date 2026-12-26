package com.lumen.audio.ui

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import com.lumen.audio.service.dsp.FiveBandPreset
import com.lumen.audio.ui.theme.observeKey
import com.lumen.audio.ui.components.BalanceChannelMeter
import com.lumen.audio.ui.components.LoudnessRingIndicator
import com.lumen.audio.ui.components.ReverbRoomVisualizer
import com.lumen.audio.ui.components.Spatial8DVisualizer
import com.lumen.audio.ui.components.SpeedDialVisualizer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lumen.audio.MainActivity
import com.lumen.audio.service.dsp.CustomEqPreset
import com.lumen.audio.service.dsp.CustomEqPresetStore
import com.lumen.audio.service.dsp.ReverbSpace
import com.lumen.audio.service.dsp.DspBands
import com.lumen.audio.service.dsp.DspConfig
import com.lumen.audio.service.dsp.DspPreferences
import com.lumen.audio.service.dsp.DspPreset
import com.lumen.audio.service.dsp.EqMode
import com.lumen.audio.service.dsp.EqFilter
import com.lumen.audio.service.dsp.ReplayGainMode
import com.lumen.audio.service.dac.UsbDacManager
import com.lumen.audio.ui.theme.LumenTheme
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

enum class EffectGroup(val title: String, val caption: String) {
    EQUALIZATION("Equalization", "Graphic EQ, parametric filters and AutoEQ"),
    DYNAMICS("Dynamics", "ReplayGain and loudness"),
    ENHANCERS("Enhancers", "Bass boost and device equalizer"),
    SPATIAL("Spatial audio", "8D, binaural audio and reverb"),
    PLAYBACK("Playback effects", "Balance, speed and pitch")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DspControls(group: EffectGroup, onLiveChange: (DspConfig) -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(DspPreferences.PREFS_NAME, android.content.Context.MODE_PRIVATE) }
    val presetStore = remember(preferences) { CustomEqPresetStore(preferences) }
    var customPresets by remember(presetStore) { mutableStateOf(presetStore.list()) }
    var saveDialog by rememberSaveable { mutableStateOf(false) }
    var presetName by rememberSaveable { mutableStateOf("") }
    var presetError by remember { mutableStateOf<String?>(null) }
    val settings = remember(preferences) { mutableStateOf(DspPreferences.load(preferences)) }
    val latestLiveChange = rememberUpdatedState(onLiveChange)
    val scope = rememberCoroutineScope()
    val writer = remember(preferences, scope) {
        DebouncedPreferenceWrites(scope) { DspPreferences.save(preferences, settings.value) }
    }
    val read = remember { { settings.value } }
    val update = remember(writer) {
        { transform: (DspConfig) -> DspConfig ->
            val next = transform(settings.value).sanitized()
            settings.value = next
            latestLiveChange.value(next)
            writer.set("dsp", 1)
        }
    }
    DisposableEffect(preferences, writer) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (DspPreferences.isDspKey(key)) settings.value = DspPreferences.load(preferences)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            preferences.unregisterOnSharedPreferenceChangeListener(listener)
            writer.flush()
        }
    }
    if (saveDialog) {
        AlertDialog(onDismissRequest = { saveDialog = false }, title = { Text("Save EQ Preset") },
            text = { Column {
                OutlinedTextField(value = presetName, onValueChange = { presetName = it.take(48); presetError = null }, label = { Text("Preset name") }, singleLine = true)
                presetError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(onClick = {
                val config = read()
                if (presetStore.save(CustomEqPreset.from(presetName, config))) {
                    customPresets = presetStore.list(); saveDialog = false
                } else presetError = "Enter a name. Up to 32 presets can be saved."
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { saveDialog = false }) { Text("Cancel") } })
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 16.dp)) {
        if (group == EffectGroup.DYNAMICS) DspCard("ReplayGain", "Track and album modes use local tags in place of volume normalization.") {
            val gain = read().replayGain
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReplayGainMode.entries.forEach { mode ->
                    FilterChip(selected = mode == gain.mode, label = { Text(mode.label) },
                        onClick = { update { it.copy(replayGain = it.replayGain.copy(mode = mode)) } })
                }
            }
            if (gain.mode != ReplayGainMode.OFF) {
                DspSwitch("Prevent clipping", read, { it.replayGain.preventClipping }) { enabled ->
                    update { it.copy(replayGain = it.replayGain.copy(preventClipping = enabled)) }
                }
                DspSlider("Preamp", "dB", -12f..12f, read, { it.replayGain.preampDb }, { true }, writer::flush) { value ->
                    update { it.copy(replayGain = it.replayGain.copy(preampDb = value)) }
                }
                DspSlider("Untagged audio", "dB", -12f..12f, read, { it.replayGain.untaggedDb }, { true }, writer::flush) { value ->
                    update { it.copy(replayGain = it.replayGain.copy(untaggedDb = value)) }
                }
            }
        }
        if (group == EffectGroup.SPATIAL) DspCard("Multi-Space Reverb", "Choose a space and adjust its wet mix and decay.") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReverbSpace.entries.forEach { space ->
                    FilterChip(selected = read().reverb.space == space,
                        onClick = { update { it.copy(reverb = it.reverb.copy(space = space, wet = space.wet)) } },
                        label = { Text(space.name.lowercase().replaceFirstChar { it.titlecase() }) })
                }
            }
            DspSlider("Wet Mix", "", 0f..0.75f, read, { it.reverb.wet }, { it.reverb.space != ReverbSpace.OFF }, writer::flush) { value -> update { it.copy(reverb = it.reverb.copy(wet = value)) } }
            DspSlider("Decay", "", 0f..1f, read, { it.reverb.decay }, { it.reverb.space != ReverbSpace.OFF }, writer::flush) { value -> update { it.copy(reverb = it.reverb.copy(decay = value)) } }
        }
        if (group == EffectGroup.SPATIAL) DspCard("Real-Time 8D Spatial Audio", "Instant real-time DSP. No conversion wait for streams or local files.") {
            DspSwitch("Enable real-time 8D", read, { it.realtime8D.enabled }) { enabled -> update { it.copy(realtime8D = it.realtime8D.copy(enabled = enabled)) } }
            DspSlider("Orbit speed", "Hz", 0.05f..0.5f, read, { it.realtime8D.speedHz }, { it.realtime8D.enabled }, writer::flush) { value -> update { it.copy(realtime8D = it.realtime8D.copy(speedHz = value)) } }
            DspSlider("Orbit depth", "", 0f..1f, read, { it.realtime8D.depth }, { it.realtime8D.enabled }, writer::flush) { value -> update { it.copy(realtime8D = it.realtime8D.copy(depth = value)) } }
            DspSlider("Room ambience", "", 0f..0.6f, read, { it.realtime8D.reverbWet }, { it.realtime8D.enabled }, writer::flush) { value -> update { it.copy(realtime8D = it.realtime8D.copy(reverbWet = value)) } }
        }
        if (group == EffectGroup.SPATIAL) DspCard("Binaural Spatializer & Crossfeed", "Headphone stereo width, ear delay and a soft head-shadow filter.") {
            DspSwitch("Enable binaural spatializer", read, { it.binaural.enabled }) { enabled -> update { it.copy(binaural = it.binaural.copy(enabled = enabled)) } }
            DspSwitch("Crossfeed", read, { it.binaural.crossfeedEnabled }) { enabled -> update { it.copy(binaural = it.binaural.copy(crossfeedEnabled = enabled)) } }
            DspSlider("Strength", "", 0f..1f, read, { it.binaural.strength }, { it.binaural.enabled }, writer::flush) { value -> update { it.copy(binaural = it.binaural.copy(strength = value)) } }
            DspSlider("Room size", "", 0f..1f, read, { it.binaural.roomSize }, { it.binaural.enabled }, writer::flush) { value -> update { it.copy(binaural = it.binaural.copy(roomSize = value)) } }
        }
        if (group == EffectGroup.EQUALIZATION) DspCard("Equalizer", "Select a layout or tune a headphone profile.") {
            val bank = read().bands
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EqMode.entries.forEach { mode ->
                    FilterChip(selected = bank.mode == mode, label = { Text(mode.label) },
                        onClick = { update { it.copy(bands = it.bands.withMode(mode)) } })
                }
            }
            AutoEqPicker { preset -> update(preset::applyTo) }
            DspSwitch("Enable equalizer", read, { it.eqEnabled }) { enabled -> update { it.copy(eqEnabled = enabled) } }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DspPreset.entries.forEach { preset ->
                    DspPresetChip(preset, read) { update(preset::applyTo) }
                }
            }
            Text("Custom EQ Presets", style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = { presetName = ""; presetError = null; saveDialog = true }) { Text("Save Preset") }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                customPresets.forEach { preset ->
                    FilterChip(selected = preset.matches(read()),
                        onClick = { update(preset::applyTo) },
                        label = { Text(preset.name) },
                        trailingIcon = { IconButton(onClick = {
                            presetStore.delete(preset.name); customPresets = presetStore.list()
                        }, modifier = Modifier.size(32.dp)) {
                            Icon(androidx.compose.material.icons.Icons.Default.Delete, contentDescription = "Delete " + preset.name)
                        } })
                }
            }
            DspSlider("Preamp", "dB", -12f..12f, read, { it.preampDb }, { it.eqEnabled }, writer::flush) { value -> update { it.copy(preampDb = value) } }
            var showQuality by rememberSaveable { mutableStateOf(false) }
            if (bank.mode != EqMode.PARAMETRIC) {
                TextButton(onClick = { showQuality = !showQuality }) { Text(if (showQuality) "Hide Q controls" else "Show Q controls") }
            }
            val order = remember(bank.mode) {
                if (bank.mode == EqMode.PARAMETRIC) (0 until bank.size).toList()
                else (0 until bank.size).sortedBy(bank::frequency)
            }
            for (band in order) {
                val parametric = bank.mode == EqMode.PARAMETRIC
                val label = if (parametric) "Band ${band + 1}" else "${bank.frequency(band).toInt()} Hz"
                if (parametric) {
                    Text(label, style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EqFilter.entries.forEach { filter ->
                            FilterChip(selected = bank.filter(band) == filter, label = { Text(filter.label) },
                                onClick = { update { it.copy(bands = it.bands.withFilter(band, filter)) } })
                        }
                    }
                    DspSlider("Frequency", "Hz", 20f..20000f, read, { it.bands.frequency(band) }, { it.eqEnabled }, writer::flush) { value ->
                        update { it.copy(bands = it.bands.withFrequency(band, value)) }
                    }
                }
                DspSlider(if (parametric) "Gain" else label, "dB", -12f..12f, read, { it.bands.gainDb(band) }, { it.eqEnabled }, writer::flush) { value ->
                    update { it.copy(bands = it.bands.withGain(band, value)) }
                }
                if (parametric || showQuality) DspSlider("$label Q", "", 0.1f..10f, read, { it.bands.q(band) }, { it.eqEnabled }, writer::flush) { value ->
                    update { it.copy(bands = it.bands.withQ(band, value)) }
                }
            }
        }
    }
}

@Composable
private fun DspCard(title: String, subtitle: String, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
private fun DspSwitch(label: String, read: () -> DspConfig, select: (DspConfig) -> Boolean, onChange: (Boolean) -> Unit) {
    val enabled by remember(read, select) { derivedStateOf { select(read()) } }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = enabled, onCheckedChange = onChange)
    }
}

@Composable
private fun DspPresetChip(preset: DspPreset, read: () -> DspConfig, onClick: () -> Unit) {
    val selected by remember(preset, read) { derivedStateOf {
        preset.matches(read())
    } }
    FilterChip(selected = selected, onClick = onClick, label = { Text(preset.displayName) })
}

@Composable
private fun DspSlider(
    label: String,
    unit: String,
    range: ClosedFloatingPointRange<Float>,
    read: () -> DspConfig,
    select: (DspConfig) -> Float,
    isEnabled: (DspConfig) -> Boolean,
    onFinished: () -> Unit,
    onChange: (Float) -> Unit
) {
    val value by remember(read, select) { derivedStateOf { select(read()) } }
    val enabled by remember(read, isEnabled) { derivedStateOf { isEnabled(read()) } }
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text("%.2f %s".format(java.util.Locale.ROOT, value, unit), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, onValueChangeFinished = onFinished, valueRange = range, enabled = enabled)
    }
}

@Composable
fun EffectsScreenEntryPoint(
    viewmodel: PlayerSharedViewModel = viewModel()
) {
    val locked by UsbDacManager.processingLocked.collectAsStateWithLifecycle()
    if (locked) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(24.dp)) {
            Text("Audio Effects", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(24.dp))
            DspCard("USB bit-perfect playback", "Audio processing is off. Disconnect the DAC or turn off bit-perfect playback to edit effects.") {}
        }
        return
    }
    // Observe processing states
    val isProcessing by viewmodel.isProcessingFlow.collectAsStateWithLifecycle()
    val processingProgress by viewmodel.processingProgressFlow.collectAsStateWithLifecycle()

    // Observe enables
    val is8DEnabled by viewmodel.is8DEnabledFlow.collectAsStateWithLifecycle()
    val isBassEnabled by viewmodel.isBassEnabledFlow.collectAsStateWithLifecycle()
    val isReverbEnabled by viewmodel.isReverbEnabledFlow.collectAsStateWithLifecycle()
    val isEqualizerEnabled by viewmodel.isEqualizerEnabledFlow.collectAsStateWithLifecycle()
    val isLoudnessEnabled by viewmodel.isLoudnessEnabledFlow.collectAsStateWithLifecycle()

    // Values
    val bassLevel by viewmodel.bassBoostFlow.collectAsStateWithLifecycle()
    val reverbPreset by viewmodel.reverbPresetFlow.collectAsStateWithLifecycle()
    val loudnessGain by viewmodel.loudnessGainFlow.collectAsStateWithLifecycle()
    val balancePosition by viewmodel.balanceFlow.collectAsStateWithLifecycle()
    val playbackSpeed by viewmodel.playbackSpeedFlow.collectAsStateWithLifecycle()
    val isPitchMatched by viewmodel.isPitchMatchedFlow.collectAsStateWithLifecycle()

    val eq1 by viewmodel.eqBand1Flow.collectAsStateWithLifecycle()
    val eq2 by viewmodel.eqBand2Flow.collectAsStateWithLifecycle()
    val eq3 by viewmodel.eqBand3Flow.collectAsStateWithLifecycle()
    val eq4 by viewmodel.eqBand4Flow.collectAsStateWithLifecycle()
    val eq5 by viewmodel.eqBand5Flow.collectAsStateWithLifecycle()

    // Independent switch states
    var isBalanceSwitchOn by rememberSaveable { mutableStateOf(false) }
    var isSpeedSwitchOn by rememberSaveable { mutableStateOf(playbackSpeed != 1.0f) }

    EffectsScreen(
        isProcessing = isProcessing,
        processingProgress = processingProgress,
        is8DEnabled = is8DEnabled,
        on8DToggle = { enabled ->
            viewmodel.set8DEnabled(enabled)
            viewmodel.triggerEffectsRefresh()
        },
        isReverbEnabled = isReverbEnabled,
        onReverbToggle = { viewmodel.setReverbEnabled(it) },
        reverbPreset = reverbPreset.toFloat(),
        onReverbPresetChange = { viewmodel.setReverbPreset(it.toInt()) },
        isBassEnabled = isBassEnabled,
        onBassToggle = { viewmodel.setBassEnabled(it) },
        bassLevel = bassLevel.toFloat(),
        onBassLevelChange = { level ->
            val intLevel = level.toInt()
            viewmodel.setBassBoost(intLevel)
            if (isBassEnabled) viewmodel.audioService?.setBassBoost(intLevel)
        },
        isEqualizerEnabled = isEqualizerEnabled,
        onEqualizerToggle = { viewmodel.setEqualizerEnabled(it) },
        eqBands = listOf(eq1.toFloat(), eq2.toFloat(), eq3.toFloat(), eq4.toFloat(), eq5.toFloat()),
        onEqBandChange = { index, gain ->
            val intGain = gain.toInt()
            when (index) {
                0 -> viewmodel.setEqBand1(intGain)
                1 -> viewmodel.setEqBand2(intGain)
                2 -> viewmodel.setEqBand3(intGain)
                3 -> viewmodel.setEqBand4(intGain)
                4 -> viewmodel.setEqBand5(intGain)
            }
            if (isEqualizerEnabled) viewmodel.audioService?.setEqBandGain(index, intGain)
        },
        isLoudnessEnabled = isLoudnessEnabled,
        onLoudnessToggle = { viewmodel.setLoudnessEnabled(it) },
        loudnessGain = loudnessGain.toFloat(),
        onLoudnessGainChange = { gain ->
            val intGain = gain.toInt()
            viewmodel.setLoudnessGain(intGain)
            if (isLoudnessEnabled) viewmodel.audioService?.setLoudnessGain(intGain)
        },
        isBalanceEnabled = isBalanceSwitchOn,
        onBalanceToggle = { 
            isBalanceSwitchOn = it
            if (it) {
                val currentPos: Float = balancePosition
                viewmodel.audioService?.setBalance(currentPos)
            } else {
                viewmodel.setBalance(0F)
                viewmodel.audioService?.setBalance(0F)
            }
        },
        balancePosition = balancePosition,
        onBalancePositionChange = { pos ->
            viewmodel.setBalance(pos)
            if (isBalanceSwitchOn) viewmodel.audioService?.setBalance(pos)
        },
        isSpeedEnabled = isSpeedSwitchOn,
        onSpeedToggle = { 
            isSpeedSwitchOn = it
            if (it) {
                viewmodel.audioService?.setPlaybackSpeed(playbackSpeed, isPitchMatched)
            } else {
                viewmodel.setPlaybackSpeed(1.0f)
                viewmodel.audioService?.setPlaybackSpeed(1.0f, isPitchMatched)
            }
        },
        playbackSpeed = playbackSpeed,
        onPlaybackSpeedChange = { speed ->
            viewmodel.setPlaybackSpeed(speed)
            if (isSpeedSwitchOn) viewmodel.audioService?.setPlaybackSpeed(speed, isPitchMatched)
        },
        isPitchMatched = isPitchMatched,
        dspContent = { group -> DspControls(group) { viewmodel.audioService?.setDspConfig(it) } },
        meters = { DspMeters(viewmodel) },
        onPitchMatchToggle = { 
            val newState = !isPitchMatched
            viewmodel.setPitchMatched(newState)
            if (isSpeedSwitchOn) {
                viewmodel.audioService?.setPlaybackSpeed(playbackSpeed, newState)
            }
        }

    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun EffectsScreen(
    isProcessing: Boolean,
    processingProgress: Int,
    is8DEnabled: Boolean,
    on8DToggle: (Boolean) -> Unit,
    isReverbEnabled: Boolean,
    onReverbToggle: (Boolean) -> Unit,
    reverbPreset: Float,
    onReverbPresetChange: (Float) -> Unit,
    isBassEnabled: Boolean,
    onBassToggle: (Boolean) -> Unit,
    bassLevel: Float,
    onBassLevelChange: (Float) -> Unit,
    isEqualizerEnabled: Boolean,
    onEqualizerToggle: (Boolean) -> Unit,
    eqBands: List<Float>,
    onEqBandChange: (Int, Float) -> Unit,
    isLoudnessEnabled: Boolean,
    onLoudnessToggle: (Boolean) -> Unit,
    loudnessGain: Float,
    onLoudnessGainChange: (Float) -> Unit,
    isBalanceEnabled: Boolean,
    onBalanceToggle: (Boolean) -> Unit,
    balancePosition: Float,
    onBalancePositionChange: (Float) -> Unit,
    isSpeedEnabled: Boolean,
    onSpeedToggle: (Boolean) -> Unit,
    playbackSpeed: Float,
    onPlaybackSpeedChange: (Float) -> Unit,
    isPitchMatched: Boolean,
    onPitchMatchToggle: () -> Unit,
    meters: @Composable () -> Unit = {},
    dspContent: @Composable (EffectGroup) -> Unit = {}
) {
    val scrollState = rememberScrollState()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val context = LocalContext.current
    val mainActivity = context as? MainActivity
    
    val isInteractionEnabled = !isProcessing

    // Scroll-aware Bottom Nav hiding logic
    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                // Same logic as PlayerFragment: dy > 10 hides, dy < -10 shows (Portrait only)
                if (!isLandscape && mainActivity != null) {
                    val delta = consumed.y
                    if (delta < -10f) {
                        mainActivity.hideBottomNavWithAnimation()
                    } else if (delta > 10f) {
                        mainActivity.showBottomNavWithAnimation()
                    }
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
            // Offset for Navigation Rail in landscape (80dp + margin)
            .then(if (isLandscape) Modifier.padding(start = 88.dp) else Modifier)
            .nestedScroll(nestedScrollConnection)
            .verticalScroll(scrollState)
            .padding(horizontal = 24.dp)
            .padding(top = 8.dp, bottom = 120.dp)
    ) {
        // Header (matching official 1.8.2 subtitle + clean sectioning)
        Text(
            text = "Audio Effects",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
        Text(
            text = "Tune the sound for your headphones and playback device.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp)
        )

        // Local visibility state to ensure 1.2s delay at 100% completion
        var showProcessingCard by remember { mutableStateOf(false) }
        LaunchedEffect(isProcessing, processingProgress) {
            if (isProcessing) {
                showProcessingCard = true
            } else if (processingProgress >= 100) {
                delay(1200.milliseconds) // Wait 1.2s before hiding
                showProcessingCard = false
            } else {
                showProcessingCard = false
            }
        }

        // Processing Card
        AnimatedVisibility(visible = showProcessingCard, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            ProcessingCard(processingProgress)
        }

        meters()
        var expanded by rememberSaveable { mutableStateOf<EffectGroup?>(null) }
        EffectGroup.entries.forEach { group ->
            val open = expanded == group
            Spacer(Modifier.height(12.dp))
            Surface(
                onClick = { expanded = if (open) null else group },
                shape = RoundedCornerShape(20.dp),
                color = if (open) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(group.title, style = MaterialTheme.typography.titleMedium)
                        Text(group.caption, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(if (open) "Hide" else "Show", style = MaterialTheme.typography.labelLarge)
                }
            }
            if (open) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (group == EffectGroup.EQUALIZATION || group == EffectGroup.DYNAMICS || group == EffectGroup.SPATIAL) dspContent(group)
                    when (group) {
                        EffectGroup.EQUALIZATION -> Unit
                        EffectGroup.DYNAMICS -> LabelSliderSection("Loudness Enhancer", "Gain", loudnessGain, 0f..12f, isLoudnessEnabled, onLoudnessToggle, onLoudnessGainChange, isInteractionEnabled, prefix = "+", suffix = " dB") {
                            LoudnessRingIndicator(loudnessGain, isInteractionEnabled)
                        }
                        EffectGroup.ENHANCERS -> {
                            LabelSliderSection("Bass Boost", "Bass Level", bassLevel, -15f..15f, isBassEnabled, onBassToggle, onBassLevelChange, isInteractionEnabled)
                            EqualizerSection(isEqualizerEnabled, onEqualizerToggle, eqBands, onEqBandChange, isInteractionEnabled)
                        }
                        EffectGroup.SPATIAL -> {
                            SwitchSection(title = "8D Audio", desc = "Rotate stereo audio around your headphones.",
                                checked = is8DEnabled, onToggle = on8DToggle, enabled = isInteractionEnabled,
                                infoTooltip = "Controls the same orbit processor as real-time 8D.")
                            ReverbSection(isReverbEnabled, onReverbToggle, reverbPreset, onReverbPresetChange, isInteractionEnabled, playbackSpeed)
                        }
                        EffectGroup.PLAYBACK -> {
                            BalanceSection(isBalanceEnabled, onBalanceToggle, balancePosition, onBalancePositionChange, isInteractionEnabled)
                            SpeedSection(isSpeedEnabled, onSpeedToggle, playbackSpeed, onPlaybackSpeedChange, isInteractionEnabled, isPitchMatched, onPitchMatchToggle)
                        }
                    }
                }
            }
        }
    }
}

// --- SUB-COMPOSABLES ---

@Composable
fun ProcessingCard(progress: Int) {
    val infiniteTransition = rememberInfiniteTransition(label = "processing")
    val pulseAlpha = infiniteTransition.animateFloat(initialValue = 0.2f, targetValue = 1f, animationSpec = infiniteRepeatable(animation = tween(1000, easing = LinearEasing), repeatMode = RepeatMode.Reverse), label = "pulse")

    // Smoothly animate the progress to avoid "jumping"
    val animatedProgress = animateFloatAsState(
        targetValue = progress / 100f,
        animationSpec = WavyProgressIndicatorDefaults.ProgressAnimationSpec,
        label = "smooth_progress"
    )

    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {        Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = "Processing 8D Audio: $progress%", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold, modifier = Modifier.graphicsLayer { alpha = pulseAlpha.value })
            Spacer(modifier = Modifier.height(16.dp)) // More space for taller wave
            
            // Custom thick stroke for a bolder "Expressive" feel
            val density = LocalDensity.current
            val thickStroke = remember(density) {
                androidx.compose.ui.graphics.drawscope.Stroke(
                    width = with(density) { 6.dp.toPx() },
                    cap = StrokeCap.Round
                )
            }
            
            LinearWavyProgressIndicator(
                progress = { animatedProgress.value },
                modifier = Modifier.fillMaxWidth().height(12.dp),
                color = MaterialTheme.colorScheme.onPrimaryContainer, // High contrast color
                trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.15f), // Visible but subtle track
                stroke = thickStroke,
                trackStroke = thickStroke,
                wavelength = WavyProgressIndicatorDefaults.LinearDeterminateWavelength,
                amplitude = { p -> WavyProgressIndicatorDefaults.indicatorAmplitude(p) * 2.5f }
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}



private fun getEffectsSegmentedShape(index: Int, count: Int): androidx.compose.ui.graphics.Shape {
    val outer = 28.dp
    val inner = 4.dp
    return when {
        count <= 1 -> RoundedCornerShape(outer)
        index == 0 -> RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        index == count - 1 -> RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
        else -> RoundedCornerShape(inner)
    }
}

/**
 * Custom Switch with "Checked" icon (Checkmark) that is always white.
 */
@Composable
fun ExpressiveSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        thumbContent = if (checked) {
            {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize),
                    tint = Color.White // Always white in both dark/light
                )
            }
        } else null
    )
}

@Composable
fun SwitchSection(title: String, desc: String, checked: Boolean, onToggle: (Boolean) -> Unit, enabled: Boolean, infoTooltip: String? = null) {
    var showDialog by remember { mutableStateOf(false) }

    SectionContainer {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleLarge)
                if (infoTooltip != null) {
                    IconButton(
                        onClick = { showDialog = true },
                        modifier = Modifier.padding(start = 8.dp).size(28.dp)
                    ) {
                        Icon(
                            painter = androidx.compose.ui.res.painterResource(id = com.lumen.audio.R.drawable.ic_info),
                            contentDescription = "Info",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            ExpressiveSwitch(checked = checked, onCheckedChange = onToggle, enabled = enabled)
        }
        Spacer(modifier = Modifier.height(12.dp))
        if (checked) {
            val preferences = LocalContext.current.getSharedPreferences(DspPreferences.PREFS_NAME, android.content.Context.MODE_PRIVATE)
            val speed by preferences.observeKey(DspPreferences.PREFIX + "speed", 0.14f)
            Spatial8DVisualizer(enabled = enabled, speedHz = speed)
        }
        Text(text = desc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (showDialog && infoTooltip != null) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("Information") },
            text = { Text(infoTooltip) },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text("Got it")
                }
            },
            icon = {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(id = com.lumen.audio.R.drawable.ic_info),
                    contentDescription = null
                )
            }
        )
    }
}

@Composable
fun LabelSliderSection(title: String, label: String, value: Float, range: ClosedFloatingPointRange<Float>, checked: Boolean, onToggle: (Boolean) -> Unit, onValueChange: (Float) -> Unit, enabled: Boolean, prefix: String = "", suffix: String = " dB", visualizer: @Composable () -> Unit = {}) {
    SectionContainer {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            ExpressiveSwitch(checked = checked, onCheckedChange = onToggle, enabled = enabled)
        }
        AnimatedVisibility(
            visible = checked,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column {
                Spacer(modifier = Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(text = String.format(LocalLocale.current.platformLocale, "%s%d%s", if(value > 0 && prefix == "+") "+" else "", value.toInt(), suffix), style = MaterialTheme.typography.labelLarge, color = if (checked && enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                }
                Spacer(modifier = Modifier.height(12.dp))
                visualizer()
                ResponsiveSlider(value = value, onValueChange = onValueChange, valueRange = range, enabled = checked && enabled)
            }
        }
    }
}

@Composable
private fun FiveBandPresets(bands: List<Float>, onBandChange: (Int, Float) -> Unit, enabled: Boolean) {
    val prefs = LocalContext.current.getSharedPreferences("eq_custom_presets", android.content.Context.MODE_PRIVATE)
    val encoded by prefs.observeKey("presets", "")
    val presets = remember(encoded) { FiveBandPreset.decode(encoded) }
    var name by rememberSaveable { mutableStateOf("") }
    var save by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<FiveBandPreset?>(null) }
    fun persist(list: List<FiveBandPreset>) {
        prefs.edit().putString("presets", FiveBandPreset.encode(list)).apply()
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(enabled = enabled, onClick = { name = ""; save = true }) { Text("Save preset") }
        (FiveBandPreset.builtIns + presets).forEach { preset ->
            FilterChip(
                selected = bands == preset.gains, enabled = enabled,
                label = { Text(preset.name) },
                onClick = { preset.gains.forEachIndexed(onBandChange) }
            )
            if (preset in presets) {
                IconButton(onClick = { removing = preset }, enabled = enabled) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete ${preset.name}")
                }
            }
        }
    }
    if (save) {
        val valid = FiveBandPreset.validName(name)
        val replacing = presets.any { it.name.equals(name.trim(), true) }
        AlertDialog(onDismissRequest = { save = false }, title = { Text("Save five-band preset") },
            text = {
                OutlinedTextField(name, { name = it.take(48) }, singleLine = true, label = { Text("Preset name") },
                    isError = name.isNotBlank() && !valid,
                    supportingText = {
                        if (name.isNotBlank() && !valid) Text("Choose a unique name without | or ;")
                        else if (replacing) Text("This will replace the saved preset.")
                    })
            },
            confirmButton = { TextButton(enabled = valid && bands.size == 5, onClick = {
                persist(presets.filterNot { it.name.equals(name.trim(), true) } + FiveBandPreset(name.trim(), bands.toList()))
                save = false
            }) { Text(if (replacing) "Replace" else "Save") } },
            dismissButton = { TextButton(onClick = { save = false }) { Text("Cancel") } })
    }
    removing?.let { preset ->
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text("Delete ${preset.name}?") },
            confirmButton = { TextButton(onClick = { persist(presets - preset); removing = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } })
    }
}

@Composable
fun EqualizerSection(enabled: Boolean, onToggle: (Boolean) -> Unit, bands: List<Float>, onBandChange: (Int, Float) -> Unit, interactionEnabled: Boolean) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val eqHeight = if (isLandscape) 180.dp else 240.dp
    val sliderWidth = if (isLandscape) 160.dp else 200.dp

    SectionContainer {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "5-Band Equalizer", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            ExpressiveSwitch(checked = enabled, onCheckedChange = onToggle, enabled = interactionEnabled)
        }
        AnimatedVisibility(
            visible = enabled,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column {
                Spacer(modifier = Modifier.height(16.dp))
                FiveBandPresets(bands, onBandChange, interactionEnabled)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz").forEach { Text(text = it, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f), textAlign = TextAlign.Center) }
                }
                Spacer(modifier = Modifier.height(if (isLandscape) 16.dp else 32.dp))
                Row(modifier = Modifier.fillMaxWidth().height(eqHeight), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    bands.forEachIndexed { index, value ->
                        Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            ResponsiveSlider(value = value, onValueChange = { onBandChange(index, it) }, valueRange = -12f..12f, enabled = enabled && interactionEnabled, modifier = Modifier.graphicsLayer { rotationZ = 270f; transformOrigin = TransformOrigin.Center }.requiredWidth(sliderWidth))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(if (isLandscape) 16.dp else 24.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    bands.forEach { Text(text = String.format(LocalLocale.current.platformLocale, "%+d dB", it.toInt()), style = MaterialTheme.typography.labelSmall, color = if (enabled && interactionEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, modifier = Modifier.weight(1f), textAlign = TextAlign.Center) }
                }
            }
        }
    }
}

@Composable
fun BalanceSection(enabled: Boolean, onToggle: (Boolean) -> Unit, value: Float, onChange: (Float) -> Unit, interactionEnabled: Boolean) {
    SectionContainer {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "Stereo Balance", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            ExpressiveSwitch(checked = enabled, onCheckedChange = onToggle, enabled = interactionEnabled)
        }
        AnimatedVisibility(
            visible = enabled,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column {
                Spacer(modifier = Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = "Position", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(text = when { value.toInt() == 0 -> "Center"; value.toInt() < 0 -> "L${abs(value.toInt())}"; else -> "R${value.toInt()}" }, style = MaterialTheme.typography.labelLarge, color = if (enabled && interactionEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                }
                Spacer(modifier = Modifier.height(16.dp))
                BalanceChannelMeter(value, interactionEnabled)
                ResponsiveSlider(value = value, onValueChange = onChange, valueRange = -50f..50f, enabled = enabled && interactionEnabled)
                Spacer(modifier = Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Left", style = MaterialTheme.typography.labelSmall)
                    Text("Center", style = MaterialTheme.typography.labelSmall,
                        color = if (value == 0f) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(enabled = interactionEnabled && value != 0f) { onChange(0f) }
                            .padding(horizontal = 12.dp, vertical = 4.dp))
                    Text("Right", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SpeedSection(enabled: Boolean, onToggle: (Boolean) -> Unit, value: Float, onChange: (Float) -> Unit, interactionEnabled: Boolean, isPitchMatched: Boolean, onPitchMatchToggle: () -> Unit) {
    SectionContainer {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "Playback Speed", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            ExpressiveSwitch(checked = enabled, onCheckedChange = onToggle, enabled = interactionEnabled)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (isPitchMatched) "Speed adjusted while keeping original pitch." else "Pitch changes relative to playback speed (Vinyl mode).",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(14.dp))

        SpeedDialVisualizer(value, enabled && interactionEnabled, isPitchMatched)

        // Match Pitch Button - Compact and Centered
        Box(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
            TextButton(
                onClick = onPitchMatchToggle,
                enabled = enabled && interactionEnabled,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), // Smaller padding
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.height(32.dp) // Smaller height
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = "Match Pitch", style = MaterialTheme.typography.labelMedium)
                    if (isPitchMatched) {
                        Spacer(modifier = Modifier.width(0.dp))
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "Speed", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(text = String.format(LocalLocale.current.platformLocale, "%.2fx", value), style = MaterialTheme.typography.labelLarge, color = if (enabled && interactionEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
        }
        Spacer(modifier = Modifier.height(12.dp))
        ResponsiveSlider(value = value, onValueChange = onChange, valueRange = 0.5f..2.0f, enabled = enabled && interactionEnabled)
        Spacer(modifier = Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
             Text(text = "0.5x", style = MaterialTheme.typography.labelSmall); Text(text = "Normal", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline); Text(text = "2.0x", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/**
 * Optimized Responsive Slider that eliminates recomposition lag by managing local drag state,
 * while maintaining "Expressive" animations for value jumps.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReverbSection(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    presetValue: Float,
    onPresetChange: (Float) -> Unit,
    interactionEnabled: Boolean,
    playbackSpeed: Float = 1f
) {
    SectionContainer {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "Reverb", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            ExpressiveSwitch(checked = enabled, onCheckedChange = onToggle, enabled = interactionEnabled)
        }
        AnimatedVisibility(
            visible = enabled,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column {
                Spacer(modifier = Modifier.height(12.dp))
                val presets = listOf("None", "Small Room", "Medium Room", "Large Room", "Medium Hall", "Large Hall", "Plate")
                val index = presetValue.toInt().coerceIn(0, 6)
                val room = when (index) {
                    1, 2, 3 -> 1
                    4, 5 -> 2
                    6 -> 4
                    else -> 0
                }
                ReverbRoomVisualizer(room, interactionEnabled, playbackSpeed)

                var expanded by remember { mutableStateOf(false) }

                ExposedDropdownMenuBox(
                    expanded = expanded,
                    onExpandedChange = { if (enabled && interactionEnabled) expanded = !expanded },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                ) {
                    OutlinedTextField(
                        value = presets[index],
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Preset") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                        colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                        enabled = enabled && interactionEnabled
                    )
                    ExposedDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        presets.forEachIndexed { i, presetName ->
                            DropdownMenuItem(
                                text = { Text(presetName) },
                                onClick = {
                                    onPresetChange(i.toFloat())
                                    expanded = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ResponsiveSlider(value: Float, onValueChange: (Float) -> Unit, valueRange: ClosedFloatingPointRange<Float>, steps: Int = 0, enabled: Boolean, modifier: Modifier = Modifier) {
    var isDragging by remember { mutableStateOf(false) }
    var localValue by remember(value) { mutableFloatStateOf(value.coerceIn(valueRange)) }
    
    // Sync local value with external updates when not dragging
    androidx.compose.runtime.LaunchedEffect(value) {
        if (!isDragging) {
            localValue = value.coerceIn(valueRange)
        }
    }

    // Only animate when the value changes externally (not during active dragging)
    val animatedValue by animateFloatAsState(
        targetValue = localValue,
        animationSpec = if (isDragging) {
            androidx.compose.animation.core.snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessLow
            )
        },
        label = "expressive_slider"
    )

    Slider(
        value = animatedValue,
        onValueChange = { 
            isDragging = true
            localValue = it
        },
        onValueChangeFinished = {
            isDragging = false
            onValueChange(localValue)
        },
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        modifier = modifier
    )
}

@Composable
private fun SectionContainer(content: @Composable ColumnScope.() -> Unit) {
    val configuration = LocalConfiguration.current
    val verticalPadding = if (configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 16.dp else 28.dp
    
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = verticalPadding), 
        content = content
    )
}


@Preview(showBackground = true)
@Composable
fun EffectsScreenPreview() {
    LumenTheme(darkTheme = true) {
        EffectsScreen(
            isProcessing = true, processingProgress = 45,
            is8DEnabled = true, on8DToggle = {},
            isReverbEnabled = true, onReverbToggle = {}, reverbPreset = 2f, onReverbPresetChange = {},
            isBassEnabled = true, onBassToggle = {}, bassLevel = 5f, onBassLevelChange = {},
            isEqualizerEnabled = true, onEqualizerToggle = {},
            eqBands = listOf(0f, 2f, -3f, 5f, 0f), onEqBandChange = { _, _ -> },
            isLoudnessEnabled = true, onLoudnessToggle = {}, loudnessGain = 6f, onLoudnessGainChange = {},
            isBalanceEnabled = true, onBalanceToggle = {}, balancePosition = 0f, onBalancePositionChange = {},
            isSpeedEnabled = true, onSpeedToggle = {}, playbackSpeed = 1.0f, onPlaybackSpeedChange = {},
            isPitchMatched = true, onPitchMatchToggle = {}
        )
    }
}
