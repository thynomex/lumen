package com.lumen.audio.ui.player

import com.lumen.audio.model.ArtistCredit
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.lumen.audio.audio.dolby.SpatialAudioRouting
import com.lumen.audio.model.SongItem
import com.lumen.audio.service.dac.AudioRouteState
import com.lumen.audio.service.dac.UsbDacManager
import com.lumen.audio.ui.SnackbarController
import java.util.Locale

internal fun resolveProviderDisplayName(song: SongItem, route: AudioRouteState): String {
    val raw = route.provider?.takeIf { it.isNotBlank() }
    if (raw != null) return raw
    return when {
        !song.videoId.isNullOrBlank() -> "YouTube Music"
        else -> "Local Device"
    }
}

internal fun resolveQualityTierLabel(route: AudioRouteState): String {
    val codec = route.codecLabel.orEmpty().uppercase(Locale.ROOT)
    val sr = route.sampleRateHz ?: 0
    val kbps = route.bitrateKbps ?: 0
    return when {
        (codec.contains("FLAC") || codec.contains("ALAC") || codec.contains("PCM") || codec.contains("WAV")) && sr > 48_000 -> "Hi-Res Lossless"
        codec.contains("FLAC") || codec.contains("ALAC") || codec.contains("PCM") || codec.contains("WAV") -> "Lossless Audio"
        codec.contains("ATMOS") || codec.contains("E-AC-3") || codec.contains("AC-4") -> "Spatial Audio"
        kbps >= 256 -> "High Quality"
        else -> "Standard Audio"
    }
}

internal fun buildCodecBadgeLabel(route: AudioRouteState, dolbyEnabled: Boolean): String {
    val shortCodec = route.shortCodecBadge?.takeIf { it.isNotBlank() } ?: "AAC"
    return if (dolbyEnabled && !shortCodec.contains("ATMOS", ignoreCase = true)) {
        "Dolby • $shortCodec"
    } else {
        shortCodec
    }
}

internal fun buildCodecBitrateDetail(route: AudioRouteState): String {
    val shortCodec = route.shortCodecBadge.orEmpty().uppercase(Locale.ROOT)
    if (shortCodec == "FLAC") {
        val rate = route.bitrateKbps?.takeIf { it > 0 } ?: return ""
        return "${java.text.NumberFormat.getIntegerInstance().format(rate)} kbps"
    }
    val isLossless = shortCodec == "ALAC" || shortCodec == "WAV" || shortCodec == "PCM"
    val measuredKbps = route.bitrateKbps?.takeIf { kbps ->
        kbps > 0 && kbps != 44 && kbps != 48 && kbps != 96 && (!isLossless || kbps >= 350)
    }
    val kbps = measuredKbps ?: when (shortCodec) {
        "OPUS", "OGG" -> 160
        "MP3" -> 320
        "ALAC", "WAV", "PCM" -> 1411
        else -> 128
    }
    return "${java.text.NumberFormat.getIntegerInstance().format(kbps)} kbps"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TrackInfoSpecsSheet(
    song: SongItem,
    durationMs: Int,
    onDismiss: () -> Unit,
    onShareClick: () -> Unit
) {
    val context = LocalContext.current
    val route by UsbDacManager.state.collectAsStateWithLifecycle()
    val spatial by SpatialAudioRouting.diagnostics.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Overview, 1 = Audio Specs

    val providerName = resolveProviderDisplayName(song, route)
    val isOnlineSong = !song.videoId.isNullOrBlank()
    val codecLabel = route.codecLabel ?: if (isOnlineSong) "AAC-LC" else "PCM / Local"
    val codecDesc = route.codecDescription ?: "Digital Audio Stream"
    val qualityTier = resolveQualityTierLabel(route)
    val bitrateText = route.bitrateKbps?.let { "$it kbps" }
    val sampleRateText = route.sampleRateHz?.let { sr ->
        if (sr % 1000 == 0) "${sr / 1000} kHz" else String.format(Locale.US, "%.1f kHz", sr / 1000.0)
    } ?: "44.1 kHz"
    val isLosslessCodec = codecLabel.uppercase(Locale.US).let { c ->
        c.contains("FLAC") || c.contains("ALAC") || c.contains("PCM") || c.contains("WAV") || c.contains("DSD")
    }
    val bitDepthText = route.bitDepthLabel?.takeIf { it.isNotBlank() && (!it.equals("Variable Bit Depth", ignoreCase = true) || isLosslessCodec) }
    val loudnessText = song.lufs?.let { String.format(Locale.US, "%.1f LUFS", it) } ?: "-14.0 LUFS"

    fun copyText(label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
        SnackbarController.showMessage("Copied $label")
    }

    val albumName = song.albumName?.takeIf { it.isNotBlank() }
    val tags by androidx.compose.runtime.produceState<Pair<String?, String?>>(null to null, song.id, song.path, song.artworkVersion) {
        value = null to null
        if (isOnlineSong) return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, song.contentUri)
                fun tag(key: Int) = retriever.extractMetadata(key)?.trim()?.takeIf(String::isNotEmpty)
                tag(android.media.MediaMetadataRetriever.METADATA_KEY_GENRE) to
                    tag(android.media.MediaMetadataRetriever.METADATA_KEY_YEAR)
            } catch (_: RuntimeException) { null to null }
            catch (_: java.io.IOException) { null to null }
            finally { runCatching { retriever.release() } }
        }
    }
    val advisory = if (song.isExplicit) "Explicit" else "No explicit flag"
    val fullSummary = buildString {
        appendLine("${song.title} — ${ArtistCredit.display(song.artist)}")
        if (albumName != null) appendLine("Album: $albumName")
        tags.first?.let { appendLine("Genre · $it") }
        tags.second?.let { appendLine("Year · $it") }
        appendLine(advisory)
        appendLine("Source: $providerName")
        append("Format: $codecLabel • $qualityTier")
        bitrateText?.let { append(" • $it") }
        append(" • $sampleRateText")
        bitDepthText?.let { append(" • $it") }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "Track Info & Specs",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Track hero card with Copy Info + Share
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        AsyncImage(
                            model = song.getArtworkModel(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(14.dp))
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = ArtistCredit.display(song.artist),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { copyText("track info", fullSummary) },
                            modifier = Modifier.weight(1f),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Copy Info", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                onDismiss()
                                onShareClick()
                            },
                            modifier = Modifier.weight(1f),
                            shape = CircleShape
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Share", maxLines = 1)
                        }
                    }
                }
            }

            androidx.compose.material3.TextButton(onClick = {
                val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_TEXT, fullSummary)
                }
                context.startActivity(android.content.Intent.createChooser(share, "Share audio specs"))
            }) { Text("Share audio specs") }

            // Technical badge chips
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SpecPillChip(Icons.Rounded.CloudDone, "Source: $providerName")
                SpecPillChip(Icons.Rounded.AudioFile, codecLabel)
                SpecPillChip(Icons.Rounded.Star, qualityTier)
                bitrateText?.let { SpecPillChip(Icons.Rounded.Waves, it) }
                SpecPillChip(Icons.Rounded.GraphicEq, sampleRateText)
                bitDepthText?.let { SpecPillChip(Icons.Rounded.Memory, it) }
                SpecPillChip(Icons.Rounded.VolumeUp, loudnessText)
            }

            // Overview | Audio Specs segmented pill tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf("Overview", "Audio Specs").forEachIndexed { idx, label ->
                    val selected = selectedTab == idx
                    Surface(
                        onClick = { selectedTab = idx },
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (selected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (selectedTab == 0) {
                SectionLabel("GENERAL METADATA")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CopyableSpecRow(Icons.Rounded.MusicNote, "Song Title", song.title) {
                        copyText("Song Title", song.title)
                    }
                    CopyableSpecRow(Icons.Rounded.Person, "Song Artist", ArtistCredit.display(song.artist)) {
                        copyText("Song Artist", ArtistCredit.display(song.artist))
                    }
                    if (albumName != null) {
                        CopyableSpecRow(Icons.Rounded.Album, "Album", albumName) {
                            copyText("Album", albumName)
                        }
                    }
                    tags.first?.let { CopyableSpecRow(Icons.Rounded.MusicNote, "Genre", it) { copyText("Genre", it) } }
                    tags.second?.let { CopyableSpecRow(Icons.Rounded.Album, "Release year", it) { copyText("Year", it) } }
                    CopyableSpecRow(Icons.Rounded.MusicNote, "Content advisory", advisory) { copyText("Content advisory", advisory) }
                    val formattedDur = formatDuration((if (durationMs > 0) durationMs else song.duration.toInt()).toLong())
                    CopyableSpecRow(Icons.Rounded.Timer, "Duration", formattedDur) {
                        copyText("Duration", formattedDur)
                    }
                    val sourceId = song.videoId?.takeIf { it.isNotBlank() }
                        ?: song.path?.takeIf { it.isNotBlank() }
                        ?: song.id.toString()
                    CopyableSpecRow(Icons.Rounded.CloudDone, "Source & Track ID", "$providerName • $sourceId") {
                        copyText("Track ID", sourceId)
                    }
                }
            } else {
                SectionLabel("CODEC")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CopyableSpecRow(Icons.Rounded.AudioFile, codecLabel, codecDesc) {
                        copyText("Codec", "$codecLabel — $codecDesc")
                    }
                    val channelLabel = when (route.channelCount) {
                        1 -> "Mono (1 ch)"
                        2 -> "Stereo (2 ch)"
                        6 -> "5.1 Surround (6 ch)"
                        8 -> "7.1 Surround (8 ch)"
                        null -> "Stereo"
                        else -> "${route.channelCount} channels"
                    }
                    CopyableSpecRow(
                        Icons.Rounded.GraphicEq,
                        "Stream Format",
                        listOfNotNull(bitrateText, sampleRateText, bitDepthText, channelLabel).joinToString(" • ")
                    ) {
                        copyText("Stream Format", route.source ?: "$codecLabel • $sampleRateText")
                    }
                    route.decoded?.let { decoded ->
                        CopyableSpecRow(Icons.Rounded.Memory, "Decoded PCM", decoded) {
                            copyText("Decoded PCM", decoded)
                        }
                    }
                    CopyableSpecRow(Icons.Rounded.Speaker, "Active Output Route", "${route.device} • ${route.output}") {
                        copyText("Output Route", "${route.device} (${route.output})")
                    }
                    val spatialMode = spatial.currentMode.name.lowercase(Locale.ROOT)
                        .replace('_', ' ')
                        .replaceFirstChar { it.uppercase() }
                    CopyableSpecRow(Icons.Rounded.Headphones, "Spatial Audio Engine", spatialMode) {
                        copyText("Spatial Audio", spatialMode)
                    }
                }
            }
        }
    }
}

@Composable
private fun SpecPillChip(icon: ImageVector, text: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun CopyableSpecRow(
    icon: ImageVector,
    label: String,
    value: String,
    onCopy: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
            }
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = "Copy $label",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
