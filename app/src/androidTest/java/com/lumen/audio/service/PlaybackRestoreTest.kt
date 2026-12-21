package com.lumen.audio.service

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.Handler
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.data.innertube.PlayerArtistSource
import com.lumen.audio.data.innertube.PlayerResult
import com.lumen.audio.model.SongItem
import com.lumen.audio.viewmodel.PlaybackRestoreSnapshot
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Gates the actual restore job so both service/IO completion orders are deterministic. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PlaybackRestoreTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var service: AudioPlaybackService
    private val viewModels = ViewModelStore()
    private val created = mutableListOf<PlayerSharedViewModel>()
    private lateinit var first: File
    private lateinit var second: File
    private lateinit var preferences: Map<String, Any?>
    private lateinit var playbackPreferences: Map<String, *>
    private val connected = CountDownLatch(1)
    private var bound = false
    private var serviceDismissed = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as AudioPlaybackService.LocalBinder).getService()
            connected.countDown()
        }
        override fun onServiceDisconnected(name: ComponentName) {}
    }

    @Before fun setup() {
        playbackPreferences = context.getSharedPreferences("playback_state", Context.MODE_PRIVATE).all.toMap()
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        preferences = listOf("audio_focus", "crossfade_duration", "volume_normalization_enabled").associateWith { prefs.all[it] }
        prefs.edit().putBoolean("audio_focus", false).putFloat("crossfade_duration", 0f)
            .putBoolean("volume_normalization_enabled", false).commit()
        first = File.createTempFile("restore-first-", ".wav", context.cacheDir).apply { writeBytes(wav()) }
        second = File.createTempFile("restore-second-", ".wav", context.cacheDir).apply { writeBytes(wav()) }
        main { bound = context.bindService(Intent(context, AudioPlaybackService::class.java), connection, Context.BIND_AUTO_CREATE) }
        assertTrue(bound)
        assertTrue(connected.await(10L, TimeUnit.SECONDS))
        main { service.stop(); service.getPlayerInstance().clearMediaItems() }
    }

    @After fun cleanup() {
        if (::service.isInitialized && !serviceDismissed) main { service.dismissService() }
        main { created.forEach { it.cleanupBgScope() }; viewModels.clear() }
        if (bound) main { context.unbindService(connection); bound = false }
        context.stopService(Intent(context, AudioPlaybackService::class.java))
        if (::service.isInitialized) await("Service teardown should finish before the next test") { effectsExecutor().isShutdown }
        if (::first.isInitialized) first.delete()
        if (::second.isInitialized) second.delete()
        if (::preferences.isInitialized) {
            val edit = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).edit()
            preferences.forEach { (key, value) ->
                when (value) {
                    null -> edit.remove(key)
                    is Boolean -> edit.putBoolean(key, value)
                    is Float -> edit.putFloat(key, value)
                }
            }
            edit.commit()
        }
        if (::playbackPreferences.isInitialized) {
            val edit = context.getSharedPreferences("playback_state", Context.MODE_PRIVATE).edit().clear()
            playbackPreferences.forEach { (key, value) ->
                when (value) {
                    is String -> edit.putString(key, value)
                    is Int -> edit.putInt(key, value)
                    is Long -> edit.putLong(key, value)
                    is Boolean -> edit.putBoolean(key, value)
                    is Float -> edit.putFloat(key, value)
                }
            }
            edit.commit()
        }
    }

    @Test fun delayedRestorePreparesAnAlreadyConnectedEmptyServiceAtSavedPosition() {
        val vm = main { newViewModel() }
        val gate = CompletableDeferred<PlaybackRestoreSnapshot?>()
        val started = CountDownLatch(1)
        val job = main {
            val restore = vm.restorePlaybackState { started.countDown(); gate.await() }
            vm.audioService = service
            assertNull(service.getPlayerInstance().currentMediaItem)
            restore
        }
        assertTrue(started.await(5L, TimeUnit.SECONDS))
        val saved = song(901L, first)
        gate.complete(PlaybackRestoreSnapshot(saved, listOf(saved), 0, 1_500L))
        runBlocking { job.join() }
        await("Late restore should prepare connected player") { service.getPlayerInstance().playbackState == Player.STATE_READY }
        main {
            assertEquals(saved.id, vm.currentSong.value?.id)
            assertEquals(Uri.fromFile(first), service.getPlayerInstance().currentMediaItem?.localConfiguration?.uri)
            assertEquals(1_500L, service.getPlayerInstance().currentPosition)
            assertFalse(service.getPlayerInstance().playWhenReady)
        }
    }

    @Test fun delayedRestoreCannotReplaceAnExplicitExternalSelection() {
        val vm = main { newViewModel() }
        val gate = CompletableDeferred<PlaybackRestoreSnapshot?>()
        val started = CountDownLatch(1)
        val job = main {
            vm.restorePlaybackState {
                started.countDown()
                // Model disk work which returns even after cancellation.
                withContext(NonCancellable) { gate.await() }
            }.also { vm.audioService = service }
        }
        assertTrue(started.await(5L, TimeUnit.SECONDS))
        val explicit = song(902L, second)
        main { vm.playSong(explicit) }
        await("Explicit selection should play") { service.getPlayerInstance().isPlaying }
        val stale = song(901L, first)
        gate.complete(PlaybackRestoreSnapshot(stale, listOf(stale), 0, 5_000L))
        runBlocking { job.join() }
        main {
            assertEquals(explicit.id, vm.currentSong.value?.id)
            assertEquals(listOf(explicit.id), vm.songList.value.map { it.id })
            assertEquals(Uri.fromFile(second), service.getPlayerInstance().currentMediaItem?.localConfiguration?.uri)
            assertTrue(service.getPlayerInstance().playWhenReady)
        }
    }

    @Test fun delayedRestoreCannotReplaceStateAdoptedFromAPlayingService() {
        val oldVm = main { newViewModel() }
        val active = song(903L, second)
        main { oldVm.setSongList(listOf(active)); oldVm.playSong(active); oldVm.audioService = service }
        await("Old service selection should prepare") { service.getPlayerInstance().playbackState == Player.STATE_READY }
        main { service.seekTo(2_000); service.play() }
        await("Old selection should play") { service.getPlayerInstance().isPlaying }
        val replacement = main { newViewModel() }
        val gate = CompletableDeferred<PlaybackRestoreSnapshot?>()
        val started = CountDownLatch(1)
        val job = main {
            replacement.restorePlaybackState { started.countDown(); withContext(NonCancellable) { gate.await() } }
        }
        assertTrue(started.await(5L, TimeUnit.SECONDS))
        main { replacement.audioService = service }
        val stale = song(901L, first)
        gate.complete(PlaybackRestoreSnapshot(stale, listOf(stale), 0, 0L))
        runBlocking { job.join() }
        main {
            assertEquals(active.id, replacement.currentSong.value?.id)
            assertEquals(listOf(active.id), replacement.songList.value.map { it.id })
            assertEquals(Uri.fromFile(second), service.getPlayerInstance().currentMediaItem?.localConfiguration?.uri)
            assertTrue(service.getPlayerInstance().currentPosition >= 2_000L)
            assertTrue(service.getPlayerInstance().playWhenReady)
        }
    }

    @Test fun explicitSelectionBeforeBindingRetainsItsPlayIntent() {
        val vm = main { newViewModel() }
        val explicit = song(904L, second)
        main {
            vm.playSong(explicit)
            assertNull(service.getPlayerInstance().currentMediaItem)
            vm.audioService = service
        }
        await("A tap before binding must start when the connection arrives") { service.getPlayerInstance().isPlaying }
        main {
            assertEquals(explicit.id, vm.currentSong.value?.id)
            assertEquals(explicit.id.toString(), service.getPlayerInstance().currentMediaItem?.mediaId)
        }
    }

    @Test fun rotationDuringPendingRestoreKeepsTheReplacementRestoreAlive() {
        val oldVm = main { newViewModel() }
        val oldGate = CompletableDeferred<PlaybackRestoreSnapshot?>()
        val oldStarted = CountDownLatch(1)
        val oldJob = main {
            oldVm.restorePlaybackState { oldStarted.countDown(); withContext(NonCancellable) { oldGate.await() } }
                .also { oldVm.audioService = service }
        }
        assertTrue(oldStarted.await(5L, TimeUnit.SECONDS))
        val replacement = main { newViewModel() }
        val replacementGate = CompletableDeferred<PlaybackRestoreSnapshot?>()
        val replacementStarted = CountDownLatch(1)
        val replacementJob = main {
            replacement.restorePlaybackState { replacementStarted.countDown(); replacementGate.await() }
        }
        assertTrue(replacementStarted.await(5L, TimeUnit.SECONDS))
        main { replacement.audioService = service }
        val saved = song(905L, first)
        oldGate.complete(null)
        replacementGate.complete(PlaybackRestoreSnapshot(saved, listOf(saved), 0, 1_250L))
        runBlocking { oldJob.join(); replacementJob.join() }
        await("Replacement restore must survive the empty old VM handoff") {
            service.getPlayerInstance().playbackState == Player.STATE_READY
        }
        main {
            assertEquals(saved.id, replacement.currentSong.value?.id)
            assertEquals(1_250L, service.getPlayerInstance().currentPosition)
            assertFalse(service.getPlayerInstance().playWhenReady)
        }
    }

    @Test fun externalMetadataAndWarmHandoffKeepTheServiceSelectionAndPosition() {
        val vm = main { newViewModel() }
        val previous = song(981, first)
        val external = song(982, second).withMetadata("External title", "Performer feat. Guest")
        main {
            vm.audioService = service
            vm.setSongList(listOf(previous))
            vm.setCurrentSong(previous)
            service.loadAudio(external.contentUri, 1500, external)
        }
        await("External media should prepare paused") { service.player.playbackState == Player.STATE_READY }
        main {
            assertEquals(external.id.toString(), service.player.currentMediaItem!!.mediaId)
            assertEquals("External title", service.player.currentMediaItem!!.mediaMetadata.title)
            assertEquals("Performer feat. Guest", service.player.currentMediaItem!!.mediaMetadata.artist)
            assertEquals(external.id, vm.currentSong.value?.id)
            // An older activity snapshot and an artwork refresh cannot replace this selection's credit.
            vm.setCurrentSong(previous)
            service.setSongMetadataForSong(external.withMetadata(artist = "Unknown artist"))
            assertTrue(vm.adoptServiceSelection(service, external))
            assertEquals(listOf(previous.id, external.id), vm.songList.value.map { it.id })
            assertEquals(1, vm.currentSongIndex.value)
            assertEquals("Performer feat. Guest", vm.currentSong.value?.artist)
            assertEquals(1500L, service.player.currentPosition)
            assertEquals(1500, vm.currentPosition.value)
            assertFalse(service.player.playWhenReady)
        }
    }

    @Test fun playSongRepairsQueuedDuplicatesAndStartsThePreferredOccurrence() {
        val vm = main { newViewModel() }
        val unresolved = song(991, first).withMetadata(artist = " Unknown artist ")
        val other = song(992, second)
        val fresh = unresolved.withMetadata(artist = "Recovered artist")
        main {
            vm.audioService = service
            vm.setSongList(listOf(unresolved, other, unresolved))
            vm.updateSongIndexOnly(2)
            vm.playSong(fresh)
        }
        await("The repaired queued occurrence should start") { service.player.playbackState == Player.STATE_READY }
        main {
            assertEquals(listOf(unresolved.id, other.id, unresolved.id), vm.songList.value.map { it.id })
            assertEquals(listOf("Recovered artist", other.artist, "Recovered artist"), vm.songList.value.map { it.artist })
            assertEquals(2, vm.currentSongIndex.value)
            assertEquals("Recovered artist", service.player.currentMediaItem!!.mediaMetadata.artist)
        }
    }

    @Test fun delayedEngagementRepairsUseOnlyVerifiedCreditsForTheStillSelectedVideo() = runBlocking {
        val selected = SongItem.createOnlineSong("first-video", "Song", null, null, 1000, null)
        val next = SongItem.createOnlineSong("next-video", "Next", null, null, 1000, null)
        val vm = main { newViewModel().apply {
            setSongList(listOf(selected, next, selected))
            setCurrentSong(selected)
        } }
        val result = PlayerResult("first-video", "Song", "Channel", null, 1000, emptyList(),
            artistSource = PlayerArtistSource.UPLOADER)
        vm.repairEngagementArtist(selected, result)
        vm.repairEngagementArtist(selected, result.copy(artistSource = PlayerArtistSource.OWNER))
        vm.repairEngagementArtist(selected, result.copy(videoId = "wrong-video", artistSource = PlayerArtistSource.MUSIC))
        main {
            assertSame(selected, vm.currentSong.value)
            assertEquals(listOf("", "", ""), vm.songList.value.map { it.artist })
            vm.setCurrentSong(next)
        }
        val verified = result.copy(artist = "Performer", artistSource = PlayerArtistSource.CATALOG)
        vm.repairEngagementArtist(selected, verified)
        main {
            assertEquals(listOf("", "", ""), vm.songList.value.map { it.artist })
            vm.setCurrentSong(selected)
        }
        vm.repairEngagementArtist(selected, verified)
        main {
            assertEquals("Performer", vm.currentSong.value?.artist)
            assertEquals(listOf("Performer", "", "Performer"), vm.songList.value.map { it.artist })
        }
    }

    @Test fun destroyedServiceDropsDelayedEffectCallbacksAndLateToggles() {
        val vm = main { newViewModel() }
        val executor = effectsExecutor()
        val scheduled = CountDownLatch(1)
        val lateCallbacks = AtomicInteger()
        val serviceHandler = AudioPlaybackService::class.java.getDeclaredField("handler").apply {
            isAccessible = true
        }.get(service) as Handler
        main {
            vm.audioService = service
            service.applyEffectsFromViewModelAsync()
            // Hold main until the real FX task has posted its player updates.
            executor.execute { scheduled.countDown() }
            assertTrue("Effect task should schedule its callbacks", scheduled.await(5L, TimeUnit.SECONDS))
            serviceHandler.postDelayed({
                lateCallbacks.incrementAndGet()
                service.applyEffectsFromViewModelAsync()
            }, 500L)
            service.dismissService()
            serviceDismissed = true
            context.unbindService(connection)
            bound = false
            context.stopService(Intent(context, AudioPlaybackService::class.java))
        }
        await("The real service must be destroyed") { executor.isShutdown }
        SystemClock.sleep(600L)
        instrumentation.waitForIdleSync()
        assertEquals("Destroyed service must remove pending callbacks", 0, lateCallbacks.get())
        main {
            // A ViewModel can still hold the old binder during disconnection delivery.
            service.applyEffectsFromViewModelAsync()
            service.setBassEnabled(true)
            service.setBassBoost(6)
            service.setReverbEnabled(true)
            service.setReverbPreset(1)
            service.setEqualizerEnabled(true)
            service.setEqBandGain(0, 3)
            service.setLoudnessEnabled(true)
            service.setLoudnessGain(1)
        }
    }

    private fun effectsExecutor() = AudioPlaybackService::class.java.getDeclaredField("effectsExecutor").apply {
        isAccessible = true
    }.get(service) as ExecutorService

    private fun newViewModel(): PlayerSharedViewModel {
        val vm = PlayerSharedViewModel(context.applicationContext as Application, MusicDatabase.getDatabase(context).playlistDao())
        // Cancel only the constructor's disk snapshot, and suppress unrelated artwork/network observers.
        vm.setCurrentSong(null)
        vm.bgScope.coroutineContext[kotlinx.coroutines.Job]!!.children.toList().forEach { it.cancel() }
        created += vm
        viewModels.put("vm-" + created.size, vm)
        return vm
    }

    private fun song(id: Long, file: File) = SongItem(id, "Restore $id", "Local test", 0L,
        file.absolutePath, 12_000L, 0L).apply { contentUri = Uri.fromFile(file) }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8_000L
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

    private fun wav(): ByteArray {
        val samples = 16_000 * 12
        return ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + samples * 2); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(16_000); putInt(32_000)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(samples * 2)
        }.array()
    }
}
