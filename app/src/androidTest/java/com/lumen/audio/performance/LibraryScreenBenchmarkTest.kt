package com.lumen.audio.performance

import android.app.UiAutomation
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lumen.audio.MainActivity
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.library.LibraryScreen
import com.lumen.audio.ui.theme.LumenTheme
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Runs the production LibraryScreen, including its real filter/sort/group and lazy rows. */
@RunWith(AndroidJUnit4::class)
class LibraryScreenBenchmarkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation: UiAutomation get() = instrumentation.uiAutomation
    private val measurements = JSONArray()
    private val traceOperation = InstrumentationRegistry.getArguments()
        .getString("libraryTraceOperation")?.trim()?.takeIf { it.isNotEmpty() }
    private lateinit var viewModel: PlayerSharedViewModel

    @Test
    fun actualLibrarySortSearchScrollAndSwipe() {
        val context = instrumentation.targetContext
        val phase = InstrumentationRegistry.getArguments().getString("libraryPhase", "unspecified")
        require(traceOperation == null || traceOperation in PROFILE_OPERATIONS) {
            "Unknown libraryTraceOperation '$traceOperation'. Choose one of $PROFILE_OPERATIONS"
        }
        val collector = FrameCollector()
        val report = JSONObject()
            .put("phase", phase)
            .put("profile", traceOperation != null)
            .put("benchmark_times_gateable", false)
            .put("profile_operation", traceOperation ?: JSONObject.NULL)
            .put("profile_sample", if (traceOperation == null) JSONObject.NULL else 0)
            .put("profile_trace", if (traceOperation == null) JSONObject.NULL else "performance/library-profile.trace")
            .put("scope", "Production LibraryScreen in MainActivity; real accessibility input, filter/sort/group, lazy composition, local content artwork requests and window frames. Seeded metadata, no audio playback or remote network. Debug build.")
            .put("songs", 5000)
            .put("samples_per_operation", 5)
            .put("content_filters_isolated", true)
            .put("measurements", measurements)
        val savedSongs = mutableListOf<SongItem>()
        val savedQueue = mutableListOf<SongItem>()
        val filterPreferenceGuard = LibraryFilterPreferenceGuard(context)
        File(context.filesDir, "performance/library-screen-failure.json").delete()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    viewModel = ViewModelProvider(activity)[PlayerSharedViewModel::class.java]
                    savedSongs.addAll(viewModel.localSongs.value)
                    savedQueue.addAll(viewModel.songList.value)
                    if (phase == "before") {
                        // The baseline screen collects with an empty initial value and launches a
                        // scan even with preloaded songs. Detect completion before seeding metadata.
                        viewModel.setLocalSongs(listOf(SongItem(-777, "Initial scan sentinel", "",
                            0, null, 0, 0, null)))
                    } else viewModel.setLocalSongs(songsFor(0))
                    activity.setContent { LumenTheme { LibraryScreen(viewModel) } }
                    collector.attach(activity.window)
                }
                try {
                    openDeviceFiles()
                    if (phase == "before") {
                        awaitCondition("Initial production MediaStore scan completed") {
                            viewModel.localSongs.value.none { it.id == -777L }
                        }
                        val initialSongs = songsFor(0)
                        scenario.onActivity { viewModel.setLocalSongs(initialSongs) }
                    }
                    awaitText("A Track 00000 run0")
                    // Let entry transitions and artwork settle outside the timed actions.
                    SystemClock.sleep(700)
                    repeat(5) { sample ->
                        measure("sort_ARTIST", sample, collector, { selectDeviceSort("Artist") }) {
                            // Artist 000 is also the first song's supporting text in every mode.
                            // Require its section header too, so background preparation cannot
                            // finish this measurement against an old row.
                            awaitCondition("Artist section and first song committed") {
                                var matches = 0
                                findNode {
                                    if (it.text?.toString() == "Artist 000") matches++
                                    false
                                }
                                matches >= 2
                            }
                        }
                        measure("sort_DURATION", sample, collector, { selectDeviceSort("Duration") }) {
                            awaitText("Over 10 min")
                        }
                        measure("sort_DATE_ADDED", sample, collector, { selectDeviceSort("Date Added") }) {
                            awaitText("Today")
                        }
                        measure("sort_A_Z", sample, collector, { selectDeviceSort("A Z") }) {
                            awaitText("A")
                            awaitText("A Track 00000 run0")
                        }
                    }
                    measure("search_exact_title", 0, collector, { setSearch("Z Track 04991") }) {
                        awaitText("Z Track 04991 run0")
                    }
                    assertTrue("Filtered list keeps its section header", findText("Z") != null)
                    // Keep correctness work outside measure(): seeing the target alone could pass
                    // while the old, unfiltered rows are still displayed around it.
                    awaitCondition("Exact search hides nonmatching visible songs") {
                        visibleFixtureTitles() == setOf("Z Track 04991 run0")
                    }
                    report.put("search_hides_nonmatching_visible_songs", true)
                    setSearch("")
                    awaitText("A")
                    // Stable lazy keys can preserve the searched Z song as a scroll anchor.
                    // Require the same unfiltered first-song viewport as the baseline before
                    // timing the unchanged gestures; a stale cached A header is insufficient.
                    awaitScrollStart(report)
                    measure("scroll_12_gestures", 0, collector, {
                        repeat(6) { dragList(up = true) }
                        repeat(6) { dragList(up = false) }
                    }) { instrumentation.waitForIdleSync() }
                    // Six forward/back gestures can finish at their starting position. Verify
                    // movement with extra untimed gestures instead of changing that timed path.
                    verifyScrollMovement(report)
                    if (phase == "before") {
                        // The baseline first row retains remembered Z-song content after clearing
                        // search. Keep its measured sort/search/scroll data and require the repaired
                        // build to pass both real swipe assertions below.
                        report.put("known_recycled_first_row_after_clear", true)
                        report.put("swipe_left_queue_and_right_next_after_filter", JSONObject.NULL)
                        report.put("benchmark_times_gateable", traceOperation == null)
                        return@use
                    }
                    verifySortResetsScroll(report)
                    // Re-enter to guarantee a deterministic first row after scrolling.
                    setSearch("A Track 00000")
                    scenario.onActivity { viewModel.setSongList(emptyList()) }
                    swipeRow(awaitSwipeTarget("A Track 00000 run0"), toRight = false)
                    awaitCondition("Swipe left adds the displayed song to queue") {
                        viewModel.songList.value.singleOrNull()?.title == "A Track 00000 run0"
                    }
                    setSearch("Z Track 04991")
                    swipeRow(awaitSwipeTarget("Z Track 04991 run0"), toRight = true)
                    awaitCondition("Swipe right queues the newly displayed song next") {
                        viewModel.songList.value.firstOrNull()?.title == "Z Track 04991 run0"
                    }
                    assertEquals(listOf("Z Track 04991 run0", "A Track 00000 run0"),
                        viewModel.songList.value.map { it.title })
                    report.put("swipe_left_queue_and_right_next_after_filter", true)
                    report.put("headers_after_filter", true)

                    // Keep the same source identity/key and mounted dismiss state while replacing
                    // metadata. SongItem's id-only equality previously hid this refresh entirely.
                    val originalSong = songsFor(0).single { it.id == 4991L }
                    val refreshedSong = originalSong.copy(
                        title = "Z Track 04991 refreshed",
                        artist = "Updated artist"
                    )
                    val refreshedSongs = songsFor(0).map { song ->
                        if (song.id == originalSong.id && song.path == originalSong.path) refreshedSong else song
                    }
                    measure("same_id_metadata_refresh", 0, collector, {
                        scenario.onActivity { viewModel.setLocalSongs(refreshedSongs) }
                    }) {
                        awaitCondition("library source snapshot publishes the same-track metadata update") {
                            (viewModel.librarySourceSnapshot.value.songs.singleOrNull { it.id == originalSong.id }
                                ?.let { it === refreshedSong && it.title == refreshedSong.title && it.artist == refreshedSong.artist }) == true
                        }
                        awaitCondition("localSongs publishes same-ID metadata for the same track") {
                            (viewModel.localSongs.value.singleOrNull { it.id == originalSong.id }
                                ?.let { it === refreshedSong && it.title == refreshedSong.title && it.artist == refreshedSong.artist }) == true
                        }
                        awaitText("Z Track 04991 refreshed")
                    }
                    awaitText("Updated artist")
                    scenario.onActivity { viewModel.setSongList(emptyList()) }
                    swipeRow(awaitSwipeTarget("Z Track 04991 refreshed"), toRight = false)
                    awaitCondition("Remembered swipe callback queues the refreshed source instance") {
                        viewModel.songList.value.singleOrNull() === refreshedSong
                    }
                    report.put("same_id_metadata_and_remembered_swipe_refresh", true)
                    report.put("benchmark_times_gateable", traceOperation == null)
                } finally {
                    scenario.onActivity {
                        collector.detach(it.window)
                        viewModel.setLocalSongs(savedSongs)
                        viewModel.setSongList(savedQueue)
                    }
                    collector.close()
                    val file = File(context.filesDir, "performance/library-screen-$phase.json")
                    check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
                    file.writeText(report.toString(2))
                    Log.i(TAG, report.toString())
                }
            }
        } finally {
            filterPreferenceGuard.close()
        }
    }

    private fun measure(name: String, sample: Int, collector: FrameCollector,
        action: () -> Unit, visible: () -> Unit) {
        if (name != traceOperation || sample != 0) {
            measureOperation(name, sample, collector, action, visible)
            return
        }
        // Opt-in diagnostics only. Default benchmark runs keep the exact measurement body
        // and waits below. A profiled report explicitly disables performance gating.
        val trace = File(instrumentation.targetContext.filesDir, "performance/library-profile.trace")
        check(trace.parentFile!!.isDirectory || trace.parentFile!!.mkdirs())
        Debug.startMethodTracingSampling(trace.absolutePath, 16_777_216, 500)
        try {
            measureOperation(name, sample, collector, action, visible)
        } finally {
            // Flush a readable trace even when an assertion or timed operation fails.
            Debug.stopMethodTracing()
        }
    }

    private fun measureOperation(name: String, sample: Int, collector: FrameCollector,
        action: () -> Unit, visible: () -> Unit) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(120)
        collector.frames.clear()
        var mainCpuStart = 0L
        instrumentation.runOnMainSync { mainCpuStart = Debug.threadCpuTimeNanos() }
        val started = SystemClock.elapsedRealtimeNanos()
        action()
        visible()
        instrumentation.waitForIdleSync()
        val elapsed = SystemClock.elapsedRealtimeNanos() - started
        var mainCpuEnd = 0L
        instrumentation.runOnMainSync { mainCpuEnd = Debug.threadCpuTimeNanos() }
        SystemClock.sleep(60)
        val frames = collector.frames.toList()
        measurements.put(JSONObject()
            .put("operation", name).put("sample", sample)
            .put("input_to_visible_idle_nanos", elapsed)
            .put("main_thread_cpu_nanos", mainCpuEnd - mainCpuStart)
            .put("frame_total_nanos", JSONArray(frames.map { it.total }))
            .put("frame_layout_draw_animation_nanos", JSONArray(frames.map { it.layoutDrawAnimation }))
            .put("frame_unknown_delay_nanos", JSONArray(frames.map { it.unknownDelay }))
            .put("frame_input_nanos", JSONArray(frames.map { it.input }))
            .put("frame_animation_nanos", JSONArray(frames.map { it.animation }))
            .put("frame_measure_layout_nanos", JSONArray(frames.map { it.measureLayout }))
            .put("frame_draw_nanos", JSONArray(frames.map { it.draw }))
            .put("frame_sync_nanos", JSONArray(frames.map { it.sync }))
            .put("frame_command_issue_nanos", JSONArray(frames.map { it.commandIssue }))
            .put("frame_swap_buffers_nanos", JSONArray(frames.map { it.swapBuffers }))
            .put("frame_gpu_nanos", JSONArray(frames.map { it.gpu }))
            .put("frame_gpu_supported", Build.VERSION.SDK_INT >= 31)
            .put("frames_over_16_67ms", frames.count { it.total > 16_666_667L }))
        Log.i(TAG, "$name sample=$sample inputToVisibleMs=${elapsed / 1e6} frames=${frames.size}")
    }

    private fun songsFor(run: Int): List<SongItem> {
        val now = System.currentTimeMillis() / 1000
        return List(5000) { index ->
            val number = (index * 7919 + 3871) % 5000
            SongItem(
                id = run * 10_000L + number,
                title = "${'A' + number % 26} Track ${number.toString().padStart(5, '0')} run$run",
                artist = "Artist ${(if (number == 0) 0 else (number * 17) % 102 + 1).toString().padStart(3, '0')}",
                albumId = 0, path = null,
                duration = if (number == 0) 1_000_000L else 60_000L + (number * 13 % 900) * 1000,
                dateAdded = now - (number * 11 % 1000) * 86400L - number, data = null
            )
        }
    }

    private fun openDeviceFiles() {
        repeat(4) {
            val node = findText("Device Files")
            if (node != null && click(node)) {
                awaitText("Sort and View Options")
                return
            }
            val anchor = findText("Playlists") ?: findText("Songs")
            if (anchor != null) {
                val rect = Rect().also(anchor::getBoundsInScreen)
                val root = requireNotNull(automation.rootInActiveWindow)
                val window = Rect().also(root::getBoundsInScreen)
                drag(window.width() * .88f, rect.centerY().toFloat(),
                    window.width() * .12f, rect.centerY().toFloat(), 250)
            } else SystemClock.sleep(100)
        }
        clickText("Device Files")
        awaitText("Sort and View Options")
    }

    /** Uses the production Device Files sort sheet, which replaced the old inline chips. */
    private fun selectDeviceSort(option: String) {
        clickText("Sort and View Options")
        clickText(option)
        instrumentation.waitForIdleSync()
        // The sort sheet intentionally stays open so several settings can be changed at once.
        // Dismiss it to give every measured sort action the same interaction path.
        check(automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)) {
            "Could not dismiss Device Files sort options after selecting '$option'"
        }
    }

    private fun setSearch(value: String) {
        val edit = findNode { it.className?.toString() == "android.widget.EditText" }
            ?: error("Local search field is missing")
        assertTrue(edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }))
    }

    private fun clickText(text: String) {
        // A list swap can replace virtual nodes between finding text and dispatching input.
        // Retry only rejected actions against a fresh tree; successful clicks run once.
        awaitCondition("Click '$text'") { findText(text)?.let(::click) == true }
    }

    private fun click(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        repeat(5) {
            val candidate = current ?: return false
            if (candidate.isClickable) return candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            current = candidate.parent
        }
        return false
    }

    private fun awaitText(text: String): AccessibilityNodeInfo {
        var result: AccessibilityNodeInfo? = null
        awaitCondition("Visible text '$text'") {
            result = findText(text)
            result != null
        }
        return result!!
    }

    private fun findText(text: String) = findNode {
        val actual = it.text?.toString().orEmpty()
        actual == text || actual.startsWith("$text\n") || actual.startsWith("$text, ") ||
            actual.split('\n').contains(text) || it.contentDescription?.toString() == text
    }

    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val root = automation.rootInActiveWindow ?: return null
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            val node = pending.removeFirst()
            if (predicate(node)) return node
            repeat(node.childCount) { index -> node.getChild(index)?.let(pending::addLast) }
        }
        return null
    }

    private fun awaitCondition(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(10)
        }
        val nodes = JSONArray()
        findNode {
            nodes.put(JSONObject().put("class", it.className?.toString())
                .put("text", it.text?.toString()).put("description", it.contentDescription?.toString())
                .put("bounds", Rect().also(it::getBoundsInScreen).toShortString()))
            false
        }
        val context = instrumentation.targetContext
        val localTarget = viewModel.localSongs.value.firstOrNull { it.id == 4991L }
        val libraryTarget = viewModel.librarySourceSnapshot.value.songs.firstOrNull { it.id == 4991L }
        val file = File(context.filesDir, "performance/library-screen-failure.json")
        file.parentFile?.mkdirs()
        file.writeText(JSONObject().put("waiting_for", message)
            .put("source_songs", viewModel.localSongs.value.size)
            .put("first_source_title", viewModel.localSongs.value.firstOrNull()?.title)
            .put("local_target_title", localTarget?.title)
            .put("local_target_artist", localTarget?.artist)
            .put("library_target_title", libraryTarget?.title)
            .put("library_target_artist", libraryTarget?.artist)
            .put("nodes", nodes).toString(2))
        automation.takeScreenshot()?.let { screenshot ->
            File(context.filesDir, "performance/library-screen-failure.png").outputStream().use {
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            screenshot.recycle()
        }
        error("Timed out: $message. Visible accessibility nodes: $nodes")
    }

    private fun dragList(up: Boolean) {
        val root = automation.rootInActiveWindow ?: error("No activity window")
        val rect = Rect().also(root::getBoundsInScreen)
        val top = rect.top + rect.height() * 0.40f
        val bottom = rect.top + rect.height() * 0.76f
        drag(rect.centerX().toFloat(), if (up) bottom else top, rect.centerX().toFloat(),
            if (up) top else bottom, 320)
        instrumentation.waitForIdleSync()
    }

    private fun visibleFixtureTitles(): Set<String> = fixtureTitles(visibleVerificationNodes())

    private fun fixtureTitles(nodes: List<AccessibilityNodeInfo>): Set<String> = buildSet {
        for (node in nodes) {
            FIXTURE_TITLE.findAll(node.text?.toString().orEmpty()).forEach { add(it.value) }
            FIXTURE_TITLE.findAll(node.contentDescription?.toString().orEmpty()).forEach { add(it.value) }
        }
    }

    private fun awaitScrollStart(report: JSONObject) {
        var previousBounds: Rect? = null
        var stableSince = 0L
        var startTitles = emptySet<String>()
        awaitCondition("Cleared search shows the settled first alphabetic song before timed scroll") {
            instrumentation.waitForIdleSync()
            val nodes = visibleVerificationNodes()
            val titles = fixtureTitles(nodes)
            val searchCleared = nodes.any {
                it.className?.toString() == "android.widget.EditText" && it.text.isNullOrEmpty()
            }
            val first = nodes.filter {
                val text = it.text?.toString().orEmpty()
                text == "A Track 00000 run0" || text.startsWith("A Track 00000 run0\n") ||
                    text.startsWith("A Track 00000 run0, ")
            }.minByOrNull {
                val bounds = Rect().also(it::getBoundsInScreen)
                bounds.width().toLong() * bounds.height()
            }
            if (!searchCleared || titles.size < 2 || titles.minOrNull() != "A Track 00000 run0" || first == null) {
                previousBounds = null
                false
            } else {
                val bounds = Rect().also(first::getBoundsInScreen)
                if (previousBounds != bounds) {
                    previousBounds = Rect(bounds)
                    stableSince = SystemClock.uptimeMillis()
                    false
                } else if (SystemClock.uptimeMillis() - stableSince < 80L) {
                    false
                } else {
                    startTitles = titles
                    true
                }
            }
        }
        report.put("scroll_starts_at_first_alphabetic_song", true)
        report.put("scroll_start_visible_titles", JSONArray(startTitles.sorted()))
    }

    /** Untimed assertions must not use UiAutomation's retired virtual-node/bounds cache. */
    private fun visibleVerificationNodes(): List<AccessibilityNodeInfo> {
        // Installed API 37 android.jar exposes clearCache(): Boolean; api-versions.xml
        // marks it API 34. refresh() is available since API 18 for older test devices.
        if (Build.VERSION.SDK_INT >= 34) automation.clearCache()
        val root = automation.rootInActiveWindow ?: return emptyList()
        if (!root.refresh()) return emptyList()
        val activeWindow = root.windowId
        val windowBounds = Rect().also(root::getBoundsInScreen)
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        val visible = mutableListOf<AccessibilityNodeInfo>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            val node = pending.removeFirst()
            // A disconnected node can still retain old text, visibility, and bounds.
            if (!node.refresh() || node.windowId != activeWindow) continue
            val bounds = Rect().also(node::getBoundsInScreen)
            if (node.isVisibleToUser && !bounds.isEmpty && Rect.intersects(windowBounds, bounds)) {
                visible.add(node)
            }
            repeat(node.childCount) { index -> node.getChild(index)?.let(pending::addLast) }
        }
        return visible
    }

    private fun awaitSwipeTarget(title: String): AccessibilityNodeInfo {
        var previousBounds: Rect? = null
        var stableSince = 0L
        var target: AccessibilityNodeInfo? = null
        awaitCondition("Filtered swipe target '$title' has fresh, settled bounds") {
            // The title can already be visible in the unfiltered library. Require the
            // complete one-song result before locating it in the committed layout.
            if (visibleFixtureTitles() != setOf(title)) {
                previousBounds = null
                false
            } else {
                instrumentation.waitForIdleSync()
                val node = visibleVerificationNodes().filter { candidate ->
                    val text = candidate.text?.toString().orEmpty()
                    text == title || text.startsWith("$title\n") || text.startsWith("$title, ") ||
                        text.split('\n').contains(title) || candidate.contentDescription?.toString() == title
                }.minByOrNull { candidate ->
                    val bounds = Rect().also(candidate::getBoundsInScreen)
                    bounds.width().toLong() * bounds.height()
                }
                if (node == null) {
                    previousBounds = null
                    false
                } else {
                    val bounds = Rect().also(node::getBoundsInScreen)
                    if (previousBounds != bounds) {
                        previousBounds = Rect(bounds)
                        stableSince = SystemClock.uptimeMillis()
                        false
                    } else if (SystemClock.uptimeMillis() - stableSince < 80L) {
                        false
                    } else {
                        // Return the node from this fresh traversal, not the prior poll.
                        target = node
                        true
                    }
                }
            }
        }
        return requireNotNull(target)
    }

    private fun verifyScrollMovement(report: JSONObject) {
        var start = emptySet<String>()
        awaitCondition("Multiple songs are visible after clearing search") {
            start = visibleFixtureTitles()
            start.size >= 2
        }
        dragList(up = true)
        var forward = emptySet<String>()
        awaitCondition("Vertical scroll reveals later songs") {
            forward = visibleFixtureTitles()
            forward.isNotEmpty() && forward.minOrNull()!! > start.minOrNull()!! &&
                forward.any { it !in start }
        }
        dragList(up = false)
        var back = emptySet<String>()
        awaitCondition("Reverse scroll reveals earlier songs") {
            back = visibleFixtureTitles()
            back.isNotEmpty() && back.minOrNull()!! < forward.minOrNull()!! &&
                back.any { it !in forward }
        }
        // Compare song identities in the existing A-Z order. No pixel offset, row height,
        // final scroll coordinate, or exact return to the starting viewport is required.
        report.put("scroll_moves_forward_and_back", true)
        report.put("scroll_correctness_visible_titles", JSONObject()
            .put("start", JSONArray(start.sorted()))
            .put("forward", JSONArray(forward.sorted()))
            .put("back", JSONArray(back.sorted())))
    }

    /** Cached sort changes must reset the viewport even when the previous order was scrolled. */
    private fun verifySortResetsScroll(report: JSONObject) {
        for (order in listOf("Artist", "Duration", "Date Added", "A Z")) {
            repeat(2) { dragList(up = true) }
            awaitCondition("Scrolled away from first song before changing to $order") {
                val titles = visibleFixtureTitles()
                titles.isNotEmpty() && "A Track 00000 run0" !in titles
            }
            selectDeviceSort(order)
            awaitScrollStart(JSONObject())
        }
        report.put("sort_changes_return_to_first_song", true)
    }

    private fun swipeRow(node: AccessibilityNodeInfo, toRight: Boolean) {
        check(node.refresh() && node.isVisibleToUser) { "Swipe target detached before input" }
        val bounds = Rect().also(node::getBoundsInScreen)
        val root = requireNotNull(automation.rootInActiveWindow)
        val rootBounds = Rect().also(root::getBoundsInScreen)
        val left = rootBounds.left + rootBounds.width() * 0.08f
        val right = rootBounds.left + rootBounds.width() * 0.92f
        drag(if (toRight) left else right, bounds.centerY().toFloat(),
            if (toRight) right else left, bounds.centerY().toFloat(), 350)
    }

    private fun drag(startX: Float, startY: Float, endX: Float, endY: Float, duration: Long) {
        val down = SystemClock.uptimeMillis()
        fun event(action: Int, fraction: Float) {
            val time = SystemClock.uptimeMillis()
            val motion = MotionEvent.obtain(down, time, action,
                startX + (endX - startX) * fraction, startY + (endY - startY) * fraction, 0)
            motion.source = InputDevice.SOURCE_TOUCHSCREEN
            check(automation.injectInputEvent(motion, true))
            motion.recycle()
        }
        event(MotionEvent.ACTION_DOWN, 0f)
        repeat(20) { index ->
            SystemClock.sleep(duration / 20)
            event(MotionEvent.ACTION_MOVE, (index + 1) / 20f)
        }
        event(MotionEvent.ACTION_UP, 1f)
    }

    private data class LibraryFrame(
        val total: Long,
        val layoutDrawAnimation: Long,
        val unknownDelay: Long,
        val input: Long,
        val animation: Long,
        val measureLayout: Long,
        val draw: Long,
        val sync: Long,
        val commandIssue: Long,
        val swapBuffers: Long,
        val gpu: Long
    )

    private class FrameCollector {
        private val thread = HandlerThread("library-frame-metrics").apply { start() }
        val frames = CopyOnWriteArrayList<LibraryFrame>()
        private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            // Keep the original total/layout/draw/animation read order and combined value.
            // The extra components diagnose delivered frames without changing sample bounds.
            val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            val measureLayout = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION)
            val draw = metrics.getMetric(FrameMetrics.DRAW_DURATION)
            val animation = metrics.getMetric(FrameMetrics.ANIMATION_DURATION)
            frames.add(LibraryFrame(
                total = total,
                layoutDrawAnimation = measureLayout + draw + animation,
                unknownDelay = metrics.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION),
                input = metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION),
                animation = animation,
                measureLayout = measureLayout,
                draw = draw,
                sync = metrics.getMetric(FrameMetrics.SYNC_DURATION),
                commandIssue = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION),
                swapBuffers = metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION),
                // GPU_DURATION is public since API 31. -1 preserves the unavailable sentinel.
                gpu = if (Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.GPU_DURATION) else -1L
            ))
        }
        fun attach(window: Window) = window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
        fun detach(window: Window) = window.removeOnFrameMetricsAvailableListener(listener)
        fun close() { thread.quitSafely() }
    }

    /** Device Files fixture results should not depend on filters saved by prior app sessions. */
    private class LibraryFilterPreferenceGuard(context: android.content.Context) : AutoCloseable {
        private val preferences = context.getSharedPreferences("AppSettings", android.content.Context.MODE_PRIVATE)
        private val blockedArtists = preferences.getStringSet("blocked_artists", null)?.toSet()
        private val notInterestedIds = preferences.getStringSet("not_interested_ids", null)?.toSet()

        init {
            preferences.edit().remove("blocked_artists").remove("not_interested_ids").apply()
        }

        override fun close() {
            preferences.edit().apply {
                if (blockedArtists == null) remove("blocked_artists") else putStringSet("blocked_artists", blockedArtists)
                if (notInterestedIds == null) remove("not_interested_ids") else putStringSet("not_interested_ids", notInterestedIds)
            }.apply()
        }
    }

    private companion object {
        const val TAG = "LibraryScreenBenchmark"
        val FIXTURE_TITLE = Regex("[A-Z] Track [0-9]{5} (?:run[0-9]+|refreshed)")
        val PROFILE_OPERATIONS = setOf("sort_ARTIST", "sort_DURATION", "sort_DATE_ADDED", "sort_A_Z",
            "search_exact_title", "scroll_12_gestures", "same_id_metadata_refresh")
    }
}
