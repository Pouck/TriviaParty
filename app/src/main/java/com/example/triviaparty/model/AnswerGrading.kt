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
 * Correct: the same [AnswerMatcher.key], a small typo, or the family name alone for a person's name.
 * A near miss is part of the answer given alone or with extra words (a first name, a longer form): the
 * other teams decide. Anything with a digit has to be exact, so 1914 and 1915 never get close.
 */
object AnswerGrading {
    private const val MIN_PART_LENGTH = 3
    private val FILLER_WORDS = setOf("de", "du", "des", "d'", "le", "la", "les", "et", "of", "the", "von", "van", "saint", "sainte", "st")

    fun match(typed: String, accepted: Iterable<String>): AnswerMatch {
        val typedKey = canonical(AnswerMatcher.key(typed))
        if (typedKey.isEmpty()) return AnswerMatch.CLEAR_MISS
        var near = false
        for (answer in accepted) {
            val key = canonical(AnswerMatcher.key(answer))
            if (key.isEmpty()) continue
            if (key == typedKey || isClose(typedKey, key) || isSurnameOnly(typedKey, key) || isHeadOnly(typedKey, key) ||
                isClose(withoutLinkWords(typedKey), withoutLinkWords(key))) return AnswerMatch.CLEAR_MATCH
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

    private val ORDINAL_SUFFIX = Regex("^(er|ere|re|eme|e|nd|nde|st|nd|rd|th)$")
    private val GLUED_ORDINAL = Regex("^(\\d+)(er|ere|re|eme|e|nd|nde|st|rd|th)$")
    private val ROMAN = Regex("^(x{0,2})(ix|iv|v?i{0,3})$")

    /**
     * Ordinals and roman numerals of a name all become digits, so "François 1er", "François I", "François 1 er" and
     * "François premier" are the same answer.
     */
    private fun canonical(key: String): String {
        val words = key.split(' ').filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        words.forEachIndexed { index, word ->
            val glued = GLUED_ORDINAL.matchEntire(word)
            when {
                glued != null -> out += glued.groupValues[1]
                word == "premier" || word == "premiere" || word == "ier" -> out += "1"
                word.matches(ORDINAL_SUFFIX) && out.lastOrNull()?.all { it.isDigit() } == true -> Unit
                index > 0 && index == words.lastIndex && word.isNotEmpty() && ROMAN.matches(word) -> out += romanValue(word).toString()
                else -> out += word
            }
        }
        return out.joinToString(" ")
    }

    private fun romanValue(roman: String): Int {
        val values = mapOf('i' to 1, 'v' to 5, 'x' to 10)
        var total = 0
        roman.forEachIndexed { i, c ->
            val v = values.getValue(c)
            total += if (i + 1 < roman.length && values.getValue(roman[i + 1]) > v) -v else v
        }
        return total
    }

    private fun isNear(typed: String, accepted: String): Boolean {
        if (typed.any { it.isDigit() } || accepted.any { it.isDigit() }) return false
        return sharesWholeWords(typed, accepted)
    }

    /** A small typo is forgiven outright. Answers with a digit have to be exact. */
    private fun isClose(typed: String, accepted: String): Boolean {
        if (typed.any { it.isDigit() } || accepted.any { it.isDigit() }) return false
        return withinTypoDistance(typed, accepted)
    }

    private val LINK_WORDS = setOf("de", "du", "des", "d'", "le", "la", "les", "et", "of", "the", "von", "van")

    /** "colonne de trajan" and "colonne trajan" are the same once the little link words are dropped. */
    private fun withoutLinkWords(key: String): String = key.split(' ').filter { it !in LINK_WORDS }.joinToString(" ")

    /**
     * What comes before the first link word is enough: "Hydre" for "Hydre de Lerne",
     * The head must be at least four letters.
     */
    private fun isHeadOnly(typed: String, accepted: String): Boolean {
        if (typed.any { it.isDigit() } || accepted.any { it.isDigit() }) return false
        val words = accepted.split(' ')
        val cut = words.indexOfFirst { it in LINK_WORDS }
        if (cut < 1) return false
        val head = words.take(cut).joinToString(" ")
        return head.length >= 4 && (typed == head || withinTypoDistance(typed, head))
    }

    /**
     * The family name alone is enough for a person ("Einstein" for "Albert Einstein"), unless the question
     * lists another accepted answer. Only two- or three-word answers with no filler word count as a name,
     * so "Notre-Dame de Paris" or "Guerre de Cent Ans" never match on their last word.
     */
    private fun isSurnameOnly(typed: String, accepted: String): Boolean {
        val words = accepted.split(' ')
        if (words.size !in 2..3 || words.any { it in FILLER_WORDS || it.any(Char::isDigit) }) return false
        val surname = words.last()
        if (surname.length < MIN_PART_LENGTH || ' ' in typed) return false
        return typed == surname || withinTypoDistance(typed, surname)
    }

    private fun withinTypoDistance(a: String, b: String): Boolean {
        val longest = maxOf(a.length, b.length)
        val allowed = when {
            longest <= 4 -> 0
            longest <= 7 -> 1
            longest <= 12 -> 2
            else -> 3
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
