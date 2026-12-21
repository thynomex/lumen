package com.lumen.audio.ui.recap

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.data.db.PlaylistEntity
import com.lumen.audio.data.innertube.AccountManager
import com.lumen.audio.data.innertube.YouTubePlaylistEdits
import com.lumen.audio.model.SongItem
import com.lumen.audio.service.PlaybackQolPreferences
import com.lumen.audio.model.toPlaylistSongEntity
import com.lumen.audio.ui.SnackbarController
import com.lumen.audio.ui.library.AddToYouTubePlaylist
import com.lumen.audio.util.LocalArtwork
import com.lumen.audio.util.LocalArtworkSource
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream

internal fun recapArtworkModel(url: String?): Any? {
    if (url == null) return null
    val uri = if (url.startsWith('/')) Uri.fromFile(File(url)) else Uri.parse(url)
    return if (uri.scheme == "file" || uri.authority == "media")
        LocalArtworkSource(uri, uri.path?.takeIf { uri.scheme == "file" }, 0, LocalArtwork.revision(uri))
    else url
}

internal fun recapImageRequest(context: Context, url: String?, offline: Boolean) = ImageRequest.Builder(context)
    .data(recapArtworkModel(url)).networkCachePolicy(if (offline) CachePolicy.DISABLED else CachePolicy.ENABLED)

internal suspend fun loadRecapArtwork(context: Context, primary: String?, fallback: String?, size: Int, offline: Boolean): Bitmap? {
    for (url in listOfNotNull(primary, fallback).distinct()) {
        val result = context.imageLoader.execute(recapImageRequest(context, url, offline).size(size).allowHardware(false).build())
        (result.drawable as? BitmapDrawable)?.bitmap?.let { return it }
    }
    return null
}

private suspend fun writeCover(context: Context, slide: RecapStorySlide, accent: Int, output: OutputStream) {
    val offline = com.lumen.audio.service.PlaybackQolPreferences(context).offlineOnlyMode
    val covers = slide.topTracks.mapNotNull { track ->
        loadRecapArtwork(context, track.artworkUrl, null, 500, offline)
    }.take(4)
    val image = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(image)
        canvas.drawColor(accent)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        covers.forEachIndexed { index, cover ->
            val side = minOf(cover.width, cover.height)
            val x = (cover.width - side) / 2
            val y = (cover.height - side) / 2
            val left = index % 2 * 500
            val top = index / 2 * 500
            canvas.drawBitmap(cover, Rect(x, y, x + side, y + side), Rect(left, top, left + 500, top + 500), paint)
        }
        paint.color = 0xDE18151D.toInt()
        canvas.drawRect(0f, 782f, 1000f, 1000f, paint)
        paint.color = android.graphics.Color.WHITE
        paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        paint.textSize = 66f
        canvas.drawText("Lumen Recap", 44f, 879f, paint)
        paint.textSize = 43f
        canvas.drawText(slide.period.label, 46f, 947f, paint)
        if (!image.compress(Bitmap.CompressFormat.PNG, 100, output)) throw IOException("Couldn't save recap cover")
    } finally { image.recycle() }
}

internal suspend fun saveRecapImage(context: Context, prefix: String, png: ByteArray) = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "${prefix}_${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Lumen")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("Could not create a gallery entry")
    var published = false
    try {
        val output = resolver.openOutputStream(uri) ?: throw IOException("Could not open the gallery image")
        output.use { it.write(png) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            check(resolver.update(uri, ready, null, null) == 1)
        }
        published = true
    } finally {
        if (!published) runCatching { resolver.delete(uri, null, null) }
    }
}

private suspend fun saveDeviceRecap(context: Context, name: String, songs: List<SongItem>, image: ByteArray) =
    withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "recap_covers").also { it.mkdirs() }
        val cover = File.createTempFile("recap-", ".png", dir)
        var saved = false
        try {
            cover.writeBytes(image)
            val playlist = PlaylistEntity(title = name, thumbnailUrl = Uri.fromFile(cover).toString())
            withContext(kotlinx.coroutines.NonCancellable) {
                MusicDatabase.getDatabase(context).playlistDao().createPlaylistWithSongs(
                    playlist, songs.map { it.toPlaylistSongEntity(0) })
                saved = true
            }
        } finally { if (!saved) cover.delete() }
    }

internal enum class RecapDestination(val label: String) {
    DEVICE("Device playlist"), GALLERY("Gallery cover"), YOUTUBE("Private YouTube playlist")
}

/** Each destination commits independently. A retry skips every confirmed write. */
internal suspend fun saveRecapDestinations(
    targets: Set<RecapDestination>,
    saved: Set<RecapDestination>,
    save: suspend (RecapDestination) -> Unit
): Set<RecapDestination> {
    val completed = saved.toMutableSet()
    for (destination in targets - saved) {
        try {
            save(destination)
            completed += destination
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the remaining destinations available even if one is unavailable.
        }
    }
    return completed
}

@Composable
internal fun RecapPlaylistAction(
    slide: RecapStorySlide, accent: Int, opened: Boolean, onOpenChange: (Boolean) -> Unit
) {
    TextButton(enabled = slide.playlistTracks.isNotEmpty(), onClick = { onOpenChange(true) }) {
        Text("Save recap playlist")
    }
    if (!opened) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The history observer can emit while saving. Keep the displayed snapshot stable during this dialog.
    val snapshot = remember { slide }
    val coverColor = remember { accent }
    val name = "Recap ${snapshot.period.label}"
    var saving by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(emptySet<RecapDestination>()) }
    var saved by remember { mutableStateOf(emptySet<RecapDestination>()) }
    var status by remember { mutableStateOf<String?>(null) }
    val songs = remember(snapshot) {
        snapshot.playlistTracks.map { track ->
            val local = track.id.toLongOrNull()
            if (local != null && track.artworkUrl?.startsWith("http") != true)
                SongItem(local, track.title, track.artist, -1L, track.artworkUrl, 0L, 0L)
            else SongItem.createOnlineSong(track.id, track.title, track.artist, null, 0, track.artworkUrl)
        }
    }
    val all = RecapDestination.entries.toSet()
    val online = AccountManager.isLoggedIn(context) && !PlaybackQolPreferences(context).offlineOnlyMode
    var cover by remember { mutableStateOf<ByteArray?>(null) }
    suspend fun coverBytes(): ByteArray {
        cover?.let { return it }
        return withContext(Dispatchers.IO) {
            val output = ByteArrayOutputStream()
            writeCover(context, snapshot, coverColor, output)
            output.toByteArray()
        }.also { cover = it }
    }
    fun save(targets: Set<RecapDestination>) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                saved = saveRecapDestinations(targets, saved) { destination ->
                    status = "Saving ${destination.label.lowercase()}…"
                    when (destination) {
                        RecapDestination.DEVICE -> saveDeviceRecap(context, name, songs, coverBytes())
                        RecapDestination.GALLERY -> {
                            check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
                                context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED)
                            saveRecapImage(context, "Lumen_Recap_Cover", coverBytes())
                        }
                        RecapDestination.YOUTUBE -> {
                            check(AccountManager.isLoggedIn(context) && !PlaybackQolPreferences(context).offlineOnlyMode)
                            YouTubePlaylistEdits.create(name, "PRIVATE", songs)
                        }
                    }
                }
                pending = targets - saved
                if (pending.isEmpty()) {
                    SnackbarController.showMessage(if (saved.size == all.size)
                        "Saved both playlists and the gallery cover" else "Saved $name to your library")
                    onOpenChange(false)
                }
            } finally {
                status = null
                saving = false
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // A denied gallery permission must not discard the two explicitly requested playlists.
        save(pending.ifEmpty { all })
    }
    fun saveCombinedOrRetry() {
        val targets = pending.ifEmpty { all }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && RecapDestination.GALLERY in targets &&
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else save(targets)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) scope.launch {
            saving = true
            try {
                val png = coverBytes()
                withContext(Dispatchers.IO) {
                    val out = context.contentResolver.openOutputStream(uri) ?: throw IOException("Couldn't open image")
                    out.use { it.write(png) }
                }
                SnackbarController.showMessage("Cover saved")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { SnackbarController.showMessage("Couldn't save cover") }
            finally { saving = false }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!saving) onOpenChange(false) }, title = { Text(name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (songs.size == 1) "Your top track" else "Your top ${songs.size} tracks")
                if (saving) Text(status ?: "Saving cover…")
                else {
                    if (pending.isNotEmpty()) {
                        saved.forEach { Text("${it.label} saved") }
                        pending.forEach { Text("${it.label} could not be saved") }
                        TextButton(onClick = ::saveCombinedOrRetry) { Text("Retry unsaved items") }
                    } else if (online) {
                        TextButton(onClick = ::saveCombinedOrRetry) {
                            Text("Save to device and private YouTube playlist, plus cover to gallery")
                        }
                        AddToYouTubePlaylist(songs, initialName = name, onSaved = { onOpenChange(false) })
                    }
                    TextButton(onClick = { export.launch("$name.png") }) { Text("Export cover image") }
                }
            }
        },
        confirmButton = {
            if (pending.isEmpty()) TextButton(enabled = !saving, onClick = { save(setOf(RecapDestination.DEVICE)) }) {
                Text("Save to device")
            }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = { onOpenChange(false) }) { Text("Close") } }
    )
}
