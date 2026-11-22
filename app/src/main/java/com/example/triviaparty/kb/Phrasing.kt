package com.example.triviaparty.kb

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Question templates, from assets/kb-seed/phrasing.json (see game-library/kb-seed/HANDOFF.md). */
@Serializable
data class PhrasingWhen(
    val subjectType: List<String>? = null,
    val targetType: List<String>? = null,
    val role: List<String>? = null
)

@Serializable
data class PhrasingRule(
    @SerialName("when") val conditions: PhrasingWhen = PhrasingWhen(),
    /** Template asking for the target, given the subject. */
    val target: String? = null,
    /** Template asking for the subject, given the target. */
    val subject: String? = null,
    /** Template for "which of these…" multiple-choice wording. */
    val choice: String? = null,
    val needsHuman: Boolean = false
)

@Serializable
data class PhrasingRules(
    val relations: Map<String, List<PhrasingRule>> = emptyMap(),
    val dated: Map<String, String> = emptyMap()
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): PhrasingRules = json.decodeFromString(serializer(), text)
    }
}

/** One generated question. [direction] is one of the DIRECTION_* constants. */
data class PhrasedQuestion(val direction: String, val question: String, val answer: String) {
    companion object {
        const val DIRECTION_TARGET = "→ cible"   // asks for the target, given the subject
        const val DIRECTION_SUBJECT = "→ sujet"  // asks for the subject, given the target
        const val DIRECTION_TARGET_IMAGE = "→ cible (image)" // title hidden, the image is shown instead
        const val DIRECTION_IDENTIFY = "identification (image)" // "what is this?", image shown, name asked
        const val DIRECTION_DATE = "année"
        const val DIRECTION_MANUAL = "—"          // needs a hand-written question
    }
}

/**
 * Kotlin port of game-library/kb-seed/tools/phrase.py. Behaviour must stay identical to the
 * reference: the golden test compares every generated question with the Python output.
 * Gender is avoided where it is unknown; the first rule whose conditions match wins.
 */
class Phraser(private val rules: PhrasingRules, private val entity: (String) -> KbEntity?) {

    fun questions(fact: KbFact): List<PhrasedQuestion> {
        val subject = entity(fact.subjectId) ?: return emptyList()
        if (fact.year != null) return dated(fact, subject)
        val targetId = fact.targetId ?: return emptyList()
        val target = entity(targetId) ?: return emptyList()
        val ruleList = rules.relations[fact.predicate] ?: return emptyList()
        val rule = pick(ruleList, subject, target, fact.role, fact.predicate in EFFECTIVE_TYPE_PREDICATES)
            ?: return emptyList()
        if (rule.needsHuman) {
            return listOf(PhrasedQuestion(PhrasedQuestion.DIRECTION_MANUAL, "(à formuler à la main)",
                "${label(subject)} — ${label(target)}"))
        }
        val out = mutableListOf<PhrasedQuestion>()
        if (!subject.ambiguousTitle) {
            out += PhrasedQuestion(PhrasedQuestion.DIRECTION_TARGET,
                capitalize(format(rule.target.orEmpty(), subject, target, fact.role)), label(target))
        }
        out += PhrasedQuestion(PhrasedQuestion.DIRECTION_SUBJECT,
            capitalize(format(rule.subject.orEmpty(), subject, target, fact.role)), label(subject))
        return out
    }

    /** "ce tableau", "cette sculpture"...: how a question refers to an entity whose image is shown. */
    private fun demonstrative(e: KbEntity): Pair<String, String>? = when (effectiveType(e)) {
        "painting" -> "ce" to "tableau"
        "sculpture" -> "cette" to "œuvre"
        "building-or-site", "museum" -> "cet" to "édifice"
        "landscape", "place" -> "ce" to "lieu"
        "fictional-character" -> "ce" to "personnage"
        "animal" -> "cet" to "animal"
        "person", "political-figure" -> "cette" to "personne"
        else -> null
    }

    /**
     * The same relation question asked about an entity whose image is revealed instead of its
     * name: "Qui a peint ce tableau ?", "Quel est le style de cette sculpture ?". Works for any
     * rule that refers to the subject with {s} or {de_s} (and any noun before it, "le personnage
     * {s}" becoming "ce personnage"); null when the wording cannot be derived safely.
     */
    fun imageQuestion(fact: KbFact): PhrasedQuestion? {
        val subject = entity(fact.subjectId) ?: return null
        val target = fact.targetId?.let(entity) ?: return null
        val rule = pick(rules.relations[fact.predicate] ?: return null, subject, target, fact.role,
            fact.predicate in EFFECTIVE_TYPE_PREDICATES) ?: return null
        var template = rule.target?.takeIf { !rule.needsHuman } ?: return null
        val (article, noun) = demonstrative(subject) ?: return null
        template = NOUN_BEFORE_SUBJECT.replace(template) { m ->
            val gender = if (m.groupValues[1] == "la") "cette" else "ce"
            "$gender ${m.groupValues[2]}"
        }
        template = template.replace("{de_s}", "de $article $noun").replace("{s}", "$article $noun")
        if (PLACEHOLDER.containsMatchIn(template.replace(Regex("""\{(t|de_t|loc_t|role|role_art|role_def)\}"""), ""))) return null
        return PhrasedQuestion(PhrasedQuestion.DIRECTION_TARGET_IMAGE,
            capitalize(format(template, null, target, fact.role)), label(target))
    }

    /** "What is this work called?" for an entity shown by its image; null for types without wording. */
    fun identifyQuestion(entity: KbEntity): String? = when (effectiveType(entity)) {
        "painting" -> "Quel est le titre de ce tableau ?"
        "sculpture" -> "Quel est le titre de cette sculpture ?"
        "building-or-site", "museum", "landscape", "place" -> "Quel est ce lieu ?"
        "fictional-character" -> "Quel est ce personnage ?"
        "animal" -> "Quel est cet animal ?"
        "person", "political-figure" -> "Qui est cette personne ?"
        else -> null
    }

    private fun dated(fact: KbFact, subject: KbEntity): List<PhrasedQuestion> {
        val template = rules.dated[fact.predicate]?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val year = fact.year ?: return emptyList()
        val text = (if (year < 0) "${-year} av. J.-C." else year.toString()) +
            (fact.yearEnd?.takeIf { it != 0 }?.let { "–$it" } ?: "")
        return listOf(PhrasedQuestion(PhrasedQuestion.DIRECTION_DATE, capitalize(format(template, subject, null, null)), text))
    }

    private fun pick(list: List<PhrasingRule>, s: KbEntity, t: KbEntity?, role: String?, effective: Boolean): PhrasingRule? {
        for (rule in list) {
            val w = rule.conditions
            if (w.subjectType != null && s.type !in w.subjectType) continue
            if (w.targetType != null) {
                if (t == null) continue
                val targetType = if (effective) effectiveType(t) else t.type
                if (targetType !in w.targetType) continue
            }
            if (w.role != null && cleanRole(role) !in w.role) continue
            return rule
        }
        return null
    }

    private fun label(e: KbEntity): String = e.labelFr?.takeIf { it.isNotEmpty() } ?: e.label

    private fun format(template: String, s: KbEntity?, t: KbEntity?, role: String?): String {
        val r = cleanRole(role).ifEmpty { "dirigeant" }
        val roleDef = (if (r[0] in "aeiouéèêh") "l’" else if (r in FEMININE_ROLES) "la " else "le ") + r
        val art = ROLE_ARTICLE[r] ?: "le"
        val roleArt = art + (if (art != "l’") " " else "") + r
        val values = mapOf(
            "s" to (s?.let(::nounPhrase) ?: ""), "t" to (t?.let(::nounPhrase) ?: ""),
            "de_s" to (s?.let(::de) ?: ""), "de_t" to (t?.let(::de) ?: ""),
            "loc_s" to (s?.let(::loc) ?: ""), "loc_t" to (t?.let(::loc) ?: ""),
            "role" to r, "role_art" to roleArt, "role_def" to roleDef,
            "s_bare" to (s?.let(::bare) ?: "")
        )
        return PLACEHOLDER.replace(template) { values[it.groupValues[1]] ?: it.value }
    }

    // ---- French noun-phrase helpers -------------------------------------------------------

    /** Entity type, with generic question anchors resolved from their category. */
    fun effectiveType(e: KbEntity): String {
        if (e.type != "question-anchor") return e.type
        val c = e.categoryIds.joinToString(" ")
        return when {
            "arts.architecture" in c -> "building-or-site"
            "arts.painting" in c -> "painting"
            "arts.sculpture" in c -> "sculpture"
            else -> e.type
        }
    }

    private fun isWork(e: KbEntity) = effectiveType(e) in WORKS

    /**
     * A work named in a question: « Titre » in French, or « Original » (Titre français) when the
     * work has an original title in another language that differs from the French one.
     */
    private fun workTitle(e: KbEntity): String {
        val french = label(e)
        val original = e.originalTitle?.takeIf { it.isNotBlank() && !it.equals(french, ignoreCase = true) }
        return if (original == null) "« $french »" else "« $original » ($french)"
    }

    private fun defaultArticle(e: KbEntity, name: String): String {
        val t = e.type
        if (t == "organization" || t == "fictional-group") return if (name[0] in "AEIOUÉ") "l’" else "le"
        if (t != "building-or-site" && t != "museum" && t != "landscape") return ""
        val w = name.trim().split(WHITESPACE).first()
        if (w in FEMININE_SITE_WORDS) return "la"
        if (w[0] in "AEIOUÉÎ") return "l’"
        if (w in NO_ARTICLE_SITES) return ""
        return "le"
    }

    /** (article, name without article). */
    private fun parts(e: KbEntity): Pair<String, String> {
        val name = label(e)
        val m = LEADING_ARTICLE.find(name)
        val bare = if (m != null) name.substring(m.range.last + 1) else name
        val article = e.article
            ?: if (m != null) m.groupValues[1].trim().lowercase().replace("'", "’") else defaultArticle(e, name)
        return article to bare
    }

    private fun styleBare(e: KbEntity, bare: String): String =
        if (e.type == "style" && bare != "Renaissance") bare.substring(0, 1).lowercase() + bare.substring(1) else bare

    private fun nounPhrase(e: KbEntity): String {
        if (isWork(e)) return workTitle(e)
        val (a, rawBare) = parts(e)
        val b = styleBare(e, rawBare)
        return if (a.isEmpty()) b else if (a == "l’") a + b else "$a $b"
    }

    private fun bare(e: KbEntity): String = if (isWork(e)) workTitle(e) else parts(e).second

    private fun de(e: KbEntity): String {
        if (isWork(e)) return "de " + workTitle(e)
        val (a, rawBare) = parts(e)
        val b = styleBare(e, rawBare)
        return when (a) {
            "le" -> "du $b"
            "les" -> "des $b"
            "la" -> "de la $b"
            "l’" -> "de l’$b"
            else -> if (b[0] in VOWELS) "d’$b" else "de $b"
        }
    }

    private fun loc(e: KbEntity): String {
        val (a, b) = parts(e)
        val t = e.type
        if (b.startsWith("Île")) return "à l’$b"
        if (b.startsWith("État")) return "dans l’$b"
        if (t == "country" || t == "province" || t == "region") {
            if (b == "Israël") return "en Israël"
            return when (a) { "la", "l’" -> "en $b"; "le" -> "au $b"; "les" -> "aux $b"; else -> "à $b" }
        }
        if (t == "city") {
            return when (a) { "le" -> "au $b"; "les" -> "aux $b"; "la" -> "à La $b"; "l’" -> "à l’$b"; else -> "à $b" }
        }
        return when (a) { "le" -> "au $b"; "les" -> "aux $b"; "la" -> "à la $b"; "l’" -> "à l’$b"; else -> "à $b" }
    }

    private fun cleanRole(role: String?): String = PARENTHESES.replace(role.orEmpty(), "").trim().lowercase()

    private fun capitalize(x: String): String = if (x.isEmpty()) x else x.substring(0, 1).uppercase() + x.substring(1)

    private companion object {
        val WORKS = setOf("painting", "sculpture", "book", "song", "document", "speech", "comic-album", "film")
        /** Predicates whose target type is judged by the effective (anchor-resolved) type. */
        val EFFECTIVE_TYPE_PREDICATES = setOf(
            "created_by", "located_in", "housed_in", "in_style", "depicts", "commissioned_by",
            "built_for", "made_for", "built_under", "inaugurated_by", "residence_of"
        )
        val LEADING_ARTICLE = Regex("""^(Les\s+|Le\s+|La\s+|L’|L')""")
        val WHITESPACE = Regex("""\s+""")
        val PARENTHESES = Regex("""\s*\(.*?\)""")
        val PLACEHOLDER = Regex("""\{(\w+)\}""")
        val NOUN_BEFORE_SUBJECT = Regex("""\b(le|la)\s+(\p{L}+)\s+\{s\}""")
        const val VOWELS = "AEIOUÉÈÊÀÂÎÔÛHaeiouéèêàâîôû"
        val FEMININE_ROLES = setOf("chatte parlante", "navigatrice")
        val ROLE_ARTICLE = mapOf(
            "cuisinier" to "le", "médecin" to "le", "archéologue" to "l’", "musicien" to "le",
            "capitaine" to "le", "timonier" to "le", "épéiste" to "l’", "charpentier naval" to "le",
            "tireur d’élite" to "le", "navigatrice" to "la"
        )
        val FEMININE_SITE_WORDS = setOf(
            "Tour", "Cathédrale", "Basilique", "Église", "Mosquée", "Galerie", "Place", "Statue",
            "Abbaye", "Pyramide", "Muraille", "Porte", "Chapelle", "Sagrada", "Cité"
        )
        val NO_ARTICLE_SITES = setOf("Pétra", "Borobudur", "Delphes", "Carcassonne", "Chenonceau", "Chambord", "Versailles", "Angkor")
    }
}
