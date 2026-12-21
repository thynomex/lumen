package com.lumen.audio.data.lyrics

import java.text.Normalizer

/**
 * Phonetic lyrics romanizer modeled 1:1 on Spikerko/spicy-lyrics:
 * - Korean Revised Romanization by sound with whole-line contextual assimilation across syllable
 *   seams (사랑해 -> saranghae, 좋아 -> joa, 좋다 -> jota, 신라 -> silla, 같이 -> gachi, 먹는 -> meongneun).
 * - Japanese Hepburn with geminate っ doubling across syllable seams, ー vowel stretching,
 *   half-width katakana widening, ruby furigana support, and macron expansion (koohii, gakkou).
 * - Cyrillic (with Ukrainian ЄєІіЇїҐґ distinction) & Greek pure-Kotlin tables.
 * - ICU Transliterator fallback for Han/Devanagari/other scripts on API 29+.
 * - Duplicate suppression (bare(romanized) == bare(original) returns null) & syllable-aligned
 *   LyricWord ranges so RomanizedRow.Timed sweeps left-to-right per sung syllable.
 */
object LyricsRomanizer {
    private val kana = arrayOf(
        "a", "a", "i", "i", "u", "u", "e", "e", "o", "o",
        "ka", "ga", "ki", "gi", "ku", "gu", "ke", "ge", "ko", "go",
        "sa", "za", "shi", "ji", "su", "zu", "se", "ze", "so", "zo",
        "ta", "da", "chi", "ji", "", "tsu", "zu", "te", "de", "to", "do",
        "na", "ni", "nu", "ne", "no",
        "ha", "ba", "pa", "hi", "bi", "pi", "fu", "bu", "pu", "he", "be", "pe", "ho", "bo", "po",
        "ma", "mi", "mu", "me", "mo",
        "ya", "ya", "yu", "yu", "yo", "yo",
        "ra", "ri", "ru", "re", "ro",
        "wa", "wa", "wi", "we", "o", "n", "vu", "ka", "ke"
    )

    // ── Spicy Lyrics RomanizeKorean.ts exact contextual Jamo tables ──
    private val CHO = mapOf(
        'ᄀ' to "g", 'ᄁ' to "kk", 'ᄂ' to "n", 'ᄃ' to "d", 'ᄄ' to "tt",
        'ᄅ' to "r", 'ᄆ' to "m", 'ᄇ' to "b", 'ᄈ' to "pp", 'ᄉ' to "s",
        'ᄊ' to "ss", 'ᄋ' to "", 'ᄌ' to "j", 'ᄍ' to "jj", 'ᄎ' to "ch",
        'ᄏ' to "k", 'ᄐ' to "t", 'ᄑ' to "p", 'ᄒ' to "h"
    )

    private val JUNG = mapOf(
        'ᅡ' to "a", 'ᅢ' to "ae", 'ᅣ' to "ya", 'ᅤ' to "yae", 'ᅥ' to "eo",
        'ᅦ' to "e", 'ᅧ' to "yeo", 'ᅨ' to "ye", 'ᅩ' to "o", 'ᅪ' to "wa",
        'ᅫ' to "wae", 'ᅬ' to "oe", 'ᅭ' to "yo", 'ᅮ' to "u", 'ᅯ' to "wo",
        'ᅰ' to "we", 'ᅱ' to "wi", 'ᅲ' to "yu", 'ᅳ' to "eu", 'ᅴ' to "ui",
        'ᅵ' to "i"
    )

    private val JONG = mapOf(
        "ᆨ" to "k", "ᆨᄋ" to "g", "ᆨᄂ" to "ngn", "ᆨᄅ" to "ngn", "ᆨᄆ" to "ngm", "ᆨᄒ" to "kh",
        "ᆩ" to "kk", "ᆩᄋ" to "kg", "ᆩᄂ" to "ngn", "ᆩᄅ" to "ngn", "ᆩᄆ" to "ngm", "ᆩᄒ" to "kh",
        "ᆪ" to "k", "ᆪᄋ" to "ks", "ᆪᄂ" to "ngn", "ᆪᄅ" to "ngn", "ᆪᄆ" to "ngm", "ᆪᄒ" to "kch",
        "ᆫ" to "n", "ᆫᄅ" to "ll",
        "ᆬ" to "n", "ᆬᄋ" to "nj", "ᆬᄂ" to "nn", "ᆬᄅ" to "nn", "ᆬᄆ" to "nm", "ᆬᄒ" to "nch",
        "ᆭ" to "n", "ᆭᄋ" to "n", "ᆭᄅ" to "nn", "ᆭᄀ" to "nk", "ᆭᄃ" to "nt", "ᆭᄌ" to "nch",
        "ᆮ" to "t", "ᆮᄋ" to "d", "ᆮᄂ" to "nn", "ᆮᄅ" to "nn", "ᆮᄆ" to "nm", "ᆮᄒ" to "th",
        "ᆯ" to "l", "ᆯᄋ" to "r", "ᆯᄂ" to "ll",
        "ᆰ" to "k", "ᆰᄋ" to "lg", "ᆰᄂ" to "ngn", "ᆰᄅ" to "ngn", "ᆰᄆ" to "ngm", "ᆰᄒ" to "lkh",
        "ᆱ" to "m", "ᆱᄋ" to "lm", "ᆱᄂ" to "mn", "ᆱᄅ" to "mn", "ᆱᄆ" to "mm", "ᆱᄒ" to "lmh",
        "ᆲ" to "p", "ᆲᄋ" to "lb", "ᆲᄂ" to "mn", "ᆲᄅ" to "mn", "ᆲᄆ" to "mm", "ᆲᄒ" to "lph",
        "ᆳ" to "t", "ᆳᄋ" to "ls", "ᆳᄂ" to "nn", "ᆳᄅ" to "nn", "ᆳᄆ" to "nm", "ᆳᄒ" to "lsh",
        "ᆴ" to "t", "ᆴᄋ" to "lt", "ᆴᄂ" to "nn", "ᆴᄅ" to "nn", "ᆴᄆ" to "nm", "ᆴᄒ" to "lth",
        "ᆵ" to "p", "ᆵᄋ" to "lp", "ᆵᄂ" to "mn", "ᆵᄅ" to "mn", "ᆵᄆ" to "mm", "ᆵᄒ" to "lph",
        "ᆶ" to "l", "ᆶᄋ" to "r", "ᆶᄂ" to "ll", "ᆶᄅ" to "ll", "ᆶᄆ" to "lm", "ᆶᄒ" to "lh",
        "ᆶᄀ" to "lk", "ᆶᄃ" to "lt", "ᆶᄌ" to "lch",
        "ᆷ" to "m", "ᆷᄅ" to "mn",
        "ᆸ" to "p", "ᆸᄋ" to "b", "ᆸᄂ" to "mn", "ᆸᄅ" to "mn", "ᆸᄆ" to "mm", "ᆸᄒ" to "ph",
        "ᆹ" to "p", "ᆹᄋ" to "ps", "ᆹᄂ" to "mn", "ᆹᄅ" to "mn", "ᆹᄆ" to "mm", "ᆹᄒ" to "psh",
        "ᆺ" to "t", "ᆺᄋ" to "s", "ᆺᄂ" to "nn", "ᆺᄅ" to "nn", "ᆺᄆ" to "nm", "ᆺᄒ" to "sh",
        "ᆻ" to "t", "ᆻᄋ" to "ss", "ᆻᄂ" to "nn", "ᆻᄅ" to "nn", "ᆻᄆ" to "nm", "ᆻᄒ" to "th",
        "ᆼ" to "ng",
        "ᆽ" to "t", "ᆽᄋ" to "j", "ᆽᄂ" to "nn", "ᆽᄅ" to "nn", "ᆽᄆ" to "nm", "ᆽᄒ" to "ch",
        "ᆾ" to "t", "ᆾᄋ" to "ch", "ᆾᄂ" to "nn", "ᆾᄅ" to "nn", "ᆾᄆ" to "nm", "ᆾᄒ" to "ch",
        "ᆿ" to "k", "ᆿᄋ" to "k", "ᆿᄂ" to "ngn", "ᆿᄅ" to "ngn", "ᆿᄆ" to "ngm", "ᆿᄒ" to "kh",
        "ᇀ" to "t", "ᇀᄋ" to "t", "ᇀᄂ" to "nn", "ᇀᄅ" to "nn", "ᇀᄆ" to "nm", "ᇀᄒ" to "th",
        "ᇁ" to "p", "ᇁᄋ" to "p", "ᇁᄂ" to "mn", "ᇁᄅ" to "mn", "ᇁᄆ" to "mm", "ᇁᄒ" to "ph",
        "ᇂ" to "t", "ᇂᄋ" to "", "ᇂᄀ" to "k", "ᇂᄃ" to "t", "ᇂᄌ" to "ch",
        "ᇂᄂ" to "nn", "ᇂᄅ" to "nn", "ᇂᄆ" to "mm", "ᇂᄒ" to "t",
        // Palatalization: ㄷ/ㅌ before 이 (같이 -> gachi, 굳이 -> guji, 닫혀 -> dachyeo)
        "ᆮ이" to "j",
        "ᇀ이" to "ch",
        "ᆮ히" to "ch",
        "ᆮ혀" to "ch",
        "ᆴ이" to "lch"
    )

    private val ONSET_REGEX = Regex("(ch|ss|kk|tt|pp|jj|[a-z])$")
    private val ZERO_WIDTH_REGEX = Regex("[​-‍⁠﻿]")
    private val RUBY_READING_REGEX = Regex("[\\p{IsHan}]+[\\(（]([ぁ-ゖァ-ー]+)[\\)）]")
    private val UKRAINIAN_HINT_REGEX = Regex("[ЄєІіЇїҐґ]")

    private val CYRILLIC_BASE = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "yo",
        'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m",
        'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
        'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "shch",
        'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
        'є' to "ye", 'і' to "i", 'ї' to "yi", 'ґ' to "g"
    )

    private val GREEK_BASE = mapOf(
        'α' to "a", 'β' to "v", 'γ' to "g", 'δ' to "d", 'ε' to "e", 'ζ' to "z", 'η' to "i",
        'θ' to "th", 'ι' to "i", 'κ' to "k", 'λ' to "l", 'μ' to "m", 'ν' to "n", 'ξ' to "x",
        'ο' to "o", 'π' to "p", 'ρ' to "r", 'σ' to "s", 'ς' to "s", 'τ' to "t", 'υ' to "y",
        'φ' to "f", 'χ' to "ch", 'ψ' to "ps", 'ω' to "o",
        'ά' to "a", 'έ' to "e", 'ή' to "i", 'ί' to "i", 'ό' to "o", 'ύ' to "y", 'ώ' to "o",
        'ϊ' to "i", 'ϋ' to "y", 'ΐ' to "i", 'ΰ' to "y"
    )

    private fun hiragana(character: Char): Char = if (character in 'ァ'..'ヶ') character - 0x60 else character

    /** Spicy Lyrics bare(text): strip zero-width chars, spaces, and case to suppress duplicate rows. */
    fun bare(text: String): String = ZERO_WIDTH_REGEX.replace(text, "")
        .replace(Regex("\\s+"), "")
        .lowercase()

    fun stripZeroWidth(text: String): String = ZERO_WIDTH_REGEX.replace(text, "")

    /** Spicy Lyrics KoreanCharReadings: one phonetic reading per character using surrounding line context. */
    fun koreanCharReadings(text: String): List<String> {
        val blocks = Array(text.length) { i ->
            val c = text[i]
            val idx = c.code - 0xAC00
            if (idx in 0..11171) {
                val cho = (idx / 588 + 0x1100).toChar()
                val jung = ((idx % 588) / 28 + 0x1161).toChar()
                val jongIdx = idx % 28
                if (jongIdx != 0) "$cho$jung${(jongIdx + 0x11A7).toChar()}" else "$cho$jung"
            } else {
                c.toString()
            }
        }
        val out = ArrayList<String>(text.length)
        var carried: String? = null
        for (i in blocks.indices) {
            val block = blocks[i]
            if (block.length < 2) {
                carried = null
                out.add(block)
                continue
            }
            val next = if (i + 1 < blocks.size) blocks[i + 1] else ""
            val sb = StringBuilder()
            sb.append(carried ?: CHO[block[0]] ?: block[0].toString())
            carried = null
            sb.append(JUNG[block[1]] ?: block[1].toString())
            if (block.length == 3) {
                val last = block[2]
                val nextIsBlock = next.length >= 2
                val joined = if (nextIsBlock) {
                    JONG["$last${next[0]}${next[1]}"] ?: JONG["$last${next[0]}"]
                } else null
                if (joined != null) {
                    val onset = ONSET_REGEX.find(joined)?.value.orEmpty()
                    carried = onset
                    sb.append(joined.substring(0, joined.length - onset.length))
                } else {
                    sb.append(JONG[last.toString()] ?: last.toString())
                }
            }
            out.add(sb.toString())
        }
        return out
    }

    private fun widenHalfWidthKatakana(text: String): String {
        var needsWiden = false
        for (ch in text) {
            if (ch in '｡'..'ﾟ') {
                needsWiden = true
                break
            }
        }
        if (!needsWiden) return text
        return buildString(text.length) {
            for (ch in text) {
                if (ch in '｡'..'ﾟ') {
                    val wide = Normalizer.normalize(ch.toString(), Normalizer.Form.NFKC)
                    append(if (wide.length == 1) wide else ch)
                } else {
                    append(ch)
                }
            }
        }
    }

    private fun expandRubyFurigana(text: String): String {
        if ('(' !in text && '（' !in text) return text
        return RUBY_READING_REGEX.replace(text) { it.groupValues[1] }
    }

    private fun expandMacrons(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                'ā' -> append("aa"); 'ī' -> append("ii"); 'ū' -> append("uu"); 'ē' -> append("ee"); 'ō' -> append("oo")
                'Ā' -> append("Aa"); 'Ī' -> append("Ii"); 'Ū' -> append("Uu"); 'Ē' -> append("Ee"); 'Ō' -> append("Oo")
                '『', '』' -> append('"')
                '〜' -> append('~')
                else -> append(ch)
            }
        }
    }

    @JvmStatic fun romanize(text: String): String = romanize(text, LyricsQolState(romanizationEnabled = true))

    fun romanize(
        text: String,
        state: LyricsQolState,
        japaneseContext: Boolean = text.any(::isKana),
        tokenizedInput: String? = null
    ): String {
        val isUkrainian = UKRAINIAN_HINT_REGEX.containsMatchIn(text)
        val input = tokenizedInput ?: tokenizeJapanese(text, state, japaneseContext)
        return romanizeWith(input, state) { run -> transliterate(run, isUkrainian) }
    }

    private fun tokenizeJapanese(text: String, state: LyricsQolState, japaneseContext: Boolean): String {
        if (!state.romanizationEnabled || !state.romanizeJapanese || !japaneseContext ||
            !text.any { it in '一'..'鿿' }) return text
        val expanded = expandRubyFurigana(text)
        return JapaneseLanguagePackManager.tokenizerOrNull()?.tokenize(expanded)?.joinToString("") { token ->
            (token as? com.atilika.kuromoji.ipadic.Token)?.reading
                ?.takeUnless { it == "*" || it.isEmpty() } ?: token.surface
        } ?: expanded
    }

    private fun isKana(c: Char): Boolean = c in 'ぁ'..'ヿ' || c in 'ｦ'..'ﾟ'

    internal fun romanizeWith(text: String, state: LyricsQolState, convert: (String) -> String): String {
        if (!state.romanizationEnabled || text.isEmpty()) return text
        val normalized = if (state.romanizeJapanese) expandRubyFurigana(widenHalfWidthKatakana(text)) else text
        val fastConverted = romanizeKanaHangul(normalized, state)
        val result = buildString(fastConverted.length) {
            var start = 0
            while (start < fastConverted.length) {
                val cp = fastConverted.codePointAt(start)
                val script = Character.UnicodeScript.of(cp)
                var end = start + Character.charCount(cp)
                while (end < fastConverted.length) {
                    val next = fastConverted.codePointAt(end)
                    val nextScript = Character.UnicodeScript.of(next)
                    if (nextScript != script && nextScript != Character.UnicodeScript.INHERITED) break
                    end += Character.charCount(next)
                }
                val enabled = when (script) {
                    Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> state.romanizeJapanese
                    Character.UnicodeScript.HANGUL -> state.romanizeKorean
                    Character.UnicodeScript.HAN -> state.romanizeChinese
                    Character.UnicodeScript.DEVANAGARI -> state.romanizeHindi
                    Character.UnicodeScript.LATIN, Character.UnicodeScript.COMMON,
                    Character.UnicodeScript.INHERITED, Character.UnicodeScript.UNKNOWN -> false
                    else -> state.romanizeOther
                }
                val run = fastConverted.substring(start, end)
                append(if (enabled) convert(run) else run)
                start = end
            }
        }
        return expandMacrons(result)
    }

    private val transliterator by lazy {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            runCatching { android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII") }.getOrNull()
        } else null
    }

    private fun transliterate(text: String, isUkrainian: Boolean = false): String {
        if (text.any { it in 'Ѐ'..'ӿ' || it in 'Ͱ'..'Ͽ' }) {
            return buildString(text.length * 2) {
                for (orig in text) {
                    val lower = orig.lowercaseChar()
                    val mapped = when {
                        orig in 'Ѐ'..'ӿ' -> if (isUkrainian && lower == 'и') "y" else CYRILLIC_BASE[lower]
                        orig in 'Ͱ'..'Ͽ' -> GREEK_BASE[lower]
                        else -> null
                    }
                    if (mapped != null) {
                        append(if (orig.isUpperCase() && mapped.isNotEmpty()) mapped.replaceFirstChar { it.uppercaseChar() } else mapped)
                    } else {
                        append(orig)
                    }
                }
            }
        }
        return if (android.os.Build.VERSION.SDK_INT >= 29) {
            synchronized(this) { transliterator?.transliterate(text) ?: text }
        } else text
    }

    private fun romanizeKanaHangul(text: String, state: LyricsQolState): String {
        val koreanReadings = if (state.romanizeKorean && text.any { it in '가'..'힣' }) {
            koreanCharReadings(text)
        } else null
        return buildString(text.length * 2) {
            var index = 0
            var doubleNext = false
            while (index < text.length) {
                val orig = text[index]
                val hira = hiragana(orig)
                when {
                    koreanReadings != null && orig in '가'..'힣' -> {
                        doubleNext = false
                        append(koreanReadings[index])
                    }
                    state.romanizeJapanese && hira == 'っ' -> {
                        doubleNext = true
                    }
                    state.romanizeJapanese && orig == 'ー' -> {
                        doubleNext = false
                        lastOrNull { it in "aeiouAEIOU" }?.let { append(it.lowercaseChar()) }
                    }
                    state.romanizeJapanese && hira in 'ぁ'..'ゖ' -> {
                        var sound = kana.getOrNull(hira.code - 0x3041).orEmpty()
                        val next = text.getOrNull(index + 1)?.let(::hiragana)
                        if (sound.endsWith('i') && next != null && next in "ゃゅょ") {
                            val ending = when (next) { 'ゃ' -> "a"; 'ゅ' -> "u"; else -> "o" }
                            sound = when (sound) {
                                "shi" -> "sh"; "chi" -> "ch"; "ji" -> "j"
                                else -> sound.dropLast(1) + "y"
                            } + ending
                            index++
                        } else if (next != null && next in "ぁぃぅぇぉ" && hira in "ふゔてでしじち") {
                            sound = when (hira) {
                                'ふ' -> "f"; 'ゔ' -> "v"; 'て' -> "t"; 'で' -> "d"
                                'し' -> "sh"; 'じ' -> "j"; else -> "ch"
                            } + kana[next.code - 0x3041]
                            index++
                        }
                        if (doubleNext && sound.isNotEmpty() && sound.first() !in "aeioun") {
                            append(if (sound.startsWith("ch")) 't' else sound.first())
                        }
                        doubleNext = false
                        append(sound)
                    }
                    else -> {
                        append(orig)
                        doubleNext = false
                    }
                }
                index++
            }
        }
    }

    /**
     * Romanizes a syllable-synced line using whole-line phonetic context so seams across split
     * syllables assimilate naturally (e.g. 먹|는 -> meong|neun, 같|이 -> ga|chi, 黙っ|て -> damat|te),
     * while emitting aligned LyricWords whose charRanges match the resulting romanized line.
     */
    private fun romanizeSyllableLine(
        line: LyricLine,
        state: LyricsQolState,
        japaneseContext: Boolean
    ): Pair<String, List<LyricWord>>? {
        if (line.words.isEmpty()) return null
        val sortedWords = line.words.sortedBy { it.charRange.first }
        val joinedOriginal = buildString {
            sortedWords.forEachIndexed { idx, w ->
                if (idx > 0 && needsSpaceBetween(sortedWords[idx - 1].text, w.text)) append(' ')
                append(w.text)
            }
        }
        val koreanAll = if (state.romanizeKorean && joinedOriginal.any { it in '가'..'힣' }) {
            koreanCharReadings(joinedOriginal)
        } else null

        val outText = StringBuilder()
        val outWords = ArrayList<LyricWord>(sortedWords.size)
        var cursorInJoined = 0
        var lastVowel: Char? = null
        var pendingGeminate = false

        for (idx in sortedWords.indices) {
            val word = sortedWords[idx]
            val addSpace = idx > 0 && needsSpaceBetween(sortedWords[idx - 1].text, word.text)
            if (addSpace) cursorInJoined++
            val sliceStart = cursorInJoined
            cursorInJoined += word.text.length

            val rawPiece = if (koreanAll != null && word.text.any { it in '가'..'힣' }) {
                buildString {
                    for (offset in word.text.indices) {
                        val pos = sliceStart + offset
                        val ch = word.text[offset]
                        if (ch in '가'..'힣' && pos < koreanAll.size) {
                            append(koreanAll[pos])
                        } else {
                            append(romanize(ch.toString(), state))
                        }
                    }
                }
            } else {
                var piece = word.text
                var trailingGeminate = false
                if (state.romanizeJapanese && piece.isNotEmpty() && hiragana(piece.last()) == 'っ') {
                    trailingGeminate = true
                    piece = piece.dropLast(1)
                }
                var converted = romanize(piece, state, japaneseContext)
                if (state.romanizeJapanese && converted.startsWith("ー") && lastVowel != null) {
                    val count = converted.takeWhile { it == 'ー' }.length
                    converted = lastVowel.toString().repeat(count) + converted.drop(count)
                }
                if (pendingGeminate && converted.isNotEmpty() && converted.first().lowercaseChar() !in "aeioun ") {
                    val prefix = if (converted.startsWith("ch", ignoreCase = true)) "t" else converted.first().lowercaseChar().toString()
                    converted = prefix + converted
                }
                pendingGeminate = trailingGeminate
                converted
            }

            val cleanPiece = stripZeroWidth(rawPiece).trim()
            if (cleanPiece.isEmpty()) continue
            if (outText.isNotEmpty() && (addSpace || word.text.startsWith(' ') || sortedWords[idx - 1].text.endsWith(' '))) {
                outText.append(' ')
            }
            val startRange = outText.length
            outText.append(cleanPiece)
            val endRange = outText.length - 1
            outWords.add(
                LyricWord(
                    text = cleanPiece,
                    absoluteStartTimeMs = word.absoluteStartTimeMs,
                    durationMs = word.durationMs,
                    charRange = startRange..endRange
                )
            )
            cleanPiece.lastOrNull { it.lowercaseChar() in "aeiou" }?.let { lastVowel = it.lowercaseChar() }
        }

        val finalLine = outText.toString().replace(Regex("\\s+"), " ").trim()
        if (finalLine.isEmpty() || bare(finalLine) == bare(line.content)) return null
        return finalLine to outWords
    }

    private fun needsSpaceBetween(prev: String, next: String): Boolean {
        if (prev.isEmpty() || next.isEmpty()) return false
        if (prev.last().isWhitespace() || next.first().isWhitespace()) return false
        val prevIsCjk = isCjkChar(prev.last())
        val nextIsCjk = isCjkChar(next.first())
        return !(prevIsCjk && nextIsCjk)
    }

    private fun isCjkChar(c: Char): Boolean =
        c in '぀'..'ヿ' || c in '一'..'鿿' || c in '가'..'힣'

    @JvmStatic @JvmOverloads fun romanizeLines(lines: List<LyricLine>, enabled: Boolean = true): List<LyricLine> =
        romanizeLines(lines, LyricsQolState(romanizationEnabled = enabled))

    fun romanizeLines(lines: List<LyricLine>, state: LyricsQolState): List<LyricLine> {
        if (!state.romanizationEnabled) return lines
        val japaneseContext = lines.any { it.content.any(::isKana) } || !state.romanizeChinese
        return lines.map { line ->
            val bg = romanizeLines(line.backgroundVocals, state)
            if (line.isInterlude || line.content.isBlank()) {
                if (bg === line.backgroundVocals) line else line.copy(backgroundVocals = bg)
            } else {
                // Preserve provider-supplied romanization if distinct from source text.
                val existing = line.romanizedContent?.let { stripZeroWidth(it).replace(Regex("\\s+"), " ").trim() }
                    ?.takeIf { it.isNotEmpty() && bare(it) != bare(line.content) }
                if (existing != null) {
                    line.copy(romanizedContent = existing, backgroundVocals = bg)
                } else {
                    val syllableResult = if (line.isWordByWord && line.words.isNotEmpty()) {
                        romanizeSyllableLine(line, state, japaneseContext)
                    } else null
                    if (syllableResult != null) {
                        line.copy(
                            romanizedContent = syllableResult.first,
                            romanizedWords = syllableResult.second,
                            backgroundVocals = bg
                        )
                    } else {
                        // Kuromoji is invoked once for the complete line. Tokenizing each word
                        // separately is both slower and produces different readings at word seams.
                        val tokenized = tokenizeJapanese(line.content, state, japaneseContext)
                        val converted = stripZeroWidth(romanize(line.content, state, japaneseContext, tokenized))
                            .replace(Regex("\\s+"), " ")
                            .trim()
                        val distinct = converted.takeIf { it.isNotEmpty() && bare(it) != bare(line.content) }
                        line.copy(romanizedContent = distinct, romanizedWords = emptyList(), backgroundVocals = bg)
                    }
                }
            }
        }
    }
}
