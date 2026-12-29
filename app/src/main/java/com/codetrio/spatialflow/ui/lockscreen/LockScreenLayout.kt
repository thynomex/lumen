package com.codetrio.spatialflow.ui.lockscreen

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp

/**
 * Sizes for the lock screen player, derived from the panel width.
 *
 * The reference design is measured on a 780-unit-wide panel ([REFERENCE_PANEL_UNITS]); every element
 * scales with that unit and is clamped so text, icons and touch targets stay usable on small screens.
 */
@Immutable
data class LockScreenMetrics(
    val isLandscape: Boolean,
    val panelWidth: Dp,
    val cornerRadius: Dp,
    val padStart: Dp,
    val padTop: Dp,
    val padEnd: Dp,
    val padBottom: Dp,
    val artSize: Dp,
    val artCorner: Dp,
    val artGap: Dp,
    val chipHeight: Dp,
    val chipTextSize: TextUnit,
    val waveWidth: Dp,
    val waveHeight: Dp,
    val playSize: Dp,
    val playBottomGap: Dp,
    val textToPlayGap: Dp,
    val titleSize: TextUnit,
    val artistSize: TextUnit,
    val titleArtistGap: Dp,
    val rowGap: Dp,
    val touchSize: Dp,
    val iconSize: Dp,
    val rowPadStart: Dp,
    val rowPadEnd: Dp,
    val prevToSeekGap: Dp,
    val seekToNextGap: Dp,
    val iconGap: Dp,
    val seekThickness: Dp,
    val thumbRadius: Dp,
    val timeSize: TextUnit,
    val timeOffset: Dp,
    val clockSize: Dp,
    val minClockGap: Dp,
    /** Free-space weights before the clock, between clock and panel, and after the panel. */
    val gapTopWeight: Float,
    val gapMiddleWeight: Float,
    val gapBottomWeight: Float,
)

const val REFERENCE_PANEL_UNITS = 780f
const val REFERENCE_PANEL_ASPECT = 2.2f

fun lockScreenMetrics(availableWidth: Dp, availableHeight: Dp): LockScreenMetrics {
    val isLandscape = availableWidth > availableHeight
    val panelWidth = if (isLandscape) {
        // ~50% of the width, as in the reference, unless the height cannot hold a 2.2:1 panel.
        val byWidth = availableWidth * 0.52f
        val byHeight = availableHeight * 0.56f * REFERENCE_PANEL_ASPECT
        min(min(byWidth, byHeight), 640.dp).coerceAtLeast(min(availableWidth - 32.dp, 360.dp))
    } else {
        min(availableWidth - 32.dp, 560.dp).coerceAtLeast(260.dp)
    }
    val u = panelWidth / REFERENCE_PANEL_UNITS
    fun units(value: Float): Dp = u * value
    fun unitsSp(value: Float, minSp: Float): TextUnit = maxOf(u.value * value, minSp).sp

    val touch = max(44.dp, units(60f))
    val clock = if (isLandscape) {
        (availableHeight * 0.19f).coerceIn(44.dp, 168.dp)
    } else {
        (availableWidth * 0.25f).coerceIn(64.dp, 150.dp)
    }

    return LockScreenMetrics(
        isLandscape = isLandscape,
        panelWidth = panelWidth,
        cornerRadius = max(units(40f), 20.dp),
        padStart = max(units(30f), 14.dp),
        padTop = max(units(32f), 14.dp),
        padEnd = max(units(31f), 14.dp),
        padBottom = max(units(22f), 10.dp),
        artSize = units(206f),
        artCorner = max(units(16f), 10.dp),
        artGap = max(units(32f), 12.dp),
        chipHeight = max(units(45f), 30.dp),
        chipTextSize = unitsSp(21f, 12f),
        waveWidth = max(units(31f), 16.dp),
        waveHeight = max(units(30f), 15.dp),
        playSize = max(units(86f), 52.dp),
        playBottomGap = units(21f),
        textToPlayGap = max(units(16f), 8.dp),
        titleSize = unitsSp(31f, 17f),
        artistSize = unitsSp(26f, 14f),
        titleArtistGap = units(4f),
        rowGap = (units(51f) - touch / 2).coerceAtLeast(2.dp),
        touchSize = touch,
        iconSize = max(units(26f), 22.dp),
        rowPadStart = (units(48f) - touch / 2).coerceAtLeast(4.dp),
        rowPadEnd = (units(51f) - touch / 2).coerceAtLeast(4.dp),
        prevToSeekGap = (units(68f) - touch / 2).coerceAtLeast(6.dp),
        seekToNextGap = (units(67f) - touch / 2).coerceAtLeast(6.dp),
        iconGap = (units(91f) - touch).coerceAtLeast(0.dp),
        seekThickness = max(units(9f), 4.dp),
        thumbRadius = max(units(11f), 5.5.dp),
        timeSize = unitsSp(19f, 11f),
        timeOffset = max(units(28f), 16.dp),
        clockSize = clock,
        minClockGap = if (isLandscape) 12.dp else 24.dp,
        gapTopWeight = if (isLandscape) 0.9f else 0.7f,
        gapMiddleWeight = if (isLandscape) 0.45f else 1f,
        gapBottomWeight = if (isLandscape) 1.5f else 1.3f,
    )
}
