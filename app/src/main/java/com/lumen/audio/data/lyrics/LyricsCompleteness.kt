package com.lumen.audio.data.lyrics

import java.util.Locale

/** Compares synchronized provider text when one result may be a suffix of another. */
internal object LyricsCompleteness {
    const val CURRENT_REVIEW_VERSION = 1

    private val tokenPattern = Regex("[\\p{L}\\p{N}]+")

    fun isStrictlyMoreComplete(candidate: LyricsResult, current: LyricsResult): Boolean {
        candidate.prepareParsedLines()
        current.prepareParsedLines()
        if (!candidate.isSynced || !current.isSynced) return false
        val candidateTokens = tokens(candidate)
        val currentTokens = tokens(current)
        if (currentTokens.size < 3 || candidateTokens.size <= currentTokens.size) return false

        val start = indexOfSequence(candidateTokens, currentTokens)
        if (start < 0) return false

        val leadingTokens = start
        val trailingTokens = candidateTokens.size - start - currentTokens.size
        return leadingTokens >= 2 || trailingTokens >= 2
    }

    private fun tokens(result: LyricsResult): List<String> = result.parsedLines.orEmpty()
        .asSequence()
        .filter { !it.isInterlude && !it.isBackground && it.content.isNotBlank() }
        .flatMap { tokenPattern.findAll(it.content.lowercase(Locale.ROOT)).map { match -> match.value } }
        .toList()

    private fun indexOfSequence(source: List<String>, pattern: List<String>): Int {
        val fallback = IntArray(pattern.size)
        var matched = 0
        for (index in 1 until pattern.size) {
            while (matched > 0 && pattern[index] != pattern[matched]) matched = fallback[matched - 1]
            if (pattern[index] == pattern[matched]) matched++
            fallback[index] = matched
        }

        matched = 0
        for (index in source.indices) {
            while (matched > 0 && source[index] != pattern[matched]) matched = fallback[matched - 1]
            if (source[index] == pattern[matched]) matched++
            if (matched == pattern.size) return index - pattern.size + 1
        }
        return -1
    }
}
