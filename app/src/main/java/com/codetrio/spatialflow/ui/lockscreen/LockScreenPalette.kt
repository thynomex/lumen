package com.codetrio.spatialflow.ui.lockscreen

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.codetrio.spatialflow.ui.player.ExtractedPaletteColors
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** Where a tone takes its hue from. */
enum class LockScreenHueSource { Accent, Sheen, Floor }

/**
 * Every color of the lock-screen design, measured from the reference in OKLCH. Lightness and chroma
 * are kept as designed; only the hue follows the artwork, so contrast stays the same for any cover.
 * [hueOffset] keeps the reference's small shifts, such as the ice-blue to violet orb gradient.
 */
enum class LockScreenTone(
    val lightness: Float,
    val chroma: Float,
    val hueOffset: Float,
    val hueSource: LockScreenHueSource = LockScreenHueSource.Accent,
) {
    Title(0.976f, 0.012f, 6f),
    Artist(0.741f, 0.052f, 6f),
    Icon(0.905f, 0.035f, 4f),
    Time(0.651f, 0.041f, 7f),
    AccentLight(0.813f, 0.096f, 1f),
    AccentStrong(0.576f, 0.215f, -5f),
    WaveTop(0.748f, 0.124f, 0f),
    WaveBottom(0.602f, 0.174f, -3f),
    OrbIce(0.955f, 0.021f, -12f),
    OrbMid(0.802f, 0.101f, -2f),
    OrbDeep(0.653f, 0.175f, 6f),
    OrbShade(0.468f, 0.207f, 0f),
    OrbRim(0.574f, 0.197f, 4f),
    OrbGlyph(0.256f, 0.084f, -2f),
    TrackInactive(0.371f, 0.058f, 2f),
    ThumbLight(0.933f, 0.033f, 0f),
    ThumbDeep(0.762f, 0.124f, 0f),
    ThumbGlow(0.749f, 0.132f, 0f),
    PanelWash(0.230f, 0.050f, 1f),
    PanelLight(0.631f, 0.205f, 3f),
    RimTint(0.833f, 0.088f, 7f),
    ClockTop(0.949f, 0.024f, -2f),
    ClockBottom(0.858f, 0.054f, 0f),
    PlaceholderTop(0.312f, 0.067f, 0f),
    PlaceholderBottom(0.211f, 0.041f, 0f),
    BaseTop(0.150f, 0.024f, -1f),
    BaseBottom(0.124f, 0.015f, -5f),
    Sheen(0.321f, 0.105f, -12f, LockScreenHueSource.Sheen),
    Core(0.345f, 0.136f, 3f),
    Floor(0.257f, 0.092f, -3f, LockScreenHueSource.Floor),
    Halo(0.597f, 0.224f, 0f),
}

/** Resolved colors for one artwork. Index with a [LockScreenTone]. */
@Immutable
class LockScreenPalette internal constructor(private val colors: Array<Color>) {
    operator fun get(tone: LockScreenTone): Color = colors[tone.ordinal]

    fun lerpTo(target: LockScreenPalette, fraction: Float): LockScreenPalette =
        LockScreenPalette(Array(colors.size) { lerp(colors[it], target.colors[it], fraction) })

    override fun equals(other: Any?): Boolean =
        other is LockScreenPalette && colors.contentEquals(other.colors)

    override fun hashCode(): Int = colors.contentHashCode()

    companion object {
        /** The reference periwinkle, used without artwork and for nearly colorless covers. */
        const val DEFAULT_HUE = 280f

        val Default: LockScreenPalette = build(DEFAULT_HUE, DEFAULT_HUE, DEFAULT_HUE, chromaScale = 1f)

        internal fun build(accentHue: Float, sheenHue: Float, floorHue: Float, chromaScale: Float): LockScreenPalette {
            val entries = LockScreenTone.entries
            return LockScreenPalette(
                Array(entries.size) { index ->
                    val tone = entries[index]
                    val baseHue = when (tone.hueSource) {
                        LockScreenHueSource.Accent -> accentHue
                        LockScreenHueSource.Sheen -> sheenHue
                        LockScreenHueSource.Floor -> floorHue
                    }
                    oklchToColor(tone.lightness, tone.chroma * chromaScale, baseHue + tone.hueOffset)
                }
            )
        }
    }
}

/**
 * Picks the artwork's most usable vivid hue for the accents and nearby hues for the two background
 * lights. Covers with almost no color keep the reference hue with reduced chroma instead of turning
 * the controls gray.
 */
fun lockScreenPaletteFrom(colors: ExtractedPaletteColors?): LockScreenPalette {
    if (colors == null) return LockScreenPalette.Default
    val swatches = listOf(colors.vibrant, colors.lightVibrant, colors.darkVibrant, colors.dominant, colors.darkMuted)
        .map { it.toOklch() }
    val accent = swatches.firstOrNull { it.chroma >= VIVID_CHROMA } ?: swatches.maxBy { it.chroma }
    val colorfulness = smoothStep(NEUTRAL_CHROMA, VIVID_CHROMA, accent.chroma)
    val accentHue = mixHue(LockScreenPalette.DEFAULT_HUE, accent.hue, colorfulness)

    fun nearbyHue(swatch: Oklch): Float {
        if (swatch.chroma < NEUTRAL_CHROMA * 2f) return accentHue
        val delta = shortestHueDelta(accentHue, swatch.hue).coerceIn(-MAX_LIGHT_HUE_SPREAD, MAX_LIGHT_HUE_SPREAD)
        return accentHue + delta * colorfulness
    }

    return LockScreenPalette.build(
        accentHue = accentHue,
        sheenHue = nearbyHue(swatches[2]),
        floorHue = nearbyHue(swatches[3]),
        chromaScale = MIN_CHROMA_SCALE + (1f - MIN_CHROMA_SCALE) * colorfulness,
    )
}

private const val NEUTRAL_CHROMA = 0.02f
private const val VIVID_CHROMA = 0.07f
private const val MIN_CHROMA_SCALE = 0.4f
private const val MAX_LIGHT_HUE_SPREAD = 45f
private const val PALETTE_TRANSITION_MS = 900

/** Animated palette shared by the whole lock-screen player. Read it in draw code where possible. */
val LocalLockScreenPalette = staticCompositionLocalOf<State<LockScreenPalette>> {
    mutableStateOf(LockScreenPalette.Default)
}

/** Crossfades to [target] in OKLab over ~0.9 s, or switches at once when motion is reduced. */
@Composable
fun rememberAnimatedLockScreenPalette(target: LockScreenPalette, animate: Boolean): State<LockScreenPalette> {
    val state = remember { mutableStateOf(target) }
    val shouldAnimate by rememberUpdatedState(animate)
    LaunchedEffect(target) {
        val from = state.value
        if (!shouldAnimate || from == target) {
            state.value = target
            return@LaunchedEffect
        }
        Animatable(0f).animateTo(1f, tween(PALETTE_TRANSITION_MS, easing = FastOutSlowInEasing)) {
            state.value = from.lerpTo(target, value)
        }
        state.value = target
    }
    return state
}

// ---------------------------------------------------------------------------------------------
// OKLCH helpers (Björn Ottosson's OKLab, sRGB D65)
// ---------------------------------------------------------------------------------------------

internal data class Oklch(val lightness: Float, val chroma: Float, val hue: Float)

internal fun Color.toOklch(): Oklch {
    val l = 0.4122214708f * red.toLinear() + 0.5363325363f * green.toLinear() + 0.0514459929f * blue.toLinear()
    val m = 0.2119034982f * red.toLinear() + 0.6806995451f * green.toLinear() + 0.1073969566f * blue.toLinear()
    val s = 0.0883024619f * red.toLinear() + 0.2817188376f * green.toLinear() + 0.6299787005f * blue.toLinear()
    val l3 = cbrt(l)
    val m3 = cbrt(m)
    val s3 = cbrt(s)
    val lightness = 0.2104542553f * l3 + 0.7936177850f * m3 - 0.0040720468f * s3
    val a = 1.9779984951f * l3 - 2.4285922050f * m3 + 0.4505937099f * s3
    val b = 0.0259040371f * l3 + 0.7827717662f * m3 - 0.8086757660f * s3
    val hue = Math.toDegrees(atan2(b, a).toDouble()).toFloat().let { if (it < 0f) it + 360f else it }
    return Oklch(lightness, hypot(a, b), hue)
}

/** Converts to sRGB, lowering chroma until the color fits the gamut so the hue never skews. */
internal fun oklchToColor(lightness: Float, chroma: Float, hue: Float): Color {
    oklabToRgb(lightness, chroma, hue)?.let { return it }
    var low = 0f
    var high = chroma
    repeat(14) {
        val mid = (low + high) / 2f
        if (oklabToRgb(lightness, mid, hue) != null) low = mid else high = mid
    }
    return oklabToRgb(lightness, low, hue) ?: Color(lightness, lightness, lightness)
}

private fun oklabToRgb(lightness: Float, chroma: Float, hue: Float): Color? {
    val radians = Math.toRadians(hue.toDouble())
    val a = chroma * cos(radians).toFloat()
    val b = chroma * sin(radians).toFloat()
    val l = (lightness + 0.3963377774f * a + 0.2158037573f * b).let { it * it * it }
    val m = (lightness - 0.1055613458f * a - 0.0638541728f * b).let { it * it * it }
    val s = (lightness - 0.0894841775f * a - 1.2914855480f * b).let { it * it * it }
    val r = 4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s
    val g = -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s
    val bl = -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s
    val epsilon = 0.0005f
    if (r !in -epsilon..1f + epsilon || g !in -epsilon..1f + epsilon || bl !in -epsilon..1f + epsilon) return null
    return Color(r.toGamma(), g.toGamma(), bl.toGamma())
}

private fun Float.toLinear(): Float =
    if (this <= 0.04045f) this / 12.92f else ((this + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()

private fun Float.toGamma(): Float {
    val c = coerceIn(0f, 1f)
    return if (c <= 0.0031308f) c * 12.92f else (1.055f * c.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
}

/** Signed difference from [from] to [to] on the hue circle, in -180..180. */
internal fun shortestHueDelta(from: Float, to: Float): Float {
    var delta = (to - from) % 360f
    if (delta > 180f) delta -= 360f
    if (delta < -180f) delta += 360f
    return delta
}

private fun mixHue(from: Float, to: Float, fraction: Float): Float =
    (from + shortestHueDelta(from, to) * fraction).let { ((it % 360f) + 360f) % 360f }

private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
