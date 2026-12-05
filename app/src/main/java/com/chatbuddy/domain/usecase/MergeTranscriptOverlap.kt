package com.chatbuddy.domain.usecase

import java.util.Locale

/** Join overlapping ASR windows without duplicating their common boundary words. */
fun mergeTranscriptOverlap(prefix: String, next: String): String {
    if (prefix.isBlank()) return next.trim()
    if (next.isBlank()) return prefix.trim()
    val left = prefix.trim().split(Regex("\\s+"))
    val right = next.trim().split(Regex("\\s+"))
    val overlap = (minOf(left.size, right.size, 32) downTo 1).firstOrNull { size ->
        left.takeLast(size).map(::comparisonWord) == right.take(size).map(::comparisonWord)
    } ?: 0
    return (left + right.drop(overlap)).joinToString(" ")
}

private fun comparisonWord(word: String): String = word.trim { !it.isLetterOrDigit() }.lowercase(Locale.ROOT)
