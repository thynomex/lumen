package com.lumen.audio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.lumen.audio.service.PlaybackQolPreferences
import com.lumen.audio.service.dsp.AutoEqEntry
import com.lumen.audio.service.dsp.AutoEqRepository
import com.lumen.audio.service.dsp.CustomEqPreset
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DspMeters(viewModel: PlayerSharedViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var peaks by remember { mutableStateOf(0f to 0f) }
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var service = viewModel.audioService
            try {
                service?.setDspMeterEnabled(true)
                while (true) {
                    if (service !== viewModel.audioService) {
                        service?.setDspMeterEnabled(false)
                        service = viewModel.audioService
                        service?.setDspMeterEnabled(true)
                    }
                    peaks = service?.dspPeaks() ?: (0f to 0f)
                    delay(50)
                }
            } finally {
                service?.setDspMeterEnabled(false)
                peaks = 0f to 0f
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Text("DSP output", style = MaterialTheme.typography.labelMedium)
        for (left in listOf(true, false)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (left) "L" else "R", Modifier.width(24.dp), style = MaterialTheme.typography.labelSmall)
                LinearProgressIndicator(progress = { (if (left) peaks.first else peaks.second).coerceIn(0f, 1f) }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun AutoEqPicker(onApply: (CustomEqPreset) -> Unit) {
    var show by remember { mutableStateOf(false) }
    var activeName by remember { mutableStateOf("") }
    TextButton(onClick = { show = true }) { Text(if (activeName.isEmpty()) "Browse or import AutoEQ" else "AutoEQ · $activeName") }
    if (!show) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember(context) { AutoEqRepository(File(context.cacheDir, "autoeq")) }
    var bundled by remember { mutableStateOf(emptyList<AutoEqEntry>()) }
    var online by remember { mutableStateOf(emptyList<AutoEqEntry>()) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("All") }
    var status by remember { mutableStateOf("") }
    var pasted by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun apply(preset: CustomEqPreset?) {
        if (preset == null) {
            status = "Could not load this profile. Use a GraphicEQ curve or up to ten peak or shelf filters."
            return
        }
        onApply(preset)
        activeName = preset.name
        show = false
    }
    fun load(block: () -> CustomEqPreset?) {
        if (busy) return
        busy = true
        scope.launch {
            try { apply(withContext(Dispatchers.IO) { block() }) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "Profile unavailable. Check the file or try a bundled profile." }
            finally { busy = false }
        }
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load {
            val value = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                val data = CharArray(AutoEqRepository.MAX_TEXT + 1)
                var count = 0
                while (count < data.size) {
                    val n = reader.read(data, count, data.size - count)
                    if (n <= 0) break
                    count += n
                }
                String(data, 0, count)
            }
            value?.let { AutoEqRepository.parseText(it, "Imported EQ") }
        }
    }
    LaunchedEffect(repository) {
        bundled = withContext(Dispatchers.IO) {
            try { context.assets.open("autoeq_profiles.json").bufferedReader().use { AutoEqRepository.bundled(it.readText()) } }
            catch (_: IOException) { emptyList() }
        }
        val cached = withContext(Dispatchers.IO) { repository.index(offline = true) }
        online = cached.entries
        if (cached.stale) status = "Using the last downloaded catalog."
    }
    val entries = remember(bundled, online) { bundled + online }
    val results = remember(query, category, entries) {
        entries.filter { (category == "All" || category == it.category) && it.name.contains(query.trim(), true) }
    }
    AlertDialog(
        onDismissRequest = { show = false },
        title = { Text("AutoEQ") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text("${bundled.size} bundled · ${online.size} catalog profiles", style = MaterialTheme.typography.labelMedium)
                    TextButton(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val offline = PlaybackQolPreferences(context).offlineOnlyMode
                                val result = withContext(Dispatchers.IO) { repository.index(offline) }
                                online = result.entries
                                status = when {
                                    offline -> "Offline mode is on."
                                    result.stale -> "Using the last downloaded catalog."
                                    online.isEmpty() -> "Catalog unavailable. Bundled profiles still work."
                                    else -> "Catalog ready."
                                }
                            } finally { busy = false }
                        }
                    }) { Text("Load online catalog") }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Find headphones") })
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (label in listOf("All", "Over-Ear", "In-Ear", "Earbuds", "Other")) {
                            FilterChip(selected = category == label, onClick = { category = label }, label = { Text(label) })
                        }
                    }
                    OutlinedTextField(pasted, { pasted = it.take(AutoEqRepository.MAX_TEXT + 1) }, Modifier.fillMaxWidth(), maxLines = 3, label = { Text("Paste preset text") })
                    Row {
                        TextButton(enabled = !busy, onClick = { choose.launch(arrayOf("text/*", "application/octet-stream")) }) { Text("Open file") }
                        TextButton(enabled = !busy && pasted.isNotBlank(), onClick = { load { AutoEqRepository.parseText(pasted, "Imported EQ") } }) { Text("Apply text") }
                    }
                    Text("Use Save Preset after applying a profile to keep it in your library.", style = MaterialTheme.typography.bodySmall)
                    if (results.isEmpty()) Text("No matching profiles")
                }
                items(results) { entry ->
                    TextButton(enabled = !busy, onClick = {
                        val offline = PlaybackQolPreferences(context).offlineOnlyMode
                        load { repository.profile(entry, offline) }
                    }) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(entry.name)
                            Text(entry.category + if (entry.preset != null) " · Bundled" else " · " + entry.path.substringBefore('/'), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { show = false }) { Text("Close") } }
    )
}
