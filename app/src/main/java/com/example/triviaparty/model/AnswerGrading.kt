package com.example.triviaparty.model

import com.example.triviaparty.kb.AnswerMatcher

/** How a typed answer compares with the accepted ones in hostless games. */
enum class AnswerMatch {
    /** Same answer once case, accents, hyphens and a leading article are ignored. */
    CLEAR_MATCH,
    /** Close but not the same (typo, part of the name, or a longer form): the other teams decide. */
    NEAR_MISS,
    CLEAR_MISS
}

/**
 * Strict first version. Only [AnswerMatcher.key] equality counts as correct. A near miss is a small
 * typo, or whole words of the answer given alone or with extra words ("Einstein" for
 * "Albert Einstein"). Anything with a digit has to be exact, so 1914 and 1915 never get close.
 */
object AnswerGrading {
    private const val MIN_PART_LENGTH = 3
    private val FILLER_WORDS = setOf("de", "du", "des", "d'", "le", "la", "les", "et", "of", "the", "von", "van", "saint", "sainte", "st")

    fun match(typed: String, accepted: Iterable<String>): AnswerMatch {
        val typedKey = AnswerMatcher.key(typed)
        if (typedKey.isEmpty()) return AnswerMatch.CLEAR_MISS
        var near = false
        for (answer in accepted) {
            val key = AnswerMatcher.key(answer)
            if (key.isEmpty()) continue
            if (key == typedKey) return AnswerMatch.CLEAR_MATCH
            if (!near && isNear(typedKey, key)) near = true
        }
        return if (near) AnswerMatch.NEAR_MISS else AnswerMatch.CLEAR_MISS
    }

    /** Questions with a typed answer; every other kind has no typed answer to grade. */
    fun match(question: Question, typed: String): AnswerMatch = when (question) {
        is Question.TextAnswer -> match(typed, question.acceptableAnswers)
        is Question.GuessWho -> match(typed, question.acceptableAnswers)
        else -> AnswerMatch.CLEAR_MISS
    }

    private fun isNear(typed: String, accepted: String): Boolean {
        if (typed.any { it.isDigit() } || accepted.any { it.isDigit() }) return false
        return withinTypoDistance(typed, accepted) || sharesWholeWords(typed, accepted)
    }

    private fun withinTypoDistance(a: String, b: String): Boolean {
        val longest = maxOf(a.length, b.length)
        val allowed = when {
            longest <= 4 -> 0
            longest <= 8 -> 1
            else -> 2
        }
        return allowed > 0 && editDistance(a, b) <= allowed
    }

    /** One answer is a run of whole words of the other, and says something besides filler words. */
    private fun sharesWholeWords(a: String, b: String): Boolean {
        val (short, long) = if (a.length <= b.length) a to b else b to a
        if (short.length < MIN_PART_LENGTH) return false
        val shortWords = short.split(' ')
        if (shortWords.all { it in FILLER_WORDS }) return false
        return " $long ".contains(" $short ")
    }

    /** Edit distance where swapping two neighbouring letters counts as one change. */
    private fun editDistance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }
}
