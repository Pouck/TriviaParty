package com.example.triviaparty.kb

import kotlin.random.Random

/**
 * A question built from a relation. Either multiple choice ([options] has four entries and
 * [correctIndex] points at [answer]) or, when too few safe wrong answers exist, a written answer
 * ([options] empty). Nothing here touches the classic question bank.
 */
data class GeneratedQuestion(
    val id: String,
    val prompt: String,
    val answer: String,
    val acceptableAnswers: List<String>,
    val options: List<String>,
    val correctIndex: Int?,
    val direction: String,
    /** The relation this question comes from; null for identification questions (one per image). */
    val fact: KbFact?,
    /** The angle on the subject, e.g. "created_by/peintre → cible (image)"; lets a sampler vary angles. */
    val angle: String,
    val subjectIds: List<String>,
    val categoryIds: List<String>,
    /** Set when the question only makes sense with this image shown (the title is not in the prompt). */
    val imagePath: String? = null,
    /**
     * True when the prompt, an option or the answer contains the name of the work the question is
     * about. Such a question must never be played with that work's image revealed: it would be a
     * spoiler. Image questions are generated only when this is false.
     */
    val showsSubjectTitle: Boolean = false,
    /** Full form of the answer for the reveal (core name plus optional details); null when it is just [answer]. */
    val reveal: String? = null,
    /** How many of [requiredAnswers] the player must give; 1 for an ordinary question. */
    val answersNeeded: Int = 1,
    /** For a question asking for several things: the accepted spellings of each one. */
    val requiredAnswers: List<List<String>> = emptyList()
) {
    val isMultipleChoice: Boolean get() = options.isNotEmpty()
}

/**
 * Turns relation facts into French questions in both directions (via [Phraser]) and picks
 * distractors under these rules (see HANDOFF.md):
 *  - same type as the answer, preferring the same franchise ("series"), then the same specific
 *    category, then the same root category;
 *  - never an entity linked to the answer or to the entity being asked about by any relation,
 *    so a wrong option can never also be right;
 *  - never a question placeholder, never a duplicate or alias of the answer;
 *  - fewer than [choiceCount] - 1 candidates: fall back to a written-answer question.
 */
class QuestionGenerator(
    private val kb: KnowledgeBase,
    private val phraser: Phraser,
    private val choiceCount: Int = 4
) {
    private val byType: Map<String, List<KbEntity>> = kb.entities
        .filter { phraser.effectiveType(it) != PLACEHOLDER_TYPE }
        .groupBy { phraser.effectiveType(it) }

    private fun franchises(id: String): Set<String> =
        kb.factsBySubject[id].orEmpty().filter { it.predicate == "part_of_franchise" }.mapNotNull { it.targetId }.toSet()

    /** "predicate/role" of every fact this entity takes part in, e.g. "created_by/architecte". */
    private fun roleKeys(id: String): Set<String> =
        (kb.factsBySubject[id].orEmpty() + kb.relationsByTarget[id].orEmpty()).mapNotNull { roleKey(it) }.toSet()

    private fun roleKey(fact: KbFact): String? =
        fact.role?.takeIf { it.isNotBlank() }?.let { "${fact.predicate}/${it.lowercase()}" }

    /**
     * True when [other] stands in the same kind of relation as the answer: another creator of the
     * same kind of thing (a comic author for a character question, not a painter), another
     * franchise of the same kind of subject, and so on.
     */
    private fun playsSameRole(other: KbEntity, fact: KbFact, anchor: KbEntity, answerIsTarget: Boolean): Boolean {
        val anchorType = phraser.effectiveType(anchor)
        fun typeOf(id: String?) = id?.let { kb.entitiesById[it] }?.let(phraser::effectiveType)
        return if (answerIsTarget) {
            kb.relationsByTarget[other.id].orEmpty().any { it.predicate == fact.predicate && typeOf(it.subjectId) == anchorType }
        } else {
            kb.factsBySubject[other.id].orEmpty().any { it.predicate == fact.predicate && typeOf(it.targetId) == anchorType }
        }
    }

    private fun isRoot(categoryId: String) = kb.categoriesById[categoryId]?.parentId == null

    /** Higher is a better (harder) distractor. */
    private fun closeness(answer: KbEntity, other: KbEntity, fact: KbFact?, anchor: KbEntity): Int {
        var score = 0
        if (fact != null) {
            if (playsSameRole(other, fact, anchor, answerIsTarget = fact.targetId == answer.id)) score += 6
            roleKey(fact)?.let { if (it in roleKeys(other.id)) score += 2 }
        }
        if (franchises(answer.id).intersect(franchises(other.id)).isNotEmpty()) score += 4
        val shared = answer.categoryIds.intersect(other.categoryIds.toSet())
        if (shared.any { !isRoot(it) }) score += 2 else if (shared.isNotEmpty()) score += 1
        // Asked for a fresco, other frescoes are the believable wrong answers.
        if (!answer.kind.isNullOrBlank() && answer.kind == other.kind) score += 8
        return score
    }

    /** Wrong answers for [answer] when asking about [anchor]; fewer than needed means fall back. */
    fun distractors(answer: KbEntity, anchor: KbEntity, random: Random, fact: KbFact? = null): List<KbEntity> {
        val forbidden = HashSet<String>().apply {
            add(answer.id); add(anchor.id)
            addAll(kb.linkedEntityIds(answer.id)); addAll(kb.linkedEntityIds(anchor.id))
        }
        val taken = HashSet<String>().apply {
            add(normalize(plainName(answer))); answer.aliases.forEach { add(normalize(it)) }
            // Nor a namesake of anything linked: "Tintin" the series and "Tintin" the hero read the same.
            forbidden.mapNotNull { kb.entitiesById[it] }.forEach { add(normalize(plainName(it))) }
        }
        val pool = byType[phraser.effectiveType(answer)].orEmpty()
            .filter { it.id !in forbidden && normalize(plainName(it)) !in taken && !isPlaceholderName(it) }
            .shuffled(random)
            .sortedByDescending { closeness(answer, it, fact, anchor) }
        val picked = mutableListOf<KbEntity>()
        for (candidate in pool) {
            if (picked.size == choiceCount - 1) break
            if (picked.none { normalize(plainName(it)) == normalize(plainName(candidate)) }) picked += candidate
        }
        return picked
    }

    /** Every question one fact can give (one per direction), multiple choice where possible. */
    fun generate(fact: KbFact, random: Random = Random.Default): List<GeneratedQuestion> {
        val subject = kb.entitiesById[fact.subjectId] ?: return emptyList()
        val target = fact.targetId?.let { kb.entitiesById[it] } ?: return emptyList()
        if (isPlaceholderName(subject) || isPlaceholderName(target)) return emptyList()
        val image = kb.media.firstOrNull { it.subjectId == subject.id }?.path
        val imageVariant = if (image != null) phraser.imageQuestion(fact) else null
        return (phraser.questions(fact) + listOfNotNull(imageVariant)).mapNotNull { phrased ->
            val (answerEntity, anchor) = when (phrased.direction) {
                PhrasedQuestion.DIRECTION_TARGET, PhrasedQuestion.DIRECTION_TARGET_IMAGE -> target to subject
                PhrasedQuestion.DIRECTION_SUBJECT -> subject to target
                else -> return@mapNotNull null // dates and hand-written questions are not generated here
            }
            val shown = plainName(answerEntity)
            // A prompt that already contains the answer ("... la Pyramide du Soleil (Teotihuacan) ?") is dropped.
            if (containsName(phrased.question, listOf(shown, answerEntity.displayName))) return@mapNotNull null
            val acceptable = acceptedAnswers(answerEntity, shown, phrased.answer)
            val wrong = distractors(answerEntity, anchor, random, fact)
            val options: List<String>
            val index: Int?
            if (wrong.size == choiceCount - 1) {
                val all = (wrong.map { plainName(it) } + shown).shuffled(random)
                options = all
                index = all.indexOf(shown)
            } else {
                options = emptyList()
                index = null
            }
            val isImageQuestion = phrased.direction == PhrasedQuestion.DIRECTION_TARGET_IMAGE
            val titleShown = namesOf(subject).let { names ->
                (listOf(phrased.question, shown) + options).any { text -> mentionsAny(text, names) }
            }
            // An image question that would name the work in its prompt, options or answer is dropped.
            if (isImageQuestion && titleShown) return@mapNotNull null
            GeneratedQuestion(
                angle = "${fact.predicate}${fact.role?.let { "/$it" }.orEmpty()} ${phrased.direction}",
                id = "gen:${fact.predicate}:${fact.subjectId}:${fact.targetId}:${fact.role.orEmpty()}:${phrased.direction}",
                prompt = phrased.question, answer = shown, acceptableAnswers = acceptable,
                options = options, correctIndex = index, direction = phrased.direction, fact = fact,
                subjectIds = listOf(subject.id, target.id).distinct(),
                categoryIds = (subject.categoryIds + target.categoryIds).distinct(),
                imagePath = image.takeIf { isImageQuestion },
                showsSubjectTitle = titleShown,
                reveal = answerEntity.revealName?.takeIf { !it.equals(shown, ignoreCase = true) }
            )
        }
    }

    /**
     * "What is this?" with the entity's image shown and its name asked. The title is the answer
     * (and among the options), so only the prompt must not give it away.
     */
    fun identify(entity: KbEntity, random: Random = Random.Default): GeneratedQuestion? {
        val image = kb.media.firstOrNull { it.subjectId == entity.id }?.path ?: return null
        val prompt = phraser.identifyQuestion(entity) ?: return null
        if (isPlaceholderName(entity) || mentionsAny(prompt, namesOf(entity))) return null
        val shown = plainName(entity)
        val wrong = distractors(entity, entity, random)
        val all = if (wrong.size == choiceCount - 1) (wrong.map { plainName(it) } + shown).shuffled(random) else emptyList()
        return GeneratedQuestion(
            id = "gen:identify:${entity.id}", prompt = prompt, answer = shown,
            acceptableAnswers = acceptedAnswers(entity, shown, entity.displayName),
            options = all, correctIndex = if (all.isEmpty()) null else all.indexOf(shown),
            direction = PhrasedQuestion.DIRECTION_IDENTIFY, fact = null, angle = "identify",
            subjectIds = listOf(entity.id), categoryIds = entity.categoryIds, imagePath = image,
            showsSubjectTitle = true,
            reveal = entity.revealName?.takeIf { !it.equals(shown, ignoreCase = true) }
        )
    }

    /**
     * The whole pool of valid questions: every angle on every subject (relation asked in both
     * directions, each with the title shown and, where an image exists, with the image shown, plus
     * identification). Choosing among them, and keeping one subject's angles from giving each other
     * away, is the sampler's job, not the pool's.
     */
    fun generateAll(random: Random = Random.Default): List<GeneratedQuestion> =
        acceptEveryRightAnswer(kb.facts.filter { it.isRelation }.flatMap { generate(it, random) }) +
            kb.entities.mapNotNull { identify(it, random) }

    /**
     * Questions that ask the same thing about the same entity share their right answers (two
     * architects, many characters by one author): each accepts any of them. Where the answers are
     * the two or three co-creators or countries of one thing, a harder question asking for all of
     * them is added, and the easier form says that one is enough.
     */
    private fun acceptEveryRightAnswer(questions: List<GeneratedQuestion>): List<GeneratedQuestion> {
        fun reverse(q: GeneratedQuestion) = q.direction == PhrasedQuestion.DIRECTION_SUBJECT
        fun asked(q: GeneratedQuestion) = if (reverse(q)) q.fact!!.targetId!! else q.fact!!.subjectId
        fun answerId(q: GeneratedQuestion) = if (reverse(q)) q.fact!!.subjectId else q.fact!!.targetId!!
        return questions.groupBy { Triple(asked(it), it.prompt, it.imagePath) }.values.flatMap { group ->
            val answers = group.distinctBy(::answerId)
            if (answers.size < 2) return@flatMap group
            val any = answers.flatMap { it.acceptableAnswers }.distinct()
            val first = answers.first()
            val together = !reverse(first) && answers.size <= 3 && first.fact!!.predicate in ASKED_TOGETHER &&
                answers.map { phraser.effectiveType(kb.entitiesById.getValue(answerId(it))) }.distinct().size == 1
            if (!together) return@flatMap group.map { it.copy(acceptableAnswers = any) }
            group.map { it.copy(acceptableAnswers = any, prompt = "${it.prompt} (une réponse suffit)") } + first.copy(
                id = "${first.id}:all", angle = "${first.angle} (toutes)",
                prompt = "${first.prompt} (${answers.size} réponses)",
                answer = answers.joinToString(" et ") { it.answer }, acceptableAnswers = emptyList(),
                options = emptyList(), correctIndex = null, reveal = null,
                subjectIds = answers.flatMap { it.subjectIds }.distinct(),
                answersNeeded = answers.size, requiredAnswers = answers.map { it.acceptableAnswers }
            )
        }
    }

    /**
     * Name as shown in options and answers. A trailing disambiguation such as "(Botticelli)" on a
     * work or site is dropped: it looks unlike the other options and can give the answer away.
     * People keep theirs ("(attribué)" is information).
     */
    fun plainName(e: KbEntity): String {
        val name = e.displayName
        val french = if (phraser.effectiveType(e) in TITLED_TYPES) name.replace(SUFFIX, "").ifEmpty { name } else name
        // A work originally in another language is shown as "Original (Français)".
        val original = e.originalTitle?.takeIf { it.isNotBlank() && !it.equals(french, ignoreCase = true) }
        return if (original == null) french else "$original ($french)"
    }

    /**
     * What a player may type: the displayed form, the French title, the original title and the
     * stored label, with any disambiguation suffix removed, plus aliases.
     */
    private fun acceptedAnswers(e: KbEntity, shown: String, phrased: String): List<String> =
        (listOf(shown, phrased) + e.acceptedTitles + e.acceptedTitles.map { it.replace(SUFFIX, "").ifEmpty { it } } + e.aliases)
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** Every way the work is named (display name, plain title, label, aliases), lower-cased. */
    private fun namesOf(e: KbEntity): Set<String> =
        (e.acceptedTitles + plainName(e) + e.aliases).map { normalize(it) }.filter { it.length >= 3 }.toSet()

    private fun mentionsAny(text: String, names: Set<String>): Boolean {
        val t = normalize(text)
        return names.any { it in t }
    }

    /** True when one of [names] appears in [text] as whole words, ignoring accents, articles and hyphens. */
    private fun containsName(text: String, names: List<String>): Boolean {
        fun words(s: String) = " " + AnswerMatcher.key(s.replace(NOT_WORD, " ")) + " "
        val haystack = words(text)
        return names.any { words(it).let { w -> w.isNotBlank() && w in haystack } }
    }

    /** Entities literally named "Unknown" are data gaps, not answers. */
    private fun isPlaceholderName(e: KbEntity) = normalize(e.displayName) in setOf("unknown", "inconnu", "?")

    private fun normalize(text: String) = text.trim().lowercase()

    private companion object {
        const val PLACEHOLDER_TYPE = "question-anchor"
        val ASKED_TOGETHER = setOf("created_by", "located_in")
        val TITLED_TYPES = setOf("painting", "sculpture", "building-or-site", "museum", "landscape")
        val NOT_WORD = Regex("""[^\p{L}\p{N}'’]+""")
        val SUFFIX = Regex("""\s*\([^)]*\)\s*$""")
    }
}
