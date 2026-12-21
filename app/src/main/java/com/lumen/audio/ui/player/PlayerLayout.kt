package com.lumen.audio.ui.player

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class PlayerLayout(
    val artSize: Dp,
    val artTop: Dp,
    val safeTop: Dp,
    val margin: Dp,
    val metadataGap: Dp,
    val twoPane: Boolean,
    val compact: Boolean
)

// Both the shared artwork and the player column must use the same inset-aware coordinates.
@Composable
internal fun rememberPlayerLayout(width: Dp, height: Dp): PlayerLayout {
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val top = WindowInsets.statusBars.union(WindowInsets.displayCutout).getTop(density)
    val bottom = WindowInsets.navigationBars.getBottom(density)
    // The sheet covers the entire window. Configuration dimensions can already exclude
    // the system bars on older Android releases, so use the sheet's measured bounds.
    return remember(width, height, config.smallestScreenWidthDp, density, top, bottom) {
        with(density) {
            playerLayout(width, height, config.smallestScreenWidthDp, top.toDp(), bottom.toDp(), fontScale)
        }
    }
}

internal fun playerLayout(width: Dp, height: Dp, smallestWidth: Int, top: Dp, bottom: Dp, fontScale: Float): PlayerLayout {
    val margin = when {
        smallestWidth < 360 -> 12.dp
        smallestWidth < 412 -> 16.dp
        smallestWidth < 600 -> 18.dp
        else -> 20.dp
    }
    val scale = ((width.value - 360f) / 120f).coerceIn(0f, 1f)
    val gap = 12.dp * (0.8f + 0.55f * scale)
    val available = height - top - bottom
    if (width > height) {
        val size = minOf(available - 24.dp, width / 2 - margin * 2, 420.dp).coerceAtLeast(1.dp)
        return PlayerLayout(size, top + (available - size) / 2, top, margin, gap, twoPane = true, compact = true)
    }
    val compact = height < 640.dp
    // Budget the title, action row, seek bar, transport and queue handle once.
    val controls = when {
        compact -> 298.dp
        smallestWidth < 360 -> 310.dp
        smallestWidth < 412 -> 324.dp
        else -> 340.dp
    } + 92.dp * (fontScale - 1f).coerceAtLeast(0f)
    val slotTop = top + 80.dp
    val slotBottom = height - bottom - controls
    val size = minOf(width - margin * 2, slotBottom - slotTop,
        if (smallestWidth >= 600) 460.dp else 400.dp).coerceAtLeast(1.dp)
    val y = minOf((height - size) / 2 - 130.dp, slotBottom - size).coerceAtLeast(slotTop)
    return PlayerLayout(size, y, top, margin, gap, twoPane = false, compact = compact)
}

internal fun playerContentAlpha(expansion: Float) = ((expansion - 0.2f) / 0.8f).coerceIn(0f, 1f)
