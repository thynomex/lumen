package com.lumen.audio.ui.player

import android.graphics.Rect
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.roundToIntRect
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lumen.audio.MainActivity
import com.lumen.audio.ui.theme.GlassQuality
import com.lumen.audio.ui.theme.LumenTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class GlassPlayerRenderingTest {
    @Test fun selectedSegmentHasOneStraightEdgeAndPlayButtonHasOneFill() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ready = CountDownLatch(1)
        val chip = Rect()
        val transport = Rect()
        val playing = mutableStateOf(true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    LumenTheme {
                        Box(Modifier.fillMaxSize().background(Color.Gray), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.onGloballyPositioned {
                                    val b = it.boundsInWindow().roundToIntRect()
                                    chip.set(b.left, b.top, b.right, b.bottom)
                                }) {
                                    SplitLikeDislikeChip(true, false, "1", {}, {}, Color.White, Color.White,
                                        isDark = true, glassQuality = GlassQuality.Balanced)
                                }
                                Column(Modifier.onGloballyPositioned {
                                    val b = it.boundsInWindow().roundToIntRect()
                                    transport.set(b.left, b.top, b.right, b.bottom)
                                    ready.countDown()
                                }) {
                                    PlayerTransportControls(
                                        PlayerUiState(isPlaying = playing.value, duration = 60000),
                                        PlayerAppearanceState(playerTheme = PlayerThemeStyle.GLASS),
                                        twoPane = false, currentPositionProvider = { 0 }, onSeekTo = {},
                                        dynamicAccentColor = Color.White, contentColor = Color.White,
                                        isDark = true, codecBadgeLabel = "OPUS", codecBitrateDetail = "",
                                        onCodecBadgeClick = {}, onPreviousClick = {}, onPlayPauseClick = {}, onNextClick = {}
                                    )
                                }
                            }
                        }
                    }
                }
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            scenario.onActivity { playing.value = false }
            instrumentation.waitForIdleSync()
            // Wait for the playback transition and corner spring to settle before sampling the frame.
            android.os.SystemClock.sleep(1200)
            val frame = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                fun red(x: Int, y: Int) = android.graphics.Color.red(frame.getPixel(x, y))
                // Above and below the glyphs the selected fill must end at the same x coordinate.
                val edges = listOf(0.16f, 0.84f).map { fraction ->
                    val y = chip.top + (chip.height() * fraction).toInt()
                    val start = chip.left + chip.width() / 3
                    val end = chip.right - chip.width() / 3
                    assertTrue(red(start, y) > red(end, y) + 30)
                    (start..end).first { red(it, y) < red(start, y) - 20 }
                }
                assertTrue(kotlin.math.abs(edges.first() - edges.last()) <= 1)
                // The 36 dp chip doubles as a density-independent ruler for the button center.
                val y = transport.bottom - (chip.height() * 1.15f).toInt()
                val x = transport.centerX()
                val offset = minOf(transport.width() / 9, chip.height())
                val samples = listOf(-offset, -offset * 2 / 3, offset * 2 / 3, offset).map { red(x + it, y) }
                assertTrue("Uneven play fill: $samples", samples.max() - samples.min() <= 2)
                assertTrue(red(x, y) > samples.max() + 60)
            } finally {
                frame.recycle()
            }
        }
    }
}
