package com.example.triviaparty.kb

import java.text.Normalizer

/**
 * Forgiving comparison of a typed answer with an accepted name. Case, accents and special letters
 * (Øresund = Oresund), hyphens, apostrophe style and a leading article (le, la, l', les, un, une)
 * never make an answer wrong.
 */
object AnswerMatcher {
    private val MARKS = Regex("""\p{Mn}+""")
    private val SEPARATORS = Regex("""[\s\-‐‑–—_]+""")
    private val ARTICLE = Regex("""^((le|la|les|un|une)\s+|l'\s*)""")

    fun key(text: String): String {
        var s = Normalizer.normalize(text.trim().lowercase(), Normalizer.Form.NFD).replace(MARKS, "")
        s = s.replace("ø", "o").replace("œ", "oe").replace("æ", "ae").replace("ß", "ss")
            .replace('’', '\'').replace('‘', '\'').replace('`', '\'').replace("'", "' ")
        s = s.replace(SEPARATORS, " ").trim()
        return s.replace(ARTICLE, "").replace(Regex("""\s+"""), " ").trim()
    }

    fun matches(typed: String, accepted: Iterable<String>): Boolean {
        val k = key(typed)
        return k.isNotEmpty() && accepted.any { key(it) == k }
    }
}
