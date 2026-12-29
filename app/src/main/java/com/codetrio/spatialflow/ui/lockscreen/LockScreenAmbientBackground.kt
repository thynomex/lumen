package com.codetrio.spatialflow.ui.lockscreen

import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.codetrio.spatialflow.ui.player.FilmGrainLayer
import kotlin.math.max

/** Window color before the first frame, matching the default palette's darkest tone. */
internal val LockScreenBaseBottom = Color(0xFF05060C)

/**
 * Near-black background with very soft artwork-tinted light, a halo around the panel and a faint
 * grain that hides gradient banding. Colors come from the animated [LocalLockScreenPalette] and are
 * read in the draw phase, so palette transitions only redraw this layer.
 */
@Composable
fun LockScreenAmbientBackground(
    panelBounds: () -> Rect?,
    haloAlpha: () -> Float,
    modifier: Modifier = Modifier,
) {
    val paletteState = LocalLockScreenPalette.current
    val haloPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val haloClip = remember { Path() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val palette = paletteState.value
                val sheen = palette[LockScreenTone.Sheen]
                val core = palette[LockScreenTone.Core]
                val floor = palette[LockScreenTone.Floor]
                val halo = palette[LockScreenTone.Halo]
                drawRect(Brush.verticalGradient(listOf(palette[LockScreenTone.BaseTop], palette[LockScreenTone.BaseBottom])))
                val maxDim = max(size.width, size.height)
                // Same light size in portrait and landscape, so neither orientation washes out.
                val lightDim = (size.width + size.height) * 0.5f
                val panel = panelBounds()
                val panelCenter = panel?.center ?: Offset(size.width * 0.5f, size.height * 0.56f)

                softLight(floor, 0.62f, Offset(size.width * 0.04f, size.height * 1.0f), lightDim * 0.72f, stretchX = 1.3f)
                softLight(sheen, 0.66f, Offset(size.width * 0.92f, size.height * -0.02f), lightDim * 0.78f, stretchX = 1.2f)
                if (panel != null) {
                    softLight(core, 0.40f, panelCenter, panel.width * 0.78f, stretchX = 1.25f)
                    drawPanelHalo(panel, halo, haloAlpha().coerceIn(0f, 1f), haloPaint, haloClip)
                } else {
                    softLight(core, 0.40f, panelCenter, lightDim * 0.42f, stretchX = 1.25f)
                }

                // Edge vignette keeps the corners close to black.
                drawRect(
                    Brush.radialGradient(
                        0.55f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.42f),
                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                        radius = maxDim * 0.78f,
                    )
                )
            }
    ) {
        FilmGrainLayer(alphaProvider = { 1f }, intensity = 0.028f)
    }
}

/** Radial light with a near-gaussian falloff, optionally stretched into an ellipse. */
private fun DrawScope.softLight(color: Color, strength: Float, center: Offset, radius: Float, stretchX: Float = 1f) {
    val brush = Brush.radialGradient(
        0f to color.copy(alpha = strength),
        0.28f to color.copy(alpha = strength * 0.64f),
        0.55f to color.copy(alpha = strength * 0.28f),
        0.8f to color.copy(alpha = strength * 0.07f),
        1f to color.copy(alpha = 0f),
        center = center,
        radius = radius,
    )
    withTransform({ scale(scaleX = stretchX, scaleY = 1f, pivot = center) }) {
        drawCircle(brush = brush, radius = radius, center = center)
    }
}

/**
 * Soft rounded-rectangle bloom around the panel; an elliptical gradient below API 28. The panel
 * area itself is clipped out, so the glass blurs dark background instead of its own glow.
 */
private fun DrawScope.drawPanelHalo(panel: Rect, color: Color, alpha: Float, paint: Paint, clip: Path) {
    if (alpha <= 0.001f) return
    val corner = panel.height * 0.11f
    clip.reset()
    clip.addRoundRect(RoundRect(panel, CornerRadius(corner)))
    clipPath(clip, ClipOp.Difference) {
        drawHaloLayers(panel, color, alpha, paint, corner)
    }
}

private fun DrawScope.drawHaloLayers(panel: Rect, color: Color, alpha: Float, paint: Paint, corner: Float) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            // Wide, faint bloom.
            paint.maskFilter = BlurMaskFilter(panel.width * 0.12f, BlurMaskFilter.Blur.NORMAL)
            paint.color = color.copy(alpha = 0.22f * alpha).toArgb()
            native.drawRoundRect(panel.left, panel.top + panel.height * 0.04f, panel.right, panel.bottom + panel.height * 0.06f, corner, corner, paint)
            // Tight edge light.
            paint.maskFilter = BlurMaskFilter(panel.width * 0.035f, BlurMaskFilter.Blur.NORMAL)
            paint.color = color.copy(alpha = 0.34f * alpha).toArgb()
            val inset = panel.width * 0.01f
            native.drawRoundRect(panel.left + inset, panel.top + inset, panel.right - inset, panel.bottom - inset, corner, corner, paint)
        }
    } else {
        softLight(color, 0.24f * alpha, panel.center, panel.height * 0.95f, stretchX = panel.width / panel.height * 0.62f)
    }
}
