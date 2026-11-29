package com.example.triviaparty.kb

/**
 * Expands an accepted-answer pattern into every form a player may type.
 * `[x]` is an optional part and `[x/y]` is an optional choice between alternatives, so
 * "Tortue [verte] [de mer/marine]" accepts "Tortue", "Tortue verte", "Tortue de mer",
 * "Tortue verte marine", and so on. A pattern without brackets is just itself.
 */
object NamePattern {
    private val GROUP = Regex("""\[([^\]]*)\]""")
    private const val MAX_FORMS = 64

    fun expand(pattern: String): List<String> {
        var forms = listOf("")
        var last = 0
        for (m in GROUP.findAll(pattern)) {
            val literal = pattern.substring(last, m.range.first)
            val choices = listOf("") + m.groupValues[1].split('/').map { it.trim() }.filter { it.isNotEmpty() }
            forms = forms.flatMap { f -> choices.map { f + literal + it } }.take(MAX_FORMS)
            last = m.range.last + 1
        }
        val tail = pattern.substring(last)
        return forms.map { (it + tail).replace(Regex("""\s+"""), " ").trim() }.filter { it.isNotEmpty() }.distinct()
    }
}
