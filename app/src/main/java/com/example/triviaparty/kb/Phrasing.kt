package com.example.triviaparty.kb

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Question templates, from assets/kb-seed/phrasing.json (see game-library/kb-seed/HANDOFF.md). */
@Serializable
data class PhrasingWhen(
    val subjectType: List<String>? = null,
    val targetType: List<String>? = null,
    val role: List<String>? = null,
    /** "f" or "m": the word follows the gender of the people in the relation ("conjoint", "conjointe"). */
    val subjectGender: List<String>? = null,
    val targetGender: List<String>? = null,
    /** True: only for a subject with its own [KbEntity.kind] (a fresco, a print). */
    val ownKind: Boolean? = null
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
    /**
     * "Which of these is not …" wording, for a thing with several known answers. [oddSubject]: the
     * options are subjects and the asked thing is the target ({t}, {loc_t}); [oddTarget]: the options
     * are targets and the asked thing is the subject ({s}). Lab extension: the Python reference ignores it.
     */
    val oddSubject: String? = null,
    val oddTarget: String? = null,
    /** True: the plain questions of this relation are never asked (the list of known answers is not complete); only the odd-one-out form. */
    val oddOnly: Boolean = false,
    /** The relation as a plain statement, for "true or false" ("{t} a peint {s}."). Lab extension. */
    val statement: String? = null,
    val needsHuman: Boolean = false
)

@Serializable
data class PhrasingRules(
    val relations: Map<String, List<PhrasingRule>> = emptyMap(),
    /**
     * First-person "Qui suis-je ?" clues per relation: [PhrasingRule.target] is a clue whose answer is
     * the target ("On me doit {s}."), [PhrasingRule.subject] one whose answer is the subject.
     * Lab extension: the Python reference ignores it.
     */
    val riddles: Map<String, List<PhrasingRule>> = emptyMap(),
    val dated: Map<String, String> = emptyMap(),
    /** Entity type -> the word every question puts before a work's title ("un tableau"). */
    val kinds: Map<String, String> = emptyMap(),
    /** Entity type -> the word used only when something else has the same name ("une planète"). */
    val sharedKinds: Map<String, String> = emptyMap()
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
        const val DIRECTION_DEFINITION = "définition" // a written clue, the thing's name asked
        const val DIRECTION_TITLES = "titres (intrus)"
        const val DIRECTION_RIDDLE = "qui suis-je" // several clues, hardest first
        const val DIRECTION_TERM = "période"
        const val DIRECTION_PUZZLE = "puzzle"
        const val DIRECTION_MAP = "carte" // a question about a map: a region, a letter, a neighbour, clues
        const val DIRECTION_IDENTIFY = "identification (image)" // "what is this?", image shown, name asked
        const val DIRECTION_TRUE_FALSE = "vrai-faux" // a question with a proposed answer: true or false
        const val DIRECTION_ORDER = "classement" // four things to put in order
        const val DIRECTION_DATE = "année"
        const val DIRECTION_MANUAL = "—"          // needs a hand-written question
    }
}

/**
 * Kotlin port of game-library/kb-seed/tools/phrase.py. Behaviour must stay identical to the
 * reference: the golden test compares every generated question with the Python output.
 * Gender is avoided where it is unknown; the first rule whose conditions match wins.
 */
class Phraser(
    private val rules: PhrasingRules,
    /** [KnowledgeBase.sharesName]; without it, only works say what they are. */
    private val sharesName: (KbEntity) -> Boolean = { false },
    private val entity: (String) -> KbEntity?
) {
    /** Gender of an entity ("f" or "m"), when the data knows it; the reference Python never does. */
    var gender: (String) -> String? = { null }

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

    /** True when the fact's relation is asked only as "which of these is not …". */
    fun oddOnly(fact: KbFact): Boolean {
        val subject = entity(fact.subjectId) ?: return false
        val target = fact.targetId?.let(entity) ?: return false
        val rule = pick(rules.relations[fact.predicate] ?: return false, subject, target, fact.role,
            fact.predicate in EFFECTIVE_TYPE_PREDICATES) ?: return false
        return rule.oddOnly
    }

    /** The "which of these is not …" wording for the fact's relation; null when its rule has none. */
    fun oddQuestion(fact: KbFact, askedIsTarget: Boolean): String? {
        val subject = entity(fact.subjectId) ?: return null
        val target = fact.targetId?.let(entity) ?: return null
        val rule = pick(rules.relations[fact.predicate] ?: return null, subject, target, fact.role,
            fact.predicate in EFFECTIVE_TYPE_PREDICATES) ?: return null
        val template = (if (askedIsTarget) rule.oddSubject else rule.oddTarget)?.takeIf { it.isNotBlank() } ?: return null
        return capitalize(format(template, subject, target, fact.role))
    }

    /**
     * The fact as a statement for "true or false". The wording is chosen from the real fact; [subject] or
     * [target] may be replaced by another entity to make the statement false. Null when the relation has none.
     */
    fun statement(fact: KbFact, subject: KbEntity? = null, target: KbEntity? = null): String? {
        val realSubject = entity(fact.subjectId) ?: return null
        val realTarget = fact.targetId?.let(entity) ?: return null
        val rule = pick(rules.relations[fact.predicate] ?: return null, realSubject, realTarget, fact.role,
            fact.predicate in EFFECTIVE_TYPE_PREDICATES) ?: return null
        if (rule.needsHuman || rule.oddOnly) return null
        val template = rule.statement?.takeIf { it.isNotBlank() } ?: return null
        return capitalize(format(template, subject ?: realSubject, target ?: realTarget, fact.role))
    }

    /** The "Qui suis-je ?" clue a relation gives about its target or its subject; null when there is none. */
    fun riddleClue(fact: KbFact, answerIsTarget: Boolean, variant: Int = 0): String? {
        val subject = entity(fact.subjectId) ?: return null
        val target = fact.targetId?.let(entity) ?: return null
        val rule = pick(rules.riddles[fact.predicate] ?: return null, subject, target, fact.role,
            fact.predicate in EFFECTIVE_TYPE_PREDICATES) ?: return null
        val written = (if (answerIsTarget) rule.target else rule.subject)?.takeIf { it.isNotBlank() } ?: return null
        // Several ways to say it, separated by "||": successive clues of one kind do not repeat each other.
        val ways = written.split("||")
        val template = ways[variant % ways.size]
        return capitalize(format(template, subject, target, fact.role))
    }

    /** How a question names [e]: its kind where needed, then its title or name. */
    fun named(e: KbEntity): String = nounPhrase(e, withKind = true)

    /** "de X", "d’X", "du X": how something belongs to [e]. */
    fun of(e: KbEntity): String = de(e, withKind = false)

    /** The kind word a question puts before the name of [e], e.g. "une fresque"; null for none. */
    private fun kindOf(e: KbEntity): String? {
        val kind = when {
            isWork(e) -> e.kind ?: rules.kinds[effectiveType(e)]
            sharesName(e) -> e.kind ?: rules.sharedKinds[effectiveType(e)]
            else -> null
        }?.takeIf { it.isNotBlank() } ?: return null
        // "La Statue de la Liberté" already says it is a statue.
        val noun = kind.substringAfter(' ').substringBefore(' ')
        val titled = Regex("""(?<!\p{L})${Regex.escape(noun)}(?!\p{L})""", RegexOption.IGNORE_CASE)
        return kind.takeUnless { titled.containsMatchIn(label(e)) }
    }

    /** "la fresque « La Cène »", "l’estampe « … »", "la ville de Paris": (article, noun and name). */
    private fun withKindWord(kind: String, name: String): Pair<String, String> {
        val noun = kind.substringAfter(' ')
        val article = if (noun[0] in VOWELS) "l’" else if (kind.startsWith("une ")) "la" else "le"
        val joined = if (noun.endsWith(" de") && name[0] in VOWELS) noun.dropLast(1) + "’" + name else "$noun $name"
        return article to joined
    }

    private fun join(article: String, rest: String) = if (article == "l’") article + rest else "$article $rest"

    /** "ce tableau", "cette sculpture"...: how a question refers to an entity whose image is shown. */
    private fun demonstrative(e: KbEntity): Pair<String, String>? = ownDemonstrative(e) ?: when (effectiveType(e)) {
        "painting" -> "ce" to "tableau"
        "sculpture" -> "cette" to "œuvre"
        "building-or-site", "museum" -> "cet" to "édifice"
        "landscape", "place" -> "ce" to "lieu"
        "fictional-character" -> "ce" to "personnage"
        "animal" -> "cet" to "animal"
        "person", "political-figure" -> "cette" to "personne"
        else -> null
    }

    private fun ownDemonstrative(e: KbEntity): Pair<String, String>? {
        val kind = e.kind?.takeIf { it.isNotBlank() && isWork(e) } ?: return null
        val noun = kind.substringAfter(' ')
        return (if (kind.startsWith("une ")) "cette" else if (noun[0] in VOWELS) "cet" else "ce") to noun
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
    fun identifyQuestion(entity: KbEntity): String? =
        ownDemonstrative(entity)?.let { (article, noun) -> "Quel est le titre de $article $noun ?" } ?: when (effectiveType(entity)) {
        "painting" -> "Quel est le titre de ce tableau ?"
        "sculpture" -> "Quel est le titre de cette sculpture ?"
        "building-or-site", "museum", "landscape", "place" -> "Quel est ce lieu ?"
        "fictional-character" -> "Quel est ce personnage ?"
        "animal" -> "Quel est cet animal ?"
        "city" -> "Quelle est cette ville ?"
        "country" -> "Quel est ce pays ?"
        "natural-phenomenon" -> "Quel est ce phénomène ?"
        "fictional-character-pair" -> "Qui sont ces personnages ?"
        "musical-instrument" -> "Quel est cet instrument ?"
        "dish" -> "Quel est ce plat ou cet aliment ?"
        "person", "political-figure" -> "Qui est cette personne ?"
        else -> null
    }

    /** Plural name of what a picture of this type shows, usable as a visible category ("Animaux"). */
    fun typeHint(type: String): String? = when (type) {
        "painting" -> "Tableaux célèbres"
        "sculpture" -> "Sculptures"
        "building-or-site", "museum" -> "Monuments et édifices"
        "landscape", "place" -> "Paysages et sites célèbres"
        "city" -> "Villes du monde"
        "animal" -> "Animaux"
        "natural-phenomenon" -> "Phénomènes naturels"
        "political-figure" -> "Personnalités politiques"
        "person" -> "Personnalités"
        "musical-instrument" -> "Instruments de musique"
        "dish" -> "Plats et aliments"
        "fictional-character" -> "Personnages de fiction"
        "fictional-character-pair" -> "Duos de personnages"
        else -> null
    }

    private fun dated(fact: KbFact, subject: KbEntity): List<PhrasedQuestion> {
        // "event.date@law" etc. word it for things that do not "take place" (a law, a text, a policy).
        val template = (rules.dated["${fact.predicate}@${subject.type}"] ?: rules.dated[fact.predicate])?.takeIf { it.isNotEmpty() } ?: return emptyList()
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
            if (w.subjectGender != null && gender(s.id) !in w.subjectGender) continue
            if (w.targetGender != null && (t == null || gender(t.id) !in w.targetGender)) continue
            if (w.ownKind == true && s.kind.isNullOrBlank()) continue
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
        val quel = s?.kind?.takeIf { it.isNotBlank() }
            ?.let { (if (it.startsWith("une ")) "Quelle " else "Quel ") + it.substringAfter(' ') }
        val values = mapOf(
            "loc_s" to (s?.let(::loc) ?: ""), "loc_t" to (t?.let(::loc) ?: ""),
            "role" to r, "role_art" to roleArt, "role_def" to roleDef,
            "s_bare" to (s?.let(::bare) ?: ""), "quel_s" to quel.orEmpty()
        )
        return PLACEHOLDER.replace(template) { m ->
            // "le personnage {s}" already says what it is ("l’auteur {de_s}" does not).
            val withKind = !NOUN_JUST_BEFORE.containsMatchIn(template.substring(0, m.range.first))
            when (val name = m.groupValues[1]) {
                "s" -> s?.let { nounPhrase(it, withKind) }.orEmpty()
                "t" -> t?.let { nounPhrase(it, withKind) }.orEmpty()
                "de_s" -> s?.let { de(it, withKind = true) }.orEmpty()
                "de_t" -> t?.let { de(it, withKind = true) }.orEmpty()
                "a_s" -> s?.let(::to).orEmpty()
                "a_t" -> t?.let(::to).orEmpty()
                else -> values[name] ?: m.value
            }
        }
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
        if ((e.type == "style" && bare != "Renaissance") || e.type == "genre" || e.type == "animal") bare.substring(0, 1).lowercase() + bare.substring(1) else bare

    private fun nounPhrase(e: KbEntity, withKind: Boolean): String {
        val kind = if (withKind) kindOf(e) else null
        if (kind != null) {
            val (a, rest) = withKindWord(kind, if (isWork(e)) workTitle(e) else label(e))
            return join(a, rest)
        }
        if (isWork(e)) return workTitle(e)
        if (namedWithArticle(e)) return label(e)
        val (a, rawBare) = parts(e)
        val b = styleBare(e, rawBare)
        return if (a.isEmpty()) b else join(a, b)
    }

    /** "Le Havre", "La Haye": a city whose name starts with an article. */
    private fun namedWithArticle(e: KbEntity) = e.type == "city" && LEADING_ARTICLE.containsMatchIn(label(e))

    private fun bare(e: KbEntity): String = if (isWork(e)) workTitle(e) else parts(e).second

    private fun de(e: KbEntity, withKind: Boolean): String {
        val kind = if (withKind) kindOf(e) else null
        if (kind == null && isWork(e)) return "de " + workTitle(e)
        val (a, b) = if (kind != null) withKindWord(kind, if (isWork(e)) workTitle(e) else label(e))
        else parts(e).let { (article, rawBare) -> article to styleBare(e, rawBare) }
        return when (a) {
            "le" -> "du $b"
            "les" -> "des $b"
            "la" -> if (namedWithArticle(e)) "de La $b" else "de la $b"
            "l’" -> "de l’$b"
            else -> if (b[0] in VOWELS) "d’$b" else "de $b"
        }
    }

    /** "à" before a name, contracted: "au Bernin", "à la Sorbonne", "à Washington". */
    private fun to(e: KbEntity): String {
        val (a, b) = parts(e)
        return when (a) { "le" -> "au $b"; "les" -> "aux $b"; "la" -> if (namedWithArticle(e)) "à La $b" else "à la $b"; "l’" -> "à l’$b"; else -> "à $b" }
    }

    private fun loc(e: KbEntity): String {
        val (a, b) = parts(e)
        val t = e.type
        if (b.startsWith("Île")) return "à l’$b"
        if (b.startsWith("État ")) return "dans l’$b"
        if (t == "continent") return "en $b"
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
        val WORKS = setOf("painting", "sculpture", "book", "song", "document", "speech", "comic-album", "film", "musical-work", "musical", "video-game", "album")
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
        val NOUN_JUST_BEFORE = Regex("""(?<!\p{L})(?:le |la |l’)\p{L}+ $""")
        const val VOWELS = "AEIOUÉÈÊÀÂÎÔÛHaeiouéèêàâîôûœŒ"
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
