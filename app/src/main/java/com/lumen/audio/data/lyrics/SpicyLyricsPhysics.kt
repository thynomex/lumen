package com.lumen.audio.data.lyrics

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

enum class SpicyVisualStyle(val prefValue: String, val label: String) {
    BLOOM("bloom", "Bloom"),
    SPRING("spring", "Spring"),
    CLASSIC("classic", "Classic");

    companion object {
        fun fromPreference(value: String?): SpicyVisualStyle =
            entries.firstOrNull { it.prefValue == value || it.name == value } ?: BLOOM
    }
}

/**
 * Pure draw-phase animation physics ported directly from Spikerko/spicy-lyrics
 * (Shared.ts, LyricsAnimator.ts, Mixed.css). Zero heap allocations per frame.
 */
object SpicyLyricsPhysics {
    const val IDLE_LINE_SCALE = 0.95f
    const val ACTIVE_LINE_SCALE = 1.0f
    const val BLUR_MULTIPLIER_DP = 1.25f
    const val MAX_DISTANCE_BLUR_DP = 5.0f

    const val ACTIVE_LINE_OPACITY = 1.0f
    const val SUNG_LINE_OPACITY = 0.497f
    const val NOT_SUNG_LINE_OPACITY = 0.45f

    // Bloom fixed-width gradient feather: --SLR_FadeWidth: 0.882em
    const val BLOOM_FADE_EM = 0.882f

    // Bloom stiff barely-underdamped spring lift: Em = 0.0588, Omega = 5, Damping = 0.93
    private const val LIFT_EM = 0.0588f
    private const val LIFT_OMEGA = 5.0f
    private const val LIFT_DAMPING = 0.93f

    // Held-word bloom emphasis: FromMs = 1000, ToMs = 2000, GlowAlpha = 0.50
    private const val EMPHASIS_FROM_MS = 1000f
    private const val EMPHASIS_TO_MS = 2000f
    private const val EMPHASIS_MAX_GLOW_ALPHA = 0.50f
    private const val EMPHASIS_MAX_SCALE = 0.08f
    private const val BLOOM_FLAME_MAX_SCALE = 0.14f
    private const val BLOOM_FLAME_MAX_GLOW_ALPHA = 0.50f
    private const val BLOOM_FLAME_MAX_STAGGER_MS = 400f
    private const val BLOOM_FLAME_MAX_PHASE_MS = 3000f
    private const val BLOOM_DOT_DIM = 0.18f
    private const val BLOOM_DOT_LIT = 0.94f
    private const val BLOOM_DOT_ENTER_MS = 750f
    private const val BLOOM_DOT_ENTER_STAGGER_MS = 50f
    private const val BLOOM_DOT_BREATH_MS = 4000f
    private const val BLOOM_DOT_BREATH_SCALE = 0.2f
    private const val BLOOM_DOT_EXIT_GROW_MS = 750f
    private const val BLOOM_DOT_EXIT_SHRINK_MS = 250f
    private const val BLOOM_DOT_EXIT_SCALE = 0.5f

    /** Progressive cinema bokeh blur scaled by distance from the currently active line. */
    fun distanceBlurDp(distanceFromActive: Int): Float {
        if (distanceFromActive <= 0) return 0f
        return (distanceFromActive * BLUR_MULTIPLIER_DP).coerceAtMost(MAX_DISTANCE_BLUR_DP)
    }

    fun lineTargetScale(isActive: Boolean): Float =
        if (isActive) ACTIVE_LINE_SCALE else IDLE_LINE_SCALE

    fun lineTargetAlpha(
        isActive: Boolean,
        isPast: Boolean,
        isBackground: Boolean,
        fadePrevious: Boolean
    ): Float = when {
        isActive -> ACTIVE_LINE_OPACITY
        isBackground -> 0f
        isPast -> if (fadePrevious) 0f else SUNG_LINE_OPACITY
        else -> NOT_SUNG_LINE_OPACITY
    }

    /**
     * Exact Spicy Lyrics Bloom closed-form damped harmonic spring lift (negative = upward in em).
     */
    fun bloomLiftEm(elapsedMs: Float): Float {
        if (elapsedMs <= 0f) return 0f
        val t = elapsedMs / 1000f
        val decay = exp((-LIFT_DAMPING * LIFT_OMEGA * t).toDouble()).toFloat()
        if (decay < 1e-4f) return -LIFT_EM
        val wd = LIFT_OMEGA * sqrt(1f - LIFT_DAMPING * LIFT_DAMPING)
        val unit = 1f - decay * (cos((wd * t).toDouble()).toFloat() + ((LIFT_DAMPING * LIFT_OMEGA) / wd) * sin((wd * t).toDouble()).toFloat())
        return -LIFT_EM * unit.coerceIn(0f, 1.05f)
    }

    /**
     * Spicy Lyrics Bloom held-word luminous glow alpha (0..0.50).
     * Short words get a subtle shimmer (0.16); held words >= 1s bloom up to 0.50.
     */
    fun bloomGlowAlpha(progress: Float, durationMs: Float): Float {
        if (progress <= 0f || progress >= 1f) return 0f
        val envelope = sin(progress.coerceIn(0f, 1f) * PI).toFloat()
        val holdStrength = ((durationMs - EMPHASIS_FROM_MS) / (EMPHASIS_TO_MS - EMPHASIS_FROM_MS)).coerceIn(0f, 1f)
        val peak = 0.18f + (EMPHASIS_MAX_GLOW_ALPHA - 0.18f) * holdStrength
        return (peak * envelope).coerceIn(0f, EMPHASIS_MAX_GLOW_ALPHA)
    }

    fun bloomWordScale(progress: Float, durationMs: Float): Float {
        if (progress <= 0f || progress >= 1f) return 1f
        val holdStrength = ((durationMs - EMPHASIS_FROM_MS) / (EMPHASIS_TO_MS - EMPHASIS_FROM_MS)).coerceIn(0f, 1f)
        if (holdStrength <= 0f) return 1f
        val envelope = sin(progress.coerceIn(0f, 1f) * PI).toFloat()
        return 1f + EMPHASIS_MAX_SCALE * holdStrength * envelope
    }

    /**
     * Fills reusable per-letter flame buffers for one held Bloom word.
     * The letter buffers use the same flattened indexes as [widthsEm].
     */
    fun updateBloomFlameFrame(
        durationMs: Float,
        elapsedMs: Float,
        startIndex: Int,
        letterCount: Int,
        widthsEm: FloatArray,
        halfGrowthEm: FloatArray,
        scale: FloatArray,
        offsetXEm: FloatArray,
        offsetYEm: FloatArray,
        glowAlpha: FloatArray
    ) {
        if (letterCount <= 0 || durationMs <= 0f) return
        if (elapsedMs <= 0f) {
            for (letter in startIndex until startIndex + letterCount) {
                scale[letter] = 1f
                offsetXEm[letter] = 0f
                offsetYEm[letter] = 0f
                glowAlpha[letter] = 0f
            }
            return
        }

        val phaseMs = minOf(durationMs, BLOOM_FLAME_MAX_PHASE_MS)
        val staggerMs = minOf(0.4f * durationMs / letterCount, BLOOM_FLAME_MAX_STAGGER_MS)
        val holdMs = 2f * durationMs / letterCount
        val peakScale = BLOOM_FLAME_MAX_SCALE *
            ((durationMs / EMPHASIS_FROM_MS).coerceIn(1f, EMPHASIS_TO_MS / EMPHASIS_FROM_MS) - 1f)
        val held = bloomFlameEase((holdMs / phaseMs).coerceIn(0f, 1f))
        val liftLeft = if (elapsedMs > durationMs) {
            (1f + bloomLiftEm(elapsedMs - durationMs) / LIFT_EM).coerceIn(0f, 1f)
        } else {
            1f
        }

        for (index in 0 until letterCount) {
            val target = startIndex + index
            val letterElapsedMs = elapsedMs - index * staggerMs
            val amount = when {
                letterElapsedMs <= 0f -> 0f
                letterElapsedMs < holdMs -> held *
                    bloomFlameSmootherStep((letterElapsedMs / holdMs).coerceIn(0f, 1f))
                else -> held * (1f - bloomFlameSmootherStep(((letterElapsedMs - holdMs) / phaseMs).coerceIn(0f, 1f)))
            }
            scale[target] = 1f + peakScale * amount
            offsetYEm[target] = bloomLiftEm(letterElapsedMs) * liftLeft
            glowAlpha[target] = BLOOM_FLAME_MAX_GLOW_ALPHA * amount
        }

        // Grow each letter around its midpoint and move it away from the word center.
        for (index in 0 until letterCount) {
            val target = startIndex + index
            halfGrowthEm[target] = (scale[target] - 1f) * widthsEm[target] * 0.5f
            offsetXEm[target] = 0f
        }
        val middle = (letterCount - 1) / 2f
        val floorMiddle = floor(middle).toInt()
        val ceilMiddle = ceil(middle).toInt()
        val leftStart = if (floorMiddle == ceilMiddle) floorMiddle - 1 else floorMiddle
        val rightStart = if (floorMiddle == ceilMiddle) ceilMiddle + 1 else ceilMiddle

        for (index in leftStart downTo 0) {
            var push = halfGrowthEm[startIndex + index]
            if (index + 1 <= middle) push += halfGrowthEm[startIndex + index + 1]
            if (index + 1 < middle) push += kotlin.math.abs(offsetXEm[startIndex + index + 1])
            offsetXEm[startIndex + index] = -push * 0.5f
        }
        for (index in rightStart until letterCount) {
            var push = halfGrowthEm[startIndex + index]
            if (index - 1 >= middle) push += halfGrowthEm[startIndex + index - 1]
            if (index - 1 > middle) push += kotlin.math.abs(offsetXEm[startIndex + index - 1])
            offsetXEm[startIndex + index] = push * 0.5f
        }
    }

    /** Spicy Lyrics Bloom held-letter emphasis easing, cubic-bezier(0.25, 0.1, 0.25, 1). */
    fun bloomFlameEase(progress: Float): Float {
        return cubicBezierEase(progress, 0.25f, 0.1f, 0.25f, 1f)
    }

    /** Quintic smootherstep with zero velocity at each animation phase boundary. */
    fun bloomFlameSmootherStep(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        return t * t * t * (t * (t * 6f - 15f) + 10f)
    }

    private fun cubicBezierEase(progress: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val x = progress.coerceIn(0f, 1f)
        if (x <= 0f || x >= 1f) return x

        var low = 0f
        var high = 1f
        repeat(12) {
            val t = (low + high) * 0.5f
            val inverseCurveX = cubicBezierCoordinate(t, x1, x2)
            if (inverseCurveX < x) low = t else high = t
        }
        return cubicBezierCoordinate((low + high) * 0.5f, y1, y2)
    }

    private fun cubicBezierCoordinate(t: Float, firstControl: Float, secondControl: Float): Float {
        val inverse = 1f - t
        return 3f * inverse * inverse * t * firstControl +
            3f * inverse * t * t * secondControl + t * t * t
    }

    /** Spicy Lyrics Spring renderer word Y-offset in em: +0.01 -> -0.0167 -> 0. */
    fun springWordYOffsetEm(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return if (p < 0.9f) {
            val t = p / 0.9f
            val ease = sin(t * PI * 0.5).toFloat()
            0.01f + (-0.0167f - 0.01f) * ease
        } else {
            val t = (p - 0.9f) / 0.1f
            -0.0167f * (1f - t)
        }
    }

    /** Spicy Lyrics Spring renderer word scale: 0.95 -> 1.04 -> 1.0. */
    fun springWordScale(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return if (p < 0.7f) {
            val t = p / 0.7f
            0.95f + (1.04f - 0.95f) * sin(t * PI * 0.5).toFloat()
        } else {
            val t = (p - 0.7f) / 0.3f
            1.04f - 0.04f * t
        }
    }

    /** Spicy Lyrics Spring renderer word glow envelope (0..0.42): ramps 0..0.15, holds 0.15..0.60, fades 0.60..1.0. */
    fun springWordGlowAlpha(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        val unit = when {
            p <= 0f || p >= 1f -> 0f
            p < 0.15f -> p / 0.15f
            p <= 0.60f -> 1f
            else -> (1f - p) / 0.40f
        }
        return (unit * 0.42f).coerceIn(0f, 0.42f)
    }

    /** Spicy Lyrics interlude dot keyframes with smootherstep transitions. */
    fun interludeDotScale(dotIndex: Int, overallProgress: Float): Float {
        val local = ((overallProgress * 3f) - dotIndex).coerceIn(0f, 1f)
        return if (local <= 0f) 0.75f
        else if (local < 0.7f) {
            0.75f + (1.05f - 0.75f) * bloomFlameSmootherStep(local / 0.7f)
        } else {
            1.05f - 0.05f * bloomFlameSmootherStep((local - 0.7f) / 0.3f)
        }
    }

    fun interludeDotYOffsetFraction(dotIndex: Int, overallProgress: Float): Float {
        val local = ((overallProgress * 3f) - dotIndex).coerceIn(0f, 1f)
        return if (local <= 0f || local >= 1f) 0f
        else if (local < 0.9f) {
            -0.12f * bloomFlameSmootherStep(local / 0.9f)
        } else {
            -0.12f * (1f - bloomFlameSmootherStep((local - 0.9f) / 0.1f))
        }
    }

    fun interludeDotOpacity(dotIndex: Int, overallProgress: Float): Float {
        val local = ((overallProgress * 3f) - dotIndex).coerceIn(0f, 1f)
        return if (local <= 0f) 0.35f
        else if (local < 0.6f) 0.35f + 0.65f * bloomFlameSmootherStep(local / 0.6f)
        else 1.0f
    }

    /** Spicy Lyrics Bloom's sequential dot fill plus its staggered fade-in. */
    fun bloomInterludeDotOpacity(dotIndex: Int, elapsedMs: Float, durationMs: Float): Float {
        val duration = durationMs.coerceAtLeast(1f)
        val exitAt = (duration - 500f - BLOOM_DOT_EXIT_GROW_MS).coerceAtLeast(0f)
        val share = (exitAt + BLOOM_DOT_EXIT_GROW_MS) / 3f
        val fill = if (dotIndex < 2) {
            cubicBezierEase((elapsedMs - dotIndex * share) / share, 0f, 0.25f, 1f, 0.58f)
        } else {
            val from = 2f * share
            val room = (exitAt - from).coerceAtLeast(1f)
            val reached = minOf(1f, room / share)
            if (elapsedMs < exitAt) {
                reached * cubicBezierEase((elapsedMs - from) / room, 0f, 0.25f, 1f, 0.58f)
            } else {
                reached + (1f - reached) *
                    ((elapsedMs - exitAt) / BLOOM_DOT_EXIT_GROW_MS).coerceIn(0f, 1f)
            }
        }
        val enter = ((elapsedMs - dotIndex * BLOOM_DOT_ENTER_STAGGER_MS) /
            BLOOM_DOT_ENTER_MS).coerceIn(0f, 1f).let { it * it }
        return (BLOOM_DOT_DIM + (BLOOM_DOT_LIT - BLOOM_DOT_DIM) * fill.coerceIn(0f, 1f)) * enter
    }

    /** Spicy Lyrics Bloom's slow group breath followed by its grow, shrink, and fade. */
    fun bloomInterludeGroupScale(elapsedMs: Float, durationMs: Float): Float {
        val exitAt = (durationMs - 500f - BLOOM_DOT_EXIT_GROW_MS).coerceAtLeast(0f)
        val breathAtExit = bloomDotBreath(exitAt, exitAt)
        return when {
            elapsedMs < exitAt -> bloomDotBreath(elapsedMs, exitAt)
            elapsedMs < exitAt + BLOOM_DOT_EXIT_GROW_MS -> {
                val p = (elapsedMs - exitAt) / BLOOM_DOT_EXIT_GROW_MS
                breathAtExit + (1f + BLOOM_DOT_BREATH_SCALE - breathAtExit) * bloomFlameEase(p)
            }
            else -> {
                val p = ((elapsedMs - exitAt - BLOOM_DOT_EXIT_GROW_MS) /
                    BLOOM_DOT_EXIT_SHRINK_MS).coerceIn(0f, 1f)
                val eased = cubicBezierEase(p, 0.25f, 0f, 1f, 0.2f)
                1f + BLOOM_DOT_BREATH_SCALE +
                    (BLOOM_DOT_EXIT_SCALE - 1f - BLOOM_DOT_BREATH_SCALE) * eased
            }
        }
    }

    fun bloomInterludeGroupOpacity(elapsedMs: Float, durationMs: Float): Float {
        val exitAt = (durationMs - 500f - BLOOM_DOT_EXIT_GROW_MS).coerceAtLeast(0f)
        if (elapsedMs < exitAt + BLOOM_DOT_EXIT_GROW_MS) return 1f
        val p = ((elapsedMs - exitAt - BLOOM_DOT_EXIT_GROW_MS) /
            BLOOM_DOT_EXIT_SHRINK_MS).coerceIn(0f, 1f)
        return 1f - cubicBezierEase(p, 0.25f, 0f, 1f, 0.2f)
    }

    private fun bloomDotBreath(elapsedMs: Float, exitAt: Float): Float {
        val cycles = floor(exitAt / BLOOM_DOT_BREATH_MS).toInt()
        if (cycles < 1) return 1f
        val cycleMs = exitAt / cycles
        val phase = (elapsedMs.coerceIn(0f, exitAt) % cycleMs) / cycleMs
        val extra = BLOOM_DOT_BREATH_SCALE
        return if (phase < 0.5f) {
            1f + extra * cubicBezierEase(phase * 2f, 0.5f, 0.02f, 0.42f, 0.98f)
        } else {
            1f + extra - extra * cubicBezierEase((phase - 0.5f) * 2f, 0.5f, 0.02f, 0.42f, 0.98f)
        }
    }
}
