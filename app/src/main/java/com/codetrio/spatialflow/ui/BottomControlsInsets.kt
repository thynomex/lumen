package com.codetrio.spatialflow.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel
import kotlin.math.ceil

internal fun bottomNavigationClearancePx(
    systemBarPx: Int,
    appBarHeightPx: Float,
    appBarTranslationPx: Float
): Float = maxOf(systemBarPx.toFloat(), appBarHeightPx - appBarTranslationPx)

@Composable
internal fun bottomControlsInsets(viewModel: PlayerSharedViewModel?): WindowInsets {
    val navigationBars = WindowInsets.navigationBars
    if (viewModel == null) return navigationBars

    val appBarHeight = viewModel.bottomNavHeight.collectAsStateWithLifecycle()
    val appBarTranslation = viewModel.bottomNavBaseTranslationY.collectAsStateWithLifecycle()
    val miniPlayerVisible = viewModel.isMiniPlayerVisible.collectAsStateWithLifecycle()

    return remember(navigationBars, appBarHeight, appBarTranslation, miniPlayerVisible) {
        object : WindowInsets by navigationBars {
            override fun getBottom(density: Density): Int = with(density) {
                val navClearance = bottomNavigationClearancePx(
                    navigationBars.getBottom(this), appBarHeight.value, appBarTranslation.value
                )
                val playerClearance = if (miniPlayerVisible.value) {
                    (MiniPlayerHeight + MiniPlayerBottomGap).toPx()
                } else {
                    0f
                }
                ceil(navClearance + playerClearance).toInt()
            }
        }
    }
}
