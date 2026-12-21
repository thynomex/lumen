package com.lumen.audio.service

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.data.innertube.NewPipeStreamExtractor
import com.lumen.audio.data.innertube.ResolvedStream
import com.lumen.audio.data.innertube.StreamRequestCache
import com.lumen.audio.data.innertube.StreamSelectionKey
import com.lumen.audio.data.innertube.YouTubeMusic
import com.lumen.audio.model.SongItem
import com.lumen.audio.service.automix.AutoMixAnalysisState
import com.lumen.audio.service.automix.AutoMixPlan
import com.lumen.audio.service.automix.AutoMixUiState
import com.lumen.audio.util.PlaybackStateManager
import com.lumen.audio.viewmodel.PlaybackRestoreSnapshot
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Uses the real service and ExoPlayer. All responses come from loopback or local files. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PlaybackRecoveryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var service: AudioPlaybackService
    private lateinit var viewModel: PlayerSharedViewModel
    private lateinit var firstFile: File
    private lateinit var secondFile: File
    private var bound = false
    private var server: AudioServer? = null
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val previousPreferences = mutableMapOf<String, Any?>()
    private var previousPlayback: PlaybackRestoreSnapshot? = null
    private val connected = CountDownLatch(1)
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as AudioPlaybackService.LocalBinder).getService()
            connected.countDown()
        }
        override fun onServiceDisconnected(name: ComponentName) {}
    }

    @Before fun bindRealPlaybackService() {
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        previousPlayback = PlaybackStateManager.getLastSong(context)?.let {
            PlaybackRestoreSnapshot(it, PlaybackStateManager.getLastQueue(context), PlaybackStateManager.getLastIndex(context),
                PlaybackStateManager.getLastPosition(context))
        }
        listOf("audio_focus", "crossfade_duration", "crossfade_enabled", "crossfade_mode", "automix_enabled", "automix_performance_mode",
            "skip_silence_enabled", "volume_normalization_enabled", "offline_only_mode", "autoplay_enabled", "pause_history").forEach {
            previousPreferences[it] = prefs.all[it]
        }
        // Focus is independently configurable. Disable it so no foreground Activity is needed.
        prefs.edit().putBoolean("audio_focus", false).putFloat("crossfade_duration", 0f)
            .putBoolean("crossfade_enabled", false).putBoolean("automix_enabled", false)
            .putBoolean("skip_silence_enabled", false).putBoolean("offline_only_mode", false)
            .putBoolean("pause_history", false)
            .putBoolean("volume_normalization_enabled", false).commit()
        firstFile = File.createTempFile("playback-first-", ".wav", context.cacheDir).apply { writeBytes(wav()) }
        secondFile = File.createTempFile("playback-second-", ".wav", context.cacheDir).apply { writeBytes(wav()) }
        main {
            bound = context.bindService(Intent(context, AudioPlaybackService::class.java), connection, Context.BIND_AUTO_CREATE)
        }
        assertTrue("Service must bind", bound)
        assertTrue("Service connection timed out", connected.await(10, TimeUnit.SECONDS))
        main {
            service.stop()
            viewModel = PlayerSharedViewModel(context.applicationContext as Application,
                MusicDatabase.getDatabase(context).playlistDao())
            // Keep state flows but disable unrelated artwork, lyrics and database jobs.
            viewModel.cleanupBgScope()
            service.setViewModel(viewModel)
            viewModel.setSongList(listOf(song(101L, firstFile), song(102L, secondFile)))
            viewModel.updateSongIndexOnly(0)
        }
        instrumentation.waitForIdleSync()
    }

    @After fun releasePlaybackService() {
        testScope.cancel()
        server?.close()
        if (::service.isInitialized) main { service.dismissService() }
        if (::viewModel.isInitialized) main { viewModel.cleanupBgScope() }
        if (bound) main { context.unbindService(connection) }
        context.stopService(Intent(context, AudioPlaybackService::class.java))
        if (::firstFile.isInitialized) firstFile.delete()
        if (::secondFile.isInitialized) secondFile.delete()
        val editor = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).edit()
        previousPreferences.forEach { (key, value) ->
            when (value) {
                null -> editor.remove(key)
                is Boolean -> editor.putBoolean(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
            }
        }
        editor.commit()
        val previous = previousPlayback
        if (previous == null) PlaybackStateManager.clear(context)
        else PlaybackStateManager.saveState(context, previous.song, previous.positionMs, previous.queue, previous.index)
    }

    @Test fun manualSkipKeepsOutgoingAudibleUntilBufferedTargetOverlaps() {
        val responseGate = CountDownLatch(1)
        val source = AudioServer(wav(frequencyHz = 550), responseGate).also { server = it }
        firstFile.writeBytes(wav(seconds = 32, frequencyHz = 220))
        val outgoingSong = song(101L, firstFile, 32_000L)
        val skippedSong = song(102L, secondFile)
        val videoId = "manual-skip-${System.nanoTime()}"
        val target = SongItem(103L, "Loopback tone", "Playback test", 0L, null, 12_000L, 0L)
            .apply { contentUri = Uri.parse("innertube://$videoId") }
        main {
            context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).edit()
                .putString("crossfade_mode", "auto").putBoolean("crossfade_enabled", true).commit()
            service.getPlayerInstance().clearMediaItems()
            viewModel.audioService = service
            viewModel.playQueue(listOf(outgoingSong, skippedSong, target, target), 0)
        }
        await("Local tone should be playing") {
            service.getPlayerInstance().isPlaying && service.getPlayerInstance().currentPosition > 100L
        }
        val outgoing = main { service.getPlayerInstance() }
        val originalGain = main { outgoing.volume }
        assertTrue(originalGain > 0f)
        DelayedResolution(videoId).use { resolver ->
            resolver.awaitStarted()
            main {
                viewModel.playNextSong(force = true)
                viewModel.playSongAtIndex(3)
            }
            resolver.awaitPlaybackConsumer()
            val startPosition = main { outgoing.currentPosition }
            await("Outgoing tone should advance through URL resolution") {
                outgoing.isPlaying && outgoing.currentPosition >= startPosition + 200L
            }
            main {
                assertSame(outgoing, service.getPlayerInstance())
                assertEquals(originalGain, outgoing.volume, 0.0001f)
                assertEquals(outgoingSong.id, viewModel.currentSong.value?.id)
                assertEquals(0, viewModel.currentSongIndex.value)
                assertEquals(3, service.pendingQueueIndex)
                assertEquals(0, source.requests.get())
            }
            resolver.complete(source.url)
            assertTrue("Resolved stream should be requested", source.requested.await(6, TimeUnit.SECONDS))
        }
        val waitingPosition = main { outgoing.currentPosition }
        await("Outgoing tone should continue through the stalled HTTP response") {
            outgoing.isPlaying && outgoing.currentPosition >= waitingPosition + 200L
        }
        val standbyField = AudioPlaybackService::class.java.getDeclaredField("nextPlayer").apply { isAccessible = true }
        val incoming = main {
            assertSame(outgoing, service.getPlayerInstance())
            assertEquals(originalGain, outgoing.volume, 0.0001f)
            assertEquals(outgoingSong.title, outgoing.currentMediaItem?.mediaMetadata?.title.toString())
            assertEquals(outgoingSong.id, viewModel.currentSong.value?.id)
            assertEquals(0, viewModel.currentSongIndex.value)
            assertEquals(3, service.pendingQueueIndex)
            (standbyField.get(service) as ExoPlayer).also {
                assertEquals(target.id.toString(), it.currentMediaItem?.mediaId)
                assertEquals(0f, it.volume, 0.0001f)
            }
        }
        responseGate.countDown()
        await("Both players should be audible during the handoff") {
            outgoing.isPlaying && incoming.isPlaying && outgoing.volume in 0.03f..(originalGain * 0.98f) &&
                incoming.volume > 0.03f
        }
        val overlapPositions = main { outgoing.currentPosition to incoming.currentPosition }
        await("Both playback heads should advance together at nonzero gain") {
            outgoing.isPlaying && incoming.isPlaying && outgoing.volume > 0f && incoming.volume > 0f &&
                outgoing.currentPosition > overlapPositions.first + 30L &&
                incoming.currentPosition > overlapPositions.second + 30L
        }
        await("The selected duplicate queue occurrence should be promoted", timeoutMs = 12_000L) {
            service.getPlayerInstance() === incoming && viewModel.currentSongIndex.value == 3
        }
        main {
            assertEquals(target.id, viewModel.currentSong.value?.id)
            assertTrue(viewModel.currentPosition.value > 0)
            assertTrue(incoming.isPlaying)
            assertEquals(originalGain, incoming.volume, 0.0001f)
            assertEquals(target.title, incoming.currentMediaItem?.mediaMetadata?.title.toString())
            assertNull(service.pendingQueueIndex)
            assertFalse(outgoing.isPlaying)
            assertEquals(Player.STATE_IDLE, outgoing.playbackState)
        }
    }

    @Test fun automaticAutoMixUsesGentleIncomingGainAndPromotesStandby() {
        firstFile.writeBytes(wav(seconds = 26, frequencyHz = 220, pulse = true))
        secondFile.writeBytes(wav(seconds = 16, frequencyHz = 440, pulse = true, introMs = 2_000))
        val first = song(182_201L, firstFile, 26_000L)
        val second = song(182_202L, secondFile, 16_000L)
        val standbyField = AudioPlaybackService::class.java.getDeclaredField("nextPlayer").apply { isAccessible = true }
        val planField = AudioPlaybackService::class.java.getDeclaredField("mixPlan").apply { isAccessible = true }
        main {
            context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).edit()
                .putBoolean("crossfade_enabled", false).putBoolean("automix_enabled", true)
                .putString("automix_performance_mode", "EFFICIENT").commit()
            service.getPlayerInstance().clearMediaItems()
            viewModel.audioService = service
            viewModel.playQueue(listOf(first, second), 0)
        }
        val finished = setOf(AutoMixAnalysisState.ANALYSED, AutoMixAnalysisState.FAILED)
        await("AutoMix should prepare a plan and cue a muted second player", timeoutMs = 12_000L) {
            val standby = standbyField.get(service) as? ExoPlayer
            val plan = planField.get(service) as? AutoMixPlan
            val analysis = AutoMixUiState.analysis.value
            service.getPlayerInstance().isPlaying && standby?.playbackState == Player.STATE_READY &&
                !standby.playWhenReady && plan != null && kotlin.math.abs(standby.currentPosition - plan.incomingCueMs) <= 20L &&
                analysis.current in finished && analysis.next in finished
        }
        val outgoing = main { service.getPlayerInstance() }
        val incoming = main { standbyField.get(service) as ExoPlayer }
        val baseGain = main { outgoing.volume }
        assertTrue(baseGain > 0f)
        val cue = main {
            val plan = planField.get(service) as AutoMixPlan
            assertEquals(0f, incoming.volume, 0.0001f)
            viewModel.seekTo((plan.transitionStartMs - 600L).coerceAtLeast(0L).toInt())
            plan.incomingCueMs
        }
        var overlapPosition = 0L
        await("The automatic mix should overlap both players on the gentle incoming curve", timeoutMs = 10_000L) {
            val outgoingGain = outgoing.volume / baseGain
            if (!outgoing.isPlaying || !incoming.isPlaying || outgoingGain !in 0.45f..0.82f) return@await false
            assertNull(service.pendingQueueIndex)
            assertEquals(0, viewModel.currentSongIndex.value)
            assertEquals(1f - outgoingGain * outgoingGain, incoming.volume / baseGain, 0.01f)
            overlapPosition = incoming.currentPosition
            assertTrue("Incoming timeline must advance from the planned cue", overlapPosition > cue)
            true
        }
        await("The automatic handoff should promote the already playing second deck") {
            service.getPlayerInstance() === incoming && viewModel.currentSongIndex.value == 1
        }
        main {
            assertEquals(second.id, viewModel.currentSong.value?.id)
            assertEquals(second.contentUri, viewModel.songUri.value)
            assertEquals(second.contentUri, service.getCurrentSourceUri())
            assertTrue(incoming.isPlaying)
            assertTrue(viewModel.currentPosition.value.toLong() > overlapPosition)
            assertEquals(baseGain, incoming.volume, 0.0001f)
            assertFalse(outgoing.isPlaying)
            assertEquals(Player.STATE_IDLE, outgoing.playbackState)
        }
    }

    @Test fun stalledBufferingRetriesWithoutAPlayerError() {
        val gate = CountDownLatch(1)
        val source = AudioServer(wav(), gate).also { server = it }
        main { service.loadAndPlay(Uri.parse(source.url)) }
        assertTrue(source.requested.await(5, TimeUnit.SECONDS))
        await("The eight-second watchdog should reopen the stalled request", 12_000) { source.requests.get() >= 2 }
        gate.countDown()
        await("The reloaded item should play") { service.getPlayerInstance().isPlaying }
        main { assertEquals(0, viewModel.currentSongIndex.value) }
    }

    @Test fun unreadableContentUriFallsBackToTheSelectedLocalPath() {
        val selection = song(101L, firstFile).apply { contentUri = Uri.parse("content://invalid.lumen.test/audio/101") }
        main {
            viewModel.setSongList(listOf(selection))
            viewModel.updateSongIndexOnly(0)
            service.loadAndPlay(selection.contentUri, startPosition = 1200L, song = selection)
        }
        await("A readable file should recover the broken content URI") {
            val player = service.getPlayerInstance()
            player.currentMediaItem?.localConfiguration?.uri == Uri.fromFile(firstFile) &&
                player.isPlaying && player.currentPosition >= 1200L
        }
    }

    @Test fun autoplayAndOfflinePreferencesGateRecommendationsAndClearPreservesHistory() {
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        main {
            prefs.edit().putBoolean("autoplay_enabled", false).apply()
            assertFalse(viewModel.canExtendQueue())
            prefs.edit().putBoolean("autoplay_enabled", true).putBoolean("offline_only_mode", true).apply()
            assertFalse(viewModel.canExtendQueue())
            prefs.edit().putBoolean("offline_only_mode", false).apply()
            assertTrue(viewModel.canExtendQueue())
            viewModel.setSongList(listOf(song(1, firstFile), song(2, secondFile), song(3, firstFile)))
            viewModel.updateSongIndexOnly(1)
            val oldRevision = viewModel.queueRevision
            viewModel.clearQueue(true)
            assertEquals(listOf(1L, 2L), viewModel.songList.value.map { it.id })
            assertEquals(1, viewModel.currentSongIndex.value)
            assertFalse(viewModel.canExtendQueue())
            assertFalse(viewModel.appendToQueueIfCurrent(oldRevision, listOf(song(4, firstFile))))
        }
    }

    @Test fun taskRemovalHandsPlaybackToServiceOwnerAndKeepsQueueControls() {
        val id = System.currentTimeMillis().coerceAtLeast(1L) + 9_000_000_000L
        val current = song(id, firstFile)
        val next = song(id + 1, secondFile)
        main {
            viewModel.setSongList(listOf(current, next))
            viewModel.updateSongIndexOnly(0)
            service.loadAndPlay(current.contentUri, song = current)
        }
        await("Playback should be audible before task removal") {
            service.getPlayerInstance().isPlaying && service.selectedSong?.sameTrackAs(current) == true &&
                service.getPlayerInstance().currentPosition >= 2_500L
        }

        main {
            // Model the platform's task-removal notification and Activity unbind sequence.
            service.onTaskRemoved(null)
            viewModel.audioService = service
            viewModel.audioService = null
        }
        await("The service should keep the selected track playing after UI detachment") {
            service.getPlayerInstance().isPlaying && service.selectedSong?.sameTrackAs(current) == true
        }

        main { service.playNext() }
        await("The adopted queue should still advance") {
            service.selectedSong?.sameTrackAs(next) == true && service.getPlayerInstance().isPlaying
        }
        main { service.pause() }
        await("The service-owned queue should pause") { !service.getPlayerInstance().isPlaying }
        main { service.play() }
        await("The service-owned queue should resume") { service.getPlayerInstance().isPlaying }

        val historyDeadline = SystemClock.elapsedRealtime() + 5_000L
        var matchingHistoryRows = 0
        while (SystemClock.elapsedRealtime() < historyDeadline && matchingHistoryRows == 0) {
            matchingHistoryRows = runBlocking {
                MusicDatabase.getDatabase(context).playlistDao().getAllHistoryEventsFlow().first()
                    .count { it.songId == current.storageId }
            }
            if (matchingHistoryRows == 0) SystemClock.sleep(50L)
        }
        assertEquals("One listening session should be finalized for the outgoing track", 1, matchingHistoryRows)
    }

    @Test fun pauseWhileBufferingPreventsPlaybackWhenTheResponseArrives() {
        val responseGate = CountDownLatch(1)
        val source = AudioServer(wav(), responseGate).also { server = it }
        val uri = Uri.parse(source.url)
        main { service.loadAndPlay(uri) }
        assertTrue("Player did not request audio", source.requested.await(5, TimeUnit.SECONDS))
        await("Player should be buffering") { service.getPlayerInstance().playbackState == Player.STATE_BUFFERING }
        main { service.pause() }
        responseGate.countDown()
        await("Paused source should still prepare") { service.getPlayerInstance().playbackState == Player.STATE_READY }
        val position = main { service.getPlayerInstance().currentPosition }
        SystemClock.sleep(400L)
        main {
            val player = service.getPlayerInstance()
            assertFalse("Paused buffering must not auto-start", player.playWhenReady)
            assertFalse(player.isPlaying)
            assertEquals(position, player.currentPosition)
            assertEquals(uri, service.getCurrentSourceUri())
            assertEquals(0, viewModel.currentSongIndex.value)
            service.play()
        }
        await("Explicit Play should resume the same selection") { service.getPlayerInstance().isPlaying }
        main { assertEquals(uri, service.getCurrentSourceUri()) }
    }

    @Test fun delayedOnlineResolutionCannotReplaceANewerLocalSelection() {
        val videoId = "playback-race-${System.nanoTime()}"
        val source = AudioServer(wav()).also { server = it }
        DelayedResolution(videoId).use { resolver ->
            resolver.awaitStarted()
            main { service.loadAndPlay(Uri.parse("innertube://$videoId")) }
            resolver.awaitPlaybackConsumer()
            val temporaryCopies = context.cacheDir.listFiles()?.filter { it.name.startsWith("temp_") }?.map { it.name }?.toSet()
            val selected = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", secondFile)
            main {
                viewModel.updateSongIndexOnly(1)
                service.loadAudio(selected, 1_500L, viewModel.songList.value[1])
            }
            await("New local selection should be ready") { service.getPlayerInstance().playbackState == Player.STATE_READY }
            resolver.complete(source.url)
            instrumentation.waitForIdleSync()
            SystemClock.sleep(300L)
            main {
                val player = service.getPlayerInstance()
                assertEquals(selected, service.getCurrentSourceUri())
                assertEquals(selected, player.currentMediaItem?.localConfiguration?.uri)
                assertEquals("102", player.currentMediaItem?.mediaId)
                assertEquals(1, viewModel.currentSongIndex.value)
                assertEquals(1_500L, player.currentPosition)
                assertFalse(player.playWhenReady)
            }
            assertEquals("Ordinary content playback must not copy the song to a temporary file", temporaryCopies,
                context.cacheDir.listFiles()?.filter { it.name.startsWith("temp_") }?.map { it.name }?.toSet())
            assertEquals("Stale stream must never be fetched", 0, source.requests.get())
        }
    }

    @Test fun repeatedNetworkErrorsRetryTheTrackThenAutoSkipToTheNextQueuedSong() {
        val source = AudioServer(wav()).also { server = it; it.reject = true }
        val uri = Uri.parse(source.url)
        val errors = AtomicInteger()
        main {
            service.getPlayerInstance().addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { errors.incrementAndGet() }
            })
            viewModel.audioService = service
            service.loadAndPlay(uri, 2_500L, viewModel.songList.value[0])
        }
        // The failed URL gets two same-selection retries before playback advances after a short delay.
        await("Repeated network errors should auto-skip to the next queued track", timeoutMs = 10_000L) {
            errors.get() == 3 && source.requests.get() == 3 && viewModel.currentSongIndex.value == 1 &&
                service.getPlayerInstance().isPlaying && service.getPlayerInstance().currentPosition > 0L
        }
        main {
            val player = service.getPlayerInstance()
            assertEquals("Playback should stop retrying after the initial attempt and two retries", 3, errors.get())
            assertEquals("A rejected URL must be retried without nested HTTP retries", 3, source.requests.get())
            assertEquals(Uri.fromFile(secondFile), service.getCurrentSourceUri())
            assertEquals("102", player.currentMediaItem?.mediaId)
            assertEquals(1, viewModel.currentSongIndex.value)
            assertEquals(listOf(101L, 102L), viewModel.songList.value.map { it.id })
            assertTrue("The next queued song should keep playing", player.playWhenReady)
            assertTrue("The next queued song should advance beyond the failed track", player.currentPosition > 0L)
        }
    }

    @Test fun resolvedIdentitySurvivesRealtimeProcessingChanges() {
        val videoId = "identity-original-" + System.nanoTime()
        val expectedKey = "test-audio-" + videoId
        val source = AudioServer(wav()).also { server = it }
        runBlocking {
            streamCache().get(NewPipeStreamExtractor.selectionKey(videoId)) { ResolvedStream(source.url, expectedKey) }
        }
        try {
            val onlineSong = SongItem.createOnlineSong(videoId, "Identity test", "Playback test", "", 12_000L, null)
            main { service.loadAudio(Uri.parse("innertube://$videoId"), song = onlineSong) }
            await("Resolved source should prepare") { service.getPlayerInstance().playbackState == Player.STATE_READY }
            main {
                assertEquals(expectedKey, service.getPlayerInstance().currentMediaItem?.localConfiguration?.customCacheKey)
                service.set8DEnabled(true)
                service.set8DEnabled(false)
            }
            main {
                assertEquals(source.url, service.getPlayerInstance().currentMediaItem?.localConfiguration?.uri.toString())
                assertEquals(expectedKey, service.getPlayerInstance().currentMediaItem?.localConfiguration?.customCacheKey)
                assertEquals(onlineSong.id.toString(), service.getPlayerInstance().currentMediaItem?.mediaId)
            }
        } finally {
            YouTubeMusic.invalidateStream(videoId)
        }
    }

    @Test fun preparedNextIdentitySurvivesNativeQueueAdoption() {
        val videoId = "identity-next-" + System.nanoTime()
        val expectedKey = "test-audio-" + videoId
        val source = AudioServer(wav()).also { server = it }
        val next = SongItem.createOnlineSong(videoId, "Next identity", "Test", "", 12_000L, null)
        runBlocking {
            streamCache().get(NewPipeStreamExtractor.selectionKey(videoId)) { ResolvedStream(source.url, expectedKey) }
        }
        try {
            main {
                viewModel.setSongList(listOf(song(101L, firstFile), next))
                viewModel.updateSongIndexOnly(0)
                service.loadAndPlay(Uri.fromFile(firstFile))
            }
            await("Next media item should be prepared") { service.getPlayerInstance().mediaItemCount == 2 }
            main {
                val player = service.getPlayerInstance()
                assertEquals(expectedKey, player.getMediaItemAt(1).localConfiguration?.customCacheKey)
                // Exercise the service's actual automatic-transition adoption path.
                player.seekTo((player.duration - 150L).coerceAtLeast(0L))
            }
            await("Next source should become ready") {
                service.getPlayerInstance().playbackState == Player.STATE_READY &&
                    service.getPlayerInstance().currentMediaItem?.mediaId == next.id.toString() &&
                    viewModel.currentSong.value?.id == next.id
            }
            main {
                assertEquals(expectedKey, service.getPlayerInstance().currentMediaItem?.localConfiguration?.customCacheKey)
                assertEquals(next.id.toString(), service.getPlayerInstance().currentMediaItem?.mediaId)
            }
        } finally {
            YouTubeMusic.invalidateStream(videoId)
        }
    }
    private fun song(id: Long, file: File, durationMs: Long = 12_000L) = SongItem(id, "Playback test $id", "Local test", 0L,
        file.absolutePath, durationMs, 0L).apply { contentUri = Uri.fromFile(file) }

    private fun await(message: String, timeoutMs: Long = 8_000L, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (main(condition)) return
            SystemClock.sleep(25L)
        }
        assertTrue(message, main(condition))
    }

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    @Suppress("UNCHECKED_CAST")
    private fun streamCache(): StreamRequestCache<StreamSelectionKey, ResolvedStream> =
        YouTubeMusic::class.java.getDeclaredField("streamUrlCache").apply { isAccessible = true }
            .get(YouTubeMusic) as StreamRequestCache<StreamSelectionKey, ResolvedStream>

    private fun streamConsumers(cache: StreamRequestCache<StreamSelectionKey, ResolvedStream>, key: StreamSelectionKey): Int {
        val lock = cache.javaClass.getDeclaredField("lock").apply { isAccessible = true }.get(cache)
        return synchronized(lock) {
            val loads = cache.javaClass.getDeclaredField("loads").apply { isAccessible = true }.get(cache) as Map<*, *>
            val loading = loads[key] ?: return@synchronized 0
            loading.javaClass.getDeclaredField("consumers").apply { isAccessible = true }.getInt(loading)
        }
    }

    private inner class DelayedResolution(private val videoId: String) : Closeable {
        private val key = NewPipeStreamExtractor.selectionKey(videoId)
        private val cache = streamCache()
        private val response = CompletableDeferred<ResolvedStream>()
        private val started = CountDownLatch(1)
        private val provider = testScope.async {
            cache.get(key) { started.countDown(); response.await() }
        }

        fun awaitStarted() {
            assertTrue("Test resolver should hold the shared request", started.await(5, TimeUnit.SECONDS))
        }

        fun awaitPlaybackConsumer() {
            await("Service should join the delayed provider") { streamConsumers(cache, key) >= 2 }
        }

        fun complete(url: String) {
            response.complete(ResolvedStream(url))
            runBlocking { provider.await() }
        }

        override fun close() {
            response.cancel()
            provider.cancel()
            YouTubeMusic.invalidateStream(videoId)
        }
    }

    private fun wav(seconds: Int = 12, frequencyHz: Int = 0, pulse: Boolean = false, introMs: Int = 0): ByteArray {
        val samples = 16_000 * seconds
        return ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + samples * 2); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(16_000); putInt(32_000)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(samples * 2)
            if (frequencyHz > 0) {
                repeat(samples) { sample ->
                    val amplitude = when {
                        sample < introMs * 16 -> 0
                        pulse && sample % 8_000 >= 2_400 -> 600
                        else -> 4_000
                    }
                    putShort((amplitude * kotlin.math.sin(2 * kotlin.math.PI * frequencyHz * sample / 16_000)).toInt().toShort())
                }
            }
        }.array()
    }

    private class AudioServer(private val body: ByteArray, private val responseGate: CountDownLatch? = null) : Closeable {
        private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val workers = Executors.newFixedThreadPool(3)
        private val sockets = mutableSetOf<Socket>()
        private val acceptThread = Thread({
            while (!listener.isClosed) {
                try {
                    val socket = listener.accept()
                    synchronized(sockets) { sockets.add(socket) }
                    workers.execute { respond(socket) }
                } catch (_: Exception) {
                    if (listener.isClosed) break
                }
            }
        }, "PlaybackTestHttp").apply { isDaemon = true; start() }
        val url = "http://127.0.0.1:" + listener.localPort + "/audio.wav"
        val requested = CountDownLatch(1)
        val requests = AtomicInteger()
        @Volatile var reject = false

        private fun respond(socket: Socket) {
            try {
                socket.soTimeout = 5_000
                val reader = socket.getInputStream().bufferedReader()
                var start = 0
                while (true) {
                    val header = reader.readLine() ?: break
                    if (header.isEmpty()) break
                    if (header.startsWith("Range: bytes=", true)) {
                        start = header.substringAfter('=').substringBefore('-').toIntOrNull() ?: 0
                    }
                }
                requests.incrementAndGet()
                requested.countDown()
                responseGate?.await(10, TimeUnit.SECONDS)
                val output = socket.getOutputStream()
                if (reject) {
                    output.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                } else {
                    val offset = start.coerceIn(0, body.size)
                    val status = if (offset > 0) "206 Partial Content" else "200 OK"
                    val range = if (offset > 0) "Content-Range: bytes " + offset + "-" + body.lastIndex + "/" + body.size + "\r\n" else ""
                    output.write(("HTTP/1.1 $status\r\nContent-Type: audio/wav\r\n" + range +
                        "Content-Length: " + (body.size - offset) + "\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n").toByteArray())
                    output.write(body, offset, body.size - offset)
                }
                output.flush()
            } catch (_: Exception) {
                // Player cancellation closes sockets during a stale request.
            } finally {
                socket.close()
                synchronized(sockets) { sockets.remove(socket) }
            }
        }

        override fun close() {
            responseGate?.countDown()
            listener.close()
            synchronized(sockets) { sockets.toList().forEach { it.close() } }
            workers.shutdownNow()
            acceptThread.join(1_000L)
        }
    }
}
