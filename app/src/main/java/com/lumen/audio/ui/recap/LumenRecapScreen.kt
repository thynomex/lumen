package com.lumen.audio.ui.recap

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.palette.graphics.Palette
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.util.LocalArtwork
import com.lumen.audio.util.SongDownloader
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.*
import java.util.TimeZone

private const val recapYear = 2026
private const val neutral = 0xff8e9299.toInt()

private suspend fun artwork(context: Context, url: String): Bitmap? = withContext(Dispatchers.IO) {
    try {
        val offline = context.getSharedPreferences("AppSettings",0).getBoolean("offline_only_mode",false)
        if (offline && url.startsWith("http")) return@withContext null
        val raw = LocalArtwork.loadBitmap(context, url, 640) ?: return@withContext null
        if (raw.config == Bitmap.Config.ARGB_8888) raw else raw.copy(Bitmap.Config.ARGB_8888,false)
    } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
}
private fun tint(art: Bitmap?) = art?.let { Palette.from(it).generate().getDominantColor(neutral) } ?: neutral

@Composable
internal fun RecapBanner2026(open: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val year = remember { RecapMotion.yearBounds(recapYear,TimeZone.getDefault()) }
    val top by produceState<com.lumen.audio.data.db.RecapTrackRow?>(null, year) {
        val database = MusicDatabase.getDatabase(app)
        database.invalidationTracker.createFlow("history_events",emitInitialState = true).collect {
            value = database.playlistDao().recapTracks(year.first,year.second).firstOrNull()
        }
    }
    val song = top ?: return
    val art by produceState<Pair<Bitmap?, Int>>(null to neutral, recapYear, song.songId, song.thumbnailUrl) {
        value = withContext(Dispatchers.IO) {
            val bitmap = song.thumbnailUrl?.let { artwork(app,it) }
            bitmap to tint(bitmap)
        }
    }
    Surface(modifier = Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp).clickable(onClick=open),
        shape = RoundedCornerShape(24.dp), color = Color(androidx.core.graphics.ColorUtils.blendARGB(art.second,android.graphics.Color.BLACK,.58f))) {
        Row(Modifier.padding(18.dp),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Your 2026 Recap",style=MaterialTheme.typography.headlineSmall,color=Color.White)
                Text("Play your listening story",color=Color.White)
            }
            art.first?.let { Image(it.asImageBitmap(),null,Modifier.size(72.dp)) }
        }
    }
}

@Composable
internal fun LumenRecapScreen(player: PlayerSharedViewModel, close: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    var period by remember { mutableStateOf(RecapPeriod.YEAR) }
    var hub by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    var playlist by remember { mutableStateOf(false) }
    var sound by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("") }
    var exporting by remember { mutableStateOf<Job?>(null) }
    var position by remember(period) { mutableLongStateOf(0L) }
    var failure by remember(period) { mutableStateOf(false) }
    val story by key(period) { produceState<RecapCanvas?>(null, period) {
        value = null
        val selected = period
        try {
            value = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val zone = TimeZone.getDefault()
                val window = if (selected == RecapPeriod.YEAR) RecapMotion.yearBounds(recapYear, zone) else selected.startMs(now,zone) to now
                val stats = RecapStorySource(MusicDatabase.getDatabase(app)).loadRange(window.first,window.second,zone)
                val urls = listOfNotNull(stats.topTracks.firstOrNull()?.thumbnailUrl,stats.topArtists.firstOrNull()?.thumbnailUrl).distinct()
                val images = urls.mapNotNull { url -> artwork(app,url)?.let { url to it } }.toMap()
                RecapCanvas(stats,if (selected == RecapPeriod.YEAR) recapYear.toString() else selected.label,images,tint(images.values.firstOrNull()))
            }
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { failure = true }
    } }
    val data = story
    val ready = data != null && data.stats.totals.playCount > 0
    val running = ready && active && !held && !hub && !playlist && exporting == null
    val scene by remember(period) { derivedStateOf { RecapMotion.at(position) } }
    DisposableEffect(view, active, ready, hub) {
        val old = view.keepScreenOn
        if (active && ready && !hub) view.keepScreenOn = true
        onDispose { view.keepScreenOn = old }
    }
    LaunchedEffect(running) {
        if (running) {
            var previous = withFrameNanos { it }
            while (isActive) {
                val current = withFrameNanos { it }
                val elapsed = (current - previous).coerceAtLeast(0L) / 1_000_000L
                previous += elapsed * 1_000_000L
                position += elapsed
                if (position >= RecapMotion.durationMs) { hub = true; break }
            }
        }
    }
    BackHandler { if (!hub && ready) hub = true else close() }
    if (data != null && sound && ready && !hub) {
        val trackIndex = when (scene) { RecapScene.Opening, RecapScene.Plays, RecapScene.Discovery, RecapScene.TopSong, RecapScene.TopArtist, RecapScene.Summary -> 0; RecapScene.Time, RecapScene.Tracks, RecapScene.Countdown -> scene.ordinal % 3; else -> (scene.ordinal + 1) % 3 }; val track = data.stats.topTracks.getOrNull(trackIndex) ?: data.stats.topTracks.firstOrNull()
        if (track != null) RecapPreview(app, player, track.songId, track.thumbnailUrl, running) { status = it }
    }
    fun export(video: Boolean) {
        if (data == null || exporting != null) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                status = "Preparing export…"
                RecapMediaExporter.export(app,data,video) { status = "Saving $it%" }
                status = if (video) "Video saved to Movies" else "13 images saved to Pictures"
            } catch (cancelled: CancellationException) { status = "Export cancelled"; throw cancelled }
            catch (_: Exception) { status = "Export failed. Check storage and encoder support." }
            finally { exporting = null }
        }
        exporting = job
        job.start()
    }
    if (hub || !ready || data == null) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Text("Listening Recap",style=MaterialTheme.typography.headlineLarge)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                RecapPeriod.entries.forEach { choice ->
                    FilterChip(selected=choice==period,onClick={ period=choice; status=""; hub=true },enabled=exporting==null,
                        label={ Text(if (choice==RecapPeriod.YEAR) "2026" else choice.label) })
                }
            }
            when {
                failure -> Text("Unable to read listening history.")
                data == null -> CircularProgressIndicator()
                !ready -> Text("No qualifying plays for this period. Listen to a song for at least 30 seconds to include it.")
                else -> {
                    val slide = remember(data) { RecapStoryModel.build(data.stats,period).last() }
                    Text(data.period + " · " + slide.totalMinutes + " min · " + data.stats.distinctTrackCount + " songs")
                    Button(enabled=exporting==null,onClick={ position=0; held=false; hub=false }) { Text("Play story") }
                    RecapPlaylistAction(slide,data.accent,playlist) { playlist=it }
                    if (exporting==null) {
                        OutlinedButton(onClick={ export(false) }) { Text("Save all 13 images") }
                        OutlinedButton(onClick={ export(true) }) { Text("Save silent video") }
                    } else Button(onClick={ exporting?.cancel() }) { Text("Cancel export") }
                    Text(status)
                    slide.playlistTracks.forEachIndexed { i, row -> Text((i+1).toString() + ".  " + row.title + " · " + row.artist) }
                }
            }
            TextButton(onClick=close) { Text("Close") }
        }
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Canvas(Modifier.fillMaxSize().pointerInput(data) {
            detectTapGestures(onPress={ held=true; try { tryAwaitRelease() } finally { held=false } },
                onLongPress={}, onTap={ point ->
                    val index = scene.ordinal + if (point.x < size.width * .4f) -1 else 1
                    if (index >= RecapScene.entries.size) hub=true else position=RecapScene.entries[index.coerceAtLeast(0)].startMs
                })
        }.pointerInput(data) {
            var drag=0f
            detectVerticalDragGestures(onDragStart={drag=0f},onDragEnd={
                if (drag < -80.dp.toPx()) hub=true else if (drag > 80.dp.toPx()) close()
            }) { change,amount -> change.consume(); drag+=amount }
        }) {
            val c = drawContext.canvas.nativeCanvas
            val scale = minOf(size.width/1080f,size.height/1920f)
            c.save()
            c.translate((size.width-1080f*scale)/2,(size.height-1920f*scale)/2)
            c.scale(scale,scale)
            data.draw(c,position)
            c.restore()
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding(),horizontalArrangement=Arrangement.SpaceBetween) {
            TextButton(onClick={hub=true}) { Text("Recap library",color=Color.White) }
            TextButton(onClick={ sound = !sound; status="" }) { Text(if (sound) "Mute" else "Preview audio",color=Color.White) }
            TextButton(onClick=close) { Text("Close",color=Color.White) }
        }
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp)) {
            if (status.isNotEmpty()) Text(status, color = Color.White)
            LinearProgressIndicator(progress = { (position.toFloat() / RecapMotion.durationMs).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(), color = Color.White, trackColor = Color.White.copy(alpha = .25f))
        }
    }
}

@Composable
private fun RecapPreview(app: Context, player: PlayerSharedViewModel, id: String, art: String?, playing: Boolean, message: (String) -> Unit) {
    // Keep a single pause owner for the entire preview, including transitions between songs.
    val currentSong by player.currentSong.collectAsState()
    val currentIndex by player.currentSongIndex.collectAsState()
    val original = remember { currentSong }
    val originalIndex = remember { currentIndex }
    val revision = remember { player.queueRevision }
    var pausedByPreview by remember { mutableStateOf(false) }
    var previewSuperseded by remember { mutableStateOf(false) }
    var failed by remember(id) { mutableStateOf(false) }
    val playerPlaying by player.isPlaying.collectAsState()
    val sameSelection = currentSong === original && currentIndex == originalIndex && player.queueRevision == revision
    DisposableEffect(player) {
        onDispose {
            if (pausedByPreview && player.currentSong.value === original && player.currentSongIndex.value == originalIndex &&
                player.queueRevision == revision && !player.isPlaying.value) player.playAudio()
        }
    }
    if (!sameSelection || previewSuperseded || failed) {
        LaunchedEffect(sameSelection, failed, previewSuperseded) {
            if (!sameSelection) previewSuperseded = true
            if (pausedByPreview && failed && sameSelection && !player.isPlaying.value) player.playAudio()
            pausedByPreview = false
        }
        return
    }
    val uri by key(id) {
        produceState<Uri?>(null, id) {
            value = withContext(Dispatchers.IO) {
                val local = id.toLongOrNull()
                if (local != null && art?.startsWith("http") != true) {
                    if (art?.startsWith("content://") == true || art?.startsWith("file://") == true) Uri.parse(art)
                    else ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,local)
                } else SongDownloader.getDownloadedUri(app,id)
            }
            if (value == null) message("Audio previews need a local or downloaded track") else message("")
        }
    }
    val source = uri ?: return
    val preview = remember(source) { MediaPlayer() }
    var prepared by remember(source) { mutableStateOf(false) }
    DisposableEffect(preview) {
        try {
            preview.setOnPreparedListener { prepared = true }
            preview.setOnErrorListener { _,_,_ -> failed = true; message("Preview unavailable"); true }
            preview.setDataSource(app,source)
            preview.prepareAsync()
        } catch (_: Exception) { failed = true; message("Preview unavailable") }
        onDispose {
            preview.setOnPreparedListener(null)
            preview.setOnErrorListener(null)
            preview.release()
        }
    }
    LaunchedEffect(prepared, playing, playerPlaying) {
        if (!prepared) return@LaunchedEffect
        try {
            when {
                !playing -> if (preview.isPlaying) preview.pause()
                playerPlaying && !pausedByPreview -> {
                    pausedByPreview = true
                    player.pauseAudio()
                }
                playerPlaying -> {
                    if (preview.isPlaying) preview.pause()
                    pausedByPreview = false
                    previewSuperseded = true
                }
                else -> preview.start()
            }
        } catch (_: IllegalStateException) { failed = true; message("Preview unavailable") }
    }
}
