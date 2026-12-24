package com.lumen.audio.ui.library

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.lumen.audio.service.AudioPlaybackService
import com.lumen.audio.ui.SnackbarController
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

internal enum class LibraryCache(val label: String, val directories: Set<String>) {
    AUDIO("Song Audio", setOf("media_cache")),
    IMAGES("Images & Artwork", setOf("image_cache")),
    CANVAS("Canvas Visuals", setOf("canvas-metadata-v1")),
    NETWORK("Network & Temp Files", setOf("spotify_cache", "lastfm_cache", "search_results_v1", "lyrics_cache_v3"));

    fun bytes(context: Context): Long =
        (if (this == CANVAS) com.lumen.audio.ui.canvas.CanvasMediaCache.bytes(context) else 0L) + directories.sumOf { name ->
            File(context.cacheDir, name).walkTopDown().filter(File::isFile).sumOf(File::length)
        }

    @OptIn(ExperimentalCoilApi::class)
    suspend fun clear(context: Context) {
        when (this) {
            AUDIO -> AudioPlaybackService.getCache(context).let { cache -> cache.keys.toList().forEach(cache::removeResource) }
            IMAGES -> {
                com.lumen.audio.util.LocalArtwork.clearCaches(context)
                context.imageLoader.memoryCache?.clear()
                context.imageLoader.diskCache?.clear()
            }
            CANVAS -> com.lumen.audio.ui.canvas.CanvasMediaCache.clear(context)
            NETWORK -> directories.forEach { name ->
                // Durable downloads, backup files and active transfer staging do not live in these directories.
                File(context.cacheDir, name).walkBottomUp().filter { it.isFile && it.extension != "tmp" }.forEach(File::delete)
            }
        }
    }
}

private suspend fun indexAudioFiles(context: Context, paths: List<String>): Boolean = withContext(Dispatchers.IO) {
    val directories = if (paths.isEmpty()) listOf(Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_DOWNLOADS)
        .map(Environment::getExternalStoragePublicDirectory) else paths.map(::File)
    val extensions = setOf("mp3", "flac", "wav", "m4a", "ogg", "aac", "opus", "wma", "amr")
    val unique = linkedSetOf<String>()
    for (dir in directories.filter(File::isDirectory)) {
        for (file in dir.walkTopDown().onEnter { it.toFileWithoutLinks() }) {
            currentCoroutineContext().ensureActive()
            if (file.isFile && file.extension.lowercase() in extensions) unique.add(file.absolutePath)
        }
    }
    for (chunk in unique.chunked(100)) {
        val completed = withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine { continuation ->
                val remaining = AtomicInteger(chunk.size)
                MediaScannerConnection.scanFile(context, chunk.toTypedArray(), null) { _, _ ->
                    if (remaining.decrementAndGet() == 0 && continuation.isActive) continuation.resume(true)
                }
            }
        }
        if (completed == null) return@withContext false
    }
    true
}

private fun File.toFileWithoutLinks(): Boolean =
    Build.VERSION.SDK_INT < 26 || !java.nio.file.Files.isSymbolicLink(toPath())

@Composable
internal fun LibraryMaintenancePanel(player: PlayerSharedViewModel, paths: List<String>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var rebuild by remember { mutableStateOf(false) }
    var rebuildAfterPermission by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf<Set<LibraryCache>>(emptySet()) }
    val sizes by produceState<Map<LibraryCache, Long>>(emptyMap(), revision) {
        value = withContext(Dispatchers.IO) { LibraryCache.entries.associateWith { it.bytes(context) } }
    }
    fun scan(rebuildFirst: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                if (rebuildFirst) withContext(Dispatchers.IO) { LibraryCache.AUDIO.clear(context); LibraryCache.IMAGES.clear(context) }
                val complete = indexAudioFiles(context, paths)
                val indexed = scanLocalFiles(context, player, force = true)
                SnackbarController.showMessage(if (!indexed) "Couldn't read the device library" else if (complete) "Library scan complete" else "MediaStore is still indexing files")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                SnackbarController.showMessage("Couldn't finish the library scan")
            } finally {
                busy = false
                revision++
            }
        }
    }
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scan(rebuildAfterPermission) else SnackbarController.showMessage("Music access is required to scan the library")
    }
    fun requestScan(rebuildFirst: Boolean) {
        rebuildAfterPermission = rebuildFirst
        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) scan(rebuildFirst)
        else request.launch(permission)
    }

    val totalBytes = sizes.values.sum()
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Total Cache Consumed Hero Card (matching official 1.8.2)
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Total Cache Consumed",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = Formatter.formatFileSize(context, totalBytes),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IconButton(enabled = !busy, onClick = { revision++ }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh cache sizes")
                        }
                        FilledTonalButton(
                            enabled = !busy && totalBytes > 0L,
                            onClick = { clear = LibraryCache.entries.toSet() },
                            shape = CircleShape,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            )
                        ) {
                            Text("Clear All", fontWeight = FontWeight.Bold)
                        }
                    }
                }
                val totalFill = (totalBytes.toFloat() / (1024f * 1024f * 1024f)).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { if (totalBytes == 0L) 0f else totalFill.coerceAtLeast(0.03f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
                )
            }
        }

        // Per-category segmented progress cards with individual Trash buttons
        if (sizes.isNotEmpty()) {
            val denom = totalBytes.coerceAtLeast(1L).toFloat()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LibraryCache.entries.forEach { category ->
                    val bytes = sizes[category] ?: 0L
                    val share = (bytes.toFloat() / denom).coerceIn(0f, 1f)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(category.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        Formatter.formatFileSize(context, bytes),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { if (bytes == 0L) 0f else share.coerceAtLeast(0.03f) },
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                                )
                            }
                            IconButton(
                                enabled = !busy && bytes > 0L,
                                onClick = { clear = setOf(category) }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Clear ${category.label}",
                                    tint = if (bytes > 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Database & Scanning card
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !busy) { requestScan(false) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Full Library Rescan", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Re-index local audio folders via MediaStore", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !busy) { rebuild = true }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.RestartAlt, null, tint = MaterialTheme.colorScheme.secondary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Rebuild Database", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Clear audio/artwork caches and re-scan library from scratch", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (busy) {
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }

    if (rebuild || clear.isNotEmpty()) AlertDialog(
        onDismissRequest = { rebuild = false; clear = emptySet() },
        title = { Text(if (rebuild) "Rebuild the library?" else "Clear ${clear.singleOrNull()?.label?.lowercase() ?: "all caches"}?") },
        text = { Text(if (rebuild) "Clear audio and artwork caches and scan the library again." else "Cached content will be downloaded again when needed.") },
        confirmButton = {
            TextButton(onClick = {
                if (rebuild) {
                    rebuild = false
                    requestScan(true)
                } else {
                    val categories = clear
                    clear = emptySet()
                    busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { categories.forEach { it.clear(context) } }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            SnackbarController.showMessage("Couldn't clear the cache")
                        } finally {
                            busy = false
                            revision++
                        }
                    }
                }
            }) { Text(if (rebuild) "Rebuild" else "Clear") }
        },
        dismissButton = { TextButton(onClick = { rebuild = false; clear = emptySet() }) { Text("Cancel") } }
    )
}
