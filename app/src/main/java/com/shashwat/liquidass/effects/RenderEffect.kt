package com.shashwat.liquidass.effects

import androidx.compose.ui.graphics.RenderEffect
import com.shashwat.liquidass.BackdropEffectScope
import com.shashwat.liquidass.internal.chain
import com.shashwat.liquidass.isRenderEffectSupported

fun BackdropEffectScope.effect(effect: RenderEffect) {
    if (!isRenderEffectSupported()) return

    renderEffect = renderEffect.chain(effect)
}
