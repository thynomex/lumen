package com.lumen.audio.ui.player

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lumen.audio.service.automix.AutoMixPerformanceMode
import com.lumen.audio.service.automix.AutoMixUiState
import com.lumen.audio.service.dac.DacSettings
import com.lumen.audio.service.dac.NativeOboeEngine
import com.lumen.audio.service.dac.UsbDacManager
import com.lumen.audio.ui.theme.observeKey

@Composable
internal fun bitPerfectActive(): Boolean {
    val prefs = LocalContext.current.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
    val route by UsbDacManager.state.collectAsStateWithLifecycle()
    val bitPerfect by prefs.observeKey("dac_bit_perfect", false)
    val mode by prefs.observeKey("playback_mode", "")
    val nativeDsp by prefs.observeKey("native_dsp_mode", true)
    return route.usb && (bitPerfect || mode == "BIT_PERFECT" || !nativeDsp)
}

@Composable
internal fun DacConnectionBanner(modifier: Modifier = Modifier) {
    val prefs = LocalContext.current.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
    val bannerEnabled by prefs.observeKey("dac_connection_banner", true)
    val route by UsbDacManager.state.collectAsStateWithLifecycle()
    var visible by remember { mutableStateOf(false) }
    var inspecting by remember { mutableStateOf(false) }
    LaunchedEffect(route.usb, route.device, bannerEnabled) {
        visible = route.usb && bannerEnabled
        if (visible) {
            kotlinx.coroutines.delay(5_000L)
            visible = false
        }
    }
    androidx.compose.animation.AnimatedVisibility(visible && route.usb, modifier = modifier.padding(12.dp)) {
        Surface(
            onClick = { inspecting = true; visible = false },
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            shadowElevation = 8.dp
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Usb, null)
                Column(Modifier.weight(1f, fill = false)) {
                    Text("USB DAC connected", style = MaterialTheme.typography.labelMedium)
                    Text(route.device, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(route.output, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text("Inspect", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    if (inspecting) AudioOutputSheet { inspecting = false }
}

@Composable
internal fun PlaybackEngineSettings(
    crossfadeEnabled: Boolean,
    automaticCrossfade: Boolean,
    onAutomaticCrossfadeChange: (Boolean) -> Unit,
    autoMixEnabled: Boolean,
    onAutoMixChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val dac = remember(revision) { DacSettings.read(prefs) }
    val analysis = remember(revision) { prefs.getString("automix_performance_mode", "BALANCED") }
    val disconnectAction = remember(revision) { prefs.getString("disconnect_action", "pause") ?: "pause" }
    val spatial = remember(revision) { prefs.getBoolean("dolby_atmos_enabled", true) }
    val capabilities by com.lumen.audio.audio.dolby.SpatialAudioRouting.diagnostics.collectAsStateWithLifecycle()
    val route by UsbDacManager.state.collectAsStateWithLifecycle()
    var showRoute by remember { mutableStateOf(false) }
    var spatialExpanded by remember { mutableStateOf(false) }
    var showDisconnectMenu by remember { mutableStateOf(false) }

    val disconnectLabel = when (disconnectAction) {
        "none" -> "Keep Playing"
        "mute" -> "Pause & Mute"
        else -> "Pause Playback"
    }

    val bypass = bitPerfectActive()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!bypass && crossfadeEnabled) SettingSwitch(
            "Intelligent crossfade", "Overlap tracks for up to four seconds.", automaticCrossfade, onAutomaticCrossfadeChange
        )
        // Multi-option Action on Disconnect picker (matching official 1.8.2)
        Surface(
            onClick = { showDisconnectMenu = true },
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.Headphones, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Action on Disconnect", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "When headphones or Bluetooth disconnect: $disconnectLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            text = disconnectLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                DropdownMenu(expanded = showDisconnectMenu, onDismissRequest = { showDisconnectMenu = false }) {
                    listOf("pause" to "Pause Playback", "mute" to "Pause & Mute", "none" to "Keep Playing").forEach { (key, label) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                prefs.edit().putString("disconnect_action", key).apply()
                                showDisconnectMenu = false
                            }
                        )
                    }
                }
            }
        }
        if (bypass) {
            Text("AutoMix is unavailable during bit-perfect playback.", style = MaterialTheme.typography.bodyMedium)
        } else SettingSwitch(androidx.compose.ui.res.stringResource(com.lumen.audio.R.string.setting_automix),
            androidx.compose.ui.res.stringResource(com.lumen.audio.R.string.setting_automix_desc), autoMixEnabled, onAutoMixChange)
        if (!bypass && autoMixEnabled) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                AutoMixPerformanceMode.entries.forEach { mode ->
                    FilterChip(selected = analysis.equals(mode.name, true),
                        onClick = { prefs.edit().putString("automix_performance_mode", mode.name).apply() },
                        label = { Text(mode.name.lowercase().replaceFirstChar(Char::uppercaseChar)) })
                }
            }
        }
        Text(
            text = "USB DAC & Bit-Perfect Audio",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)
        )
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = { showRoute = true }) { Text("Inspect active audio output (${route.device})") }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                SettingSwitch("Direct USB routing", "Use the connected USB audio device for playback.", dac.direct) {
                    prefs.edit().putBoolean("dac_direct_mode", it).apply()
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                SettingSwitch("Exclusive USB output", "Request an exclusive Oboe stream in bit-perfect mode.", dac.exclusive) {
                    prefs.edit().putBoolean("usb_exclusive_mode", it).apply()
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                SettingSwitch("Bit-perfect playback", "Bypass DSP, loudness normalization and speed changes on USB.", dac.bitPerfect) {
                    prefs.edit().putBoolean("dac_bit_perfect", it).putBoolean("native_dsp_mode", !it)
                        .putString("playback_mode", if (it) "BIT_PERFECT" else "DSP").apply()
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                SettingSwitch("Native sample rate", "Request a matching mixer format for each track on Android 14 and later.", dac.nativeRate) {
                    prefs.edit().putBoolean("native_sample_rate", it).apply()
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                SettingSwitch("Fixed line-out volume", "Use full media volume on the DAC. Adjust loudness on the external amplifier.", dac.fixedVolume) {
                    prefs.edit().putBoolean("dac_fixed_volume", it).apply()
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                SettingSwitch("DAC connection banner", "Show the device name when a USB DAC connects.", dac.banner) {
                    prefs.edit().putBoolean("dac_connection_banner", it).apply()
                }
            }
        }

        // Expandable Spatializer & Decoders card (matching official 1.8.2)
        val spatialBadge = when {
            capabilities.isSpatializerEnabled -> "SPATIALIZER"
            capabilities.hasEac3Decoder || capabilities.hasEac3JocDecoder || capabilities.hasAc4Decoder -> "DECODER ONLY"
            else -> "STANDARD"
        }
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { spatialExpanded = !spatialExpanded },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.SurroundSound, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Spatializer & Decoders", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Route: ${route.device}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                        Text(
                            text = spatialBadge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Icon(
                        imageVector = if (spatialExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (spatialExpanded) "Collapse" else "Expand"
                    )
                }
                if (spatialExpanded) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                    val decoders = listOfNotNull(
                        "E-AC-3".takeIf { capabilities.hasEac3Decoder },
                        "E-AC-3 JOC (Atmos)".takeIf { capabilities.hasEac3JocDecoder },
                        "AC-4".takeIf { capabilities.hasAc4Decoder }
                    )
                    Text(
                        text = "Hardware Decoders: ${decoders.joinToString().ifEmpty { "Software fallback" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Android Spatializer: ${
                            when {
                                capabilities.isSpatializerEnabled -> "Active"
                                capabilities.isSpatializerAvailable -> "Available (off in system)"
                                else -> "Unavailable on this route"
                            }
                        }",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        SettingSwitch("Dolby Atmos Playback",
            "Allow Android to spatialize supported multichannel streams on this route.",
            spatial) { prefs.edit().putBoolean("dolby_atmos_enabled", it).apply() }
    }
    if (showRoute) AudioOutputSheet { showRoute = false }
}

@Composable
internal fun AudioHapticSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    var ticks by remember { mutableStateOf(prefs.getBoolean("haptic_slider_ticks", true)) }
    var mode by remember { mutableStateOf(prefs.getString("haptic_audio_mode", "full")) }
    val hardware = remember(context) {
        val vibrator = context.getSystemService(android.os.Vibrator::class.java)
        when {
            vibrator?.hasVibrator() != true -> "No vibrator detected"
            android.os.Build.VERSION.SDK_INT >= 30 && vibrator.areAllPrimitivesSupported(android.os.VibrationEffect.Composition.PRIMITIVE_CLICK) -> "Composition primitives supported"
            android.os.Build.VERSION.SDK_INT >= 26 && vibrator.hasAmplitudeControl() -> "Variable amplitude supported"
            else -> "Fixed-amplitude vibration"
        }
    }
    Text(hardware, style = MaterialTheme.typography.bodySmall)
    SettingSwitch("Slider ticks", "Vibrate while scrubbing through a track.", ticks) {
        ticks = it
        prefs.edit().putBoolean("haptic_slider_ticks", it).apply()
    }
    Text("Music haptics", style = MaterialTheme.typography.titleSmall)
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        listOf("full" to "Full mix", "beats" to "Beats", "subbass" to "Sub-bass").forEach { (key, name) ->
            FilterChip(selected = mode == key, onClick = {
                mode = key
                prefs.edit().putString("haptic_audio_mode", key).apply()
            }, label = { Text(name) })
        }
    }
}

@Composable
internal fun SettingSwitch(label: String, detail: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change)
        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
internal fun AudioOutputButton() {
    val route by UsbDacManager.state.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }) {
        Icon(if (route.usb) Icons.Rounded.Usb else Icons.Rounded.Speaker, contentDescription = "Audio output")
    }
    if (expanded) AudioOutputSheet { expanded = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioOutputSheet(onDismiss: () -> Unit) {
    val route by UsbDacManager.state.collectAsStateWithLifecycle()
    val activeMix by AutoMixUiState.enabled.collectAsStateWithLifecycle()
    val spatial by com.lumen.audio.audio.dolby.SpatialAudioRouting.diagnostics.collectAsStateWithLifecycle()
    val analysis by AutoMixUiState.analysis.collectAsStateWithLifecycle()
    val mixing by AutoMixUiState.mixing.collectAsStateWithLifecycle()
    var diagnostics by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val formattedSource = remember(route.source) {
        route.source
            ?.replace("audio/mpeg", "MP3", ignoreCase = true)
            ?.replace("audio/mp4a-latm", "AAC", ignoreCase = true)
            ?.replace("audio/flac", "FLAC", ignoreCase = true)
            ?.replace("audio/opus", "Opus", ignoreCase = true)
            ?.replace("audio/raw", "PCM", ignoreCase = true)
            ?.replace("audio/eac3-joc", "Dolby Atmos (E-AC-3 JOC)", ignoreCase = true)
            ?.replace("audio/eac3", "Dolby Digital Plus (E-AC-3)", ignoreCase = true)
    }
    val formattedSpatialMode = remember(spatial.currentMode) {
        when (spatial.currentMode.name.uppercase()) {
            "NOT_ATMOS", "NONE", "OFF" -> "Inactive (Stereo)"
            else -> spatial.currentMode.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding(),
        contentWindowInsets = { WindowInsets.navigationBars },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header Card: Active Output Device
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (route.usb) Icons.Rounded.Usb else Icons.Rounded.Speaker,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = route.device,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = route.output,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (route.outputs.size > 1 || route.preferredId != null) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Playback Device",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = route.preferredId != null) { UsbDacManager.selectOutput(null) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = route.preferredId == null, onClick = { UsbDacManager.selectOutput(null) })
                            Spacer(Modifier.width(8.dp))
                            Text("Automatic", style = MaterialTheme.typography.bodyLarge)
                        }
                        route.outputs.forEach { output ->
                            val selected = route.preferredId == output.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !selected) { UsbDacManager.selectOutput(output.id) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = selected, onClick = { UsbDacManager.selectOutput(output.id) })
                                Spacer(Modifier.width(8.dp))
                                Text(output.label, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }

            // Signal Path Details Card
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Signal Path",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    route.track?.let { AudioOutputDetailRow("Track", it) }
                    route.provider?.let { AudioOutputDetailRow("Source", it) }
                    formattedSource?.let { AudioOutputDetailRow("Format", it) }
                    route.decoded?.let { AudioOutputDetailRow("Decoded PCM", it) }
                    AudioOutputDetailRow("Spatial Audio", formattedSpatialMode)
                    route.usbHardware?.let { AudioOutputDetailRow("USB Hardware", it) }
                    if (route.rates.isNotEmpty()) {
                        AudioOutputDetailRow("Supported Rates", route.rates.joinToString(", ") + " Hz")
                    }
                    if (route.encodings.isNotEmpty()) {
                        AudioOutputDetailRow("Encodings", route.encodings.joinToString(", "))
                    }
                    if (activeMix) {
                        AudioOutputDetailRow(
                            "AutoMix",
                            if (mixing) "Transition in progress"
                            else "Current: ${analysis.current.name.lowercase()}, Next: ${analysis.next.name.lowercase()}"
                        )
                    }
                }
            }

            FilledTonalButton(
                onClick = { diagnostics = !diagnostics },
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (diagnostics) "Hide Bit-Perfect Diagnostics" else "Run Bit-Perfect Diagnostics")
            }

            if (diagnostics) {
                val context = LocalContext.current
                val native = NativeOboeEngine
                val decoders = listOfNotNull(
                    "E-AC-3".takeIf { spatial.hasEac3Decoder },
                    "E-AC-3 JOC".takeIf { spatial.hasEac3JocDecoder },
                    "AC-4".takeIf { spatial.hasAc4Decoder }
                )
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Engine Diagnostics",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        AudioOutputDetailRow("Dolby Decoders", decoders.joinToString(", ").ifEmpty { "None detected" })
                        AudioOutputDetailRow(
                            "Android Spatializer",
                            when {
                                spatial.isSpatializerEnabled -> "Enabled"
                                spatial.isSpatializerAvailable -> "Available"
                                else -> "Unavailable"
                            }
                        )
                        AudioOutputDetailRow(
                            "Native Oboe Stream",
                            if (!native.isStreamOpen) "Idle (using Android audio track)"
                            else "${native.audioApi} • ${native.sharingMode} • ${native.actualSampleRate} Hz\n" +
                                "${native.bufferSizeInFrames} frames • ${native.framesPerBurst}/burst • ${native.underflowCount} underruns"
                        )
                        TextButton(onClick = {
                            val report = buildString {
                                appendLine("Lumen audio output diagnostics")
                                appendLine("Track: ${route.track ?: "Idle"}")
                                appendLine("Device: ${route.device}")
                                route.usbHardware?.let { appendLine("USB: $it") }
                                appendLine("Input: ${route.source ?: "Unavailable"}")
                                route.provider?.let { appendLine("Source: $it") }
                                appendLine("PCM: ${route.decoded ?: "Unavailable"}")
                                appendLine("Output: ${route.output}")
                                appendLine("DSP bypass: ${UsbDacManager.bypass}")
                                if (route.rates.isNotEmpty()) appendLine("Rates (Hz): ${route.rates.joinToString()}")
                                if (route.encodings.isNotEmpty()) appendLine("Encodings: ${route.encodings.joinToString()}")
                                appendLine("Dolby decoders: ${decoders.joinToString().ifEmpty { "None" }}")
                                appendLine("Spatial audio: $formattedSpatialMode")
                                if (native.isStreamOpen) {
                                    appendLine("Oboe: ${native.audioApi}, ${native.sharingMode}, ${native.actualSampleRate} Hz")
                                    appendLine("Buffer: ${native.bufferSizeInFrames} frames, ${native.framesPerBurst}/burst")
                                    appendLine("Underruns: ${native.underflowCount}")
                                }
                            }
                            context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.setPrimaryClip(android.content.ClipData.newPlainText("Audio diagnostics", report))
                            if (android.os.Build.VERSION.SDK_INT < 33)
                                android.widget.Toast.makeText(context, "Diagnostics copied", android.widget.Toast.LENGTH_SHORT).show()
                        }) { Text("Copy diagnostics") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioOutputDetailRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
