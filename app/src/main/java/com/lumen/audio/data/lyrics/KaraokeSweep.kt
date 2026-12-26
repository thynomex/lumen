package com.lumen.audio.data.lyrics

import android.icu.text.BreakIterator
import java.util.Locale

/** Geometry is built once per text layout, never once per playback frame. */
internal class KaraokeSweep(
    words: List<LyricWord>,
    textLength: Int,
    wordOffset: Int,
    private val fixedFeatherPx: Float = 0f,
    layoutText: String? = null,
    fontSizePx: Float = 36f,
    allowBloomFlame: Boolean = true,
    glyphAt: (Int) -> Glyph
) {
    internal data class Glyph(
        val left: Float, val right: Float, val top: Float, val bottom: Float,
        val visualLine: Int, val rtl: Boolean
    )

    internal data class Span(
        val word: Int, val left: Float, val right: Float, val top: Float, val bottom: Float,
        val visualLine: Int, val rtl: Boolean, val distance: Float, val wordWidth: Float,
        private val overrideFeatherPx: Float = 0f
    ) {
        val width: Float get() = right - left
        val feather: Float
            get() = if (overrideFeatherPx > 0f) overrideFeatherPx else (wordWidth * 0.18f).coerceIn(4f, 36f)
        fun front(progress: Float): Float = progress * (wordWidth + feather) - distance
    }

    internal data class FlameLetter(
        val wordIndex: Int,
        val spanIndex: Int,
        val left: Float,
        val right: Float,
        val top: Float,
        val bottom: Float,
        val frameIndex: Int
    )

    private data class FlameGroup(val wordIndex: Int, val firstLetter: Int, val letterCount: Int)
    private data class PendingSpan(val word: Int, val glyph: Glyph)
    private val timing = words.sortedBy { it.charRange.first }
    val spans: List<Span>
    val progress = FloatArray(timing.size)
    val linearProgress = FloatArray(timing.size)
    val elapsedMs = FloatArray(timing.size)
    val durationMs = FloatArray(timing.size) { timing[it].durationMs.coerceAtLeast(120L).toFloat() }
    val flameLetters: List<FlameLetter>
    val flameScale: FloatArray
    val flameOffsetXEm: FloatArray
    val flameOffsetYEm: FloatArray
    val flameGlowAlpha: FloatArray
    private val flameHalfGrowthEm: FloatArray
    private val flameWidthsEm: FloatArray
    private val flameGroups: Array<FlameGroup?>

    init {
        val measuredGlyphs = if (timing.isEmpty()) emptyArray() else Array(textLength.coerceAtLeast(0)) { glyphAt(it) }
        val pending = mutableListOf<PendingSpan>()
        if (timing.isNotEmpty()) {
            var word = 0
            for (index in 0 until textLength) {
                val absoluteIndex = index + wordOffset
                while (word + 1 < timing.size && timing[word + 1].charRange.first <= absoluteIndex) word++
                val glyph = measuredGlyphs[index]
                if (glyph.right <= glyph.left) continue
                val last = pending.lastOrNull()
                if (last != null && last.word == word && last.glyph.visualLine == glyph.visualLine &&
                    last.glyph.rtl == glyph.rtl &&
                    glyph.left <= last.glyph.right + 1f && glyph.right >= last.glyph.left - 1f) {
                    pending[pending.lastIndex] = last.copy(glyph = glyph.copy(
                        left = minOf(last.glyph.left, glyph.left),
                        right = maxOf(last.glyph.right, glyph.right)
                    ))
                } else pending.add(PendingSpan(word, glyph))
            }
        }
        val widths = FloatArray(timing.size)
        pending.forEach { widths[it.word] += it.glyph.right - it.glyph.left }
        val distances = FloatArray(timing.size)
        spans = pending.map { (word, glyph) ->
            val span = Span(
                word, glyph.left, glyph.right, glyph.top, glyph.bottom,
                glyph.visualLine, glyph.rtl, distances[word], widths[word], fixedFeatherPx
            )
            distances[word] += span.width
            span
        }.sortedWith(compareBy<Span> { it.visualLine }.thenBy { it.left })

        val letters = mutableListOf<FlameLetter>()
        flameGroups = arrayOfNulls(timing.size)
        if (allowBloomFlame && layoutText != null && fontSizePx > 0f) {
            val breaker = BreakIterator.getCharacterInstance(Locale.ROOT)
            breaker.setText(layoutText)
            timing.forEachIndexed { wordIndex, word ->
                if (word.isBackground || word.durationMs < 1000L) return@forEachIndexed
                val start = (word.charRange.first - wordOffset).coerceIn(0, textLength)
                val endExclusive = (word.charRange.last - wordOffset + 1).coerceIn(start, textLength)
                if (endExclusive <= start) return@forEachIndexed
                if (!breaker.isBoundary(start) || !breaker.isBoundary(endExclusive)) return@forEachIndexed
                val ranges = splitGraphemes(breaker, layoutText, start, endExclusive)
                if (ranges.size !in 2..7) return@forEachIndexed

                val wordLetters = mutableListOf<FlameLetter>()
                var hasRtlGlyph = false
                var validWord = true
                for (range in ranges) {
                    var left = Float.POSITIVE_INFINITY
                    var right = Float.NEGATIVE_INFINITY
                    var top = Float.POSITIVE_INFINITY
                    var bottom = Float.NEGATIVE_INFINITY
                    var visualLine = -1
                    for (charIndex in range) {
                        val glyph = measuredGlyphs[charIndex]
                        if (glyph.right <= glyph.left) continue
                        if (visualLine < 0) visualLine = glyph.visualLine
                        if (glyph.visualLine != visualLine) {
                            validWord = false
                            break
                        }
                        hasRtlGlyph = hasRtlGlyph || glyph.rtl
                        left = minOf(left, glyph.left)
                        right = maxOf(right, glyph.right)
                        top = minOf(top, glyph.top)
                        bottom = maxOf(bottom, glyph.bottom)
                    }
                    if (!validWord || visualLine < 0 || right <= left || bottom <= top) {
                        validWord = false
                        break
                    }
                    val centerX = (left + right) * 0.5f
                    val spanIndex = spans.indices.firstOrNull { index ->
                        val span = spans[index]
                        span.word == wordIndex && span.visualLine == visualLine &&
                            centerX >= span.left - 1f && centerX <= span.right + 1f
                    }
                    if (spanIndex == null) {
                        validWord = false
                        break
                    }
                    wordLetters += FlameLetter(wordIndex, spanIndex, left, right, top, bottom, -1)
                }
                if (!validWord || hasRtlGlyph || wordLetters.size != ranges.size) return@forEachIndexed

                val firstLetter = letters.size
                wordLetters.forEachIndexed { index, letter ->
                    letters += letter.copy(frameIndex = firstLetter + index)
                }
                flameGroups[wordIndex] = FlameGroup(wordIndex, firstLetter, wordLetters.size)
            }
        }
        flameLetters = letters
        flameWidthsEm = FloatArray(letters.size) { index ->
            ((letters[index].right - letters[index].left) / fontSizePx).coerceAtLeast(0f)
        }
        flameHalfGrowthEm = FloatArray(letters.size)
        flameScale = FloatArray(letters.size) { 1f }
        flameOffsetXEm = FloatArray(letters.size)
        flameOffsetYEm = FloatArray(letters.size)
        flameGlowAlpha = FloatArray(letters.size)
    }

    fun update(positionMs: Float) {
        for (index in timing.indices) {
            val word = timing[index]
            val elapsed = positionMs - word.absoluteStartTimeMs.toFloat()
            elapsedMs[index] = elapsed
            val dur = durationMs[index]
            val linear = (elapsed / dur).coerceIn(0f, 1f)
            linearProgress[index] = linear
            val remaining = 1f - linear
            progress[index] = 1f - remaining * remaining * remaining
        }

        flameGroups.forEach { group ->
            if (group != null) {
                SpicyLyricsPhysics.updateBloomFlameFrame(
                    durationMs[group.wordIndex],
                    elapsedMs[group.wordIndex],
                    group.firstLetter,
                    group.letterCount,
                    flameWidthsEm,
                    flameHalfGrowthEm,
                    flameScale,
                    flameOffsetXEm,
                    flameOffsetYEm,
                    flameGlowAlpha
                )
            }
        }
    }

    fun isFlameWord(wordIndex: Int): Boolean =
        wordIndex in flameGroups.indices && flameGroups[wordIndex] != null
}

private fun splitGraphemes(
    breaker: BreakIterator,
    text: String,
    start: Int,
    endExclusive: Int
): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    var cursor = start
    while (cursor < endExclusive) {
        val boundary = breaker.following(cursor)
        val next = if (boundary == BreakIterator.DONE) endExclusive else minOf(boundary, endExclusive)
        if (next <= cursor) {
            cursor++
            continue
        }
        val range = cursor until next
        val previous = ranges.lastOrNull()
        if (previous != null && graphemeEndsWithJoiner(text, previous.last + 1) &&
            text.substring(range.first, range.last + 1).isNotBlank()
        ) {
            ranges[ranges.lastIndex] = previous.first..range.last
        } else {
            ranges += range
        }
        cursor = next
    }
    return ranges
}

private val BloomFlameViramaCodePoints = setOf(
    0x094D, 0x09CD, 0x0A4D, 0x0ACD, 0x0B4D, 0x0BCD,
    0x0C4D, 0x0CCD, 0x0D4D, 0x0DCA, 0x0E3A, 0x0F84,
    0x1039, 0x103A, 0x1714, 0x1734, 0x17D2, 0x1A60,
    0x1B44, 0x1BAA, 0x1BAB, 0xA806, 0xA8C4, 0xA953,
    0xA9C0, 0xAAF6, 0xABED, 0x10A3F, 0x11046, 0x11070,
    0x11133, 0x11134, 0x111C0, 0x11235, 0x112EA, 0x1134D,
    0x11442, 0x11446, 0x114C2, 0x115BF, 0x1163F, 0x116B6,
    0x1172B, 0x11839, 0x1193D, 0x1193E, 0x119E0, 0x11A34,
    0x11A47, 0x11A99, 0x11C3F, 0x11D44, 0x11D45, 0x11D97
)

private fun graphemeEndsWithJoiner(text: String, endExclusive: Int): Boolean {
    val codePoint = Character.codePointBefore(text, endExclusive)
    return codePoint == 0x200D || codePoint in BloomFlameViramaCodePoints
}
