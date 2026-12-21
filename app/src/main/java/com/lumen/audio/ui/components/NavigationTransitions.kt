package com.lumen.audio.ui.components

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntOffset

private val navEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val tabSlide = tween<IntOffset>(380, easing = navEasing)
private val tabFade = tween<Float>(190, easing = navEasing)
private val screenSlide = tween<IntOffset>(350, easing = navEasing)
private val screenEffect = tween<Float>(350, easing = navEasing)

private fun tabDirection(from: String?, to: String?): Int? {
    val tabs = GlassNavigationDefaults.destinations
    val start = tabs.indexOfFirst { it.route == from }
    val end = tabs.indexOfFirst { it.route == to }
    return if (start >= 0 && end >= 0 && start != end) end.compareTo(start) else null
}

internal fun navigationEnter(from: String?, to: String?, popFrom: Int = 0): EnterTransition {
    val direction = tabDirection(from, to)
    return if (direction != null) {
        slideInHorizontally(tabSlide) { direction * it / 2 } + fadeIn(tabFade)
    } else {
        slideInHorizontally(screenSlide) { if (popFrom < 0) -it / 3 else it / 3 } + fadeIn(screenEffect)
    }
}

internal fun navigationExit(from: String?, to: String?, popFrom: Int = 0): ExitTransition {
    val direction = tabDirection(from, to)
    return when {
        direction != null -> slideOutHorizontally(tabSlide) { -direction * it / 2 } + fadeOut(tabFade)
        popFrom == 0 -> slideOutHorizontally(screenSlide) { -it / 3 } + scaleOut(screenEffect, targetScale = 0.92f)
        else -> slideOutHorizontally(screenSlide) { -popFrom * it } + scaleOut(
            screenEffect, targetScale = 0.85f, transformOrigin = TransformOrigin(if (popFrom < 0) 0f else 1f, 0.5f)
        )
    }
}
