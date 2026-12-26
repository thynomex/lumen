package com.lumen.audio.ui.player

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.graphics.drawable.toBitmap
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.SnackbarController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Render once per edit so the preview and the shared image always use the same layout. */
@Composable
internal fun LyricShareControls(
    song: SongItem?,
    lines: List<String>,
    accent: Color,
    contentColor: Color,
    onCancel: () -> Unit,
    onOpenStudio: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var format by remember { mutableStateOf(LyricShareCardRenderer.Format.PORTRAIT) }
    var alignment by remember { mutableStateOf(LyricShareCardRenderer.Alignment.LEFT) }
    var sharing by remember { mutableStateOf(false) }
    var enlarged by remember { mutableStateOf(false) }
    val artKey = song?.getArtworkCacheKey()
    val artwork by produceState<Bitmap?>(null, artKey) {
        value = null
        if (song != null) {
            val request = ImageRequest.Builder(context).data(song.getArtworkModel()).size(512)
                .allowHardware(false).networkCachePolicy(CachePolicy.DISABLED).build()
            val result = context.imageLoader.execute(request) as? SuccessResult
            value = withContext(Dispatchers.Default) { result?.drawable?.toBitmap() }
        }
    }
    val title = song?.title.orEmpty()
    val artist = song?.artist.orEmpty()
    var preview by remember(title, artist, lines, format, alignment, artwork, accent) { mutableStateOf<ByteArray?>(null) }
    var error by remember(title, artist, lines, format, alignment, artwork, accent) { mutableStateOf<String?>(null) }
    LaunchedEffect(title, artist, lines, format, alignment, artwork, accent) {
        if (lines.isEmpty()) return@LaunchedEffect
        delay(120)
        try {
            preview = LyricShareCardRenderer.render(title, artist, lines, accent.toArgb(), artwork, format, alignment)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "Could not render this card."
        }
    }

    fun share(story: Boolean) {
        val png = preview ?: return
        val selectedFormat = format
        val selectedAlignment = alignment
        val cover = artwork
        sharing = true
        error = null
        scope.launch {
            try {
                val image = if (story && selectedFormat != LyricShareCardRenderer.Format.STORY) {
                    LyricShareCardRenderer.render(title, artist, lines, accent.toArgb(), cover,
                        LyricShareCardRenderer.Format.STORY, selectedAlignment)
                } else png
                LyricShareCardRenderer.share(context, image, instagramStory = story)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "Could not share the card. Try again."
            } finally { sharing = false }
        }
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (lines.isNotEmpty()) {
            val image = preview
            Box(Modifier.size(width = 82.dp, height = 118.dp), contentAlignment = Alignment.Center) {
                if (image != null) {
                    AsyncImage(image, "Enlarge lyric card", Modifier.fillMaxSize().clickable { enlarged = true })
                } else if (error == null) CircularProgressIndicator(Modifier.size(24.dp), color = contentColor)
            }
            if (enlarged) Dialog(onDismissRequest = { enlarged = false }) {
                AsyncImage(image, "Lyric card preview", Modifier.fillMaxWidth().aspectRatio(1080f / format.height)
                    .clickable { enlarged = false })
            }
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(error ?: "${lines.size}/${LyricShareCardRenderer.MAX_LINES} lines · ${lines.sumOf { it.length }}/${LyricShareCardRenderer.MAX_CHARACTERS} characters",
                color = contentColor, style = MaterialTheme.typography.labelMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LyricShareCardRenderer.Format.entries.forEach { option ->
                    FilterChip(selected = format == option, onClick = { format = option }, label = { Text(option.label) })
                }
                LyricShareCardRenderer.Alignment.entries.forEach { option ->
                    FilterChip(selected = alignment == option, onClick = { alignment = option }, label = { Text(option.label) })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel) { Text("Cancel", color = contentColor) }
                Button(enabled = lines.isNotEmpty() && !sharing, onClick = onOpenStudio) { Text("Lyrics Studio") }
                TextButton(enabled = preview != null && !sharing, onClick = { share(false) }) { Text("Share") }
                TextButton(enabled = lines.isNotEmpty(), onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                        ClipData.newPlainText("Lyrics", lines.joinToString("\n")))
                    SnackbarController.showMessage("Lyrics copied")
                }) { Text("Copy text", color = contentColor) }
                TextButton(enabled = preview != null && !sharing, onClick = { share(true) }) {
                    Text("Instagram Story", color = contentColor)
                }
            }
        }
    }
}
