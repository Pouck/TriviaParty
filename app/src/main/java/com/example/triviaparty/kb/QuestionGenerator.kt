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
    val requiredAnswers: List<List<String>> = emptyList(),
    /** For "Qui suis-je ?": the clues, hardest first, to show or reveal one by one. */
    val clues: List<String> = emptyList(),
    /** For a picture uncovered step by step in a round: the category shown with it, as its only clue. */
    val pictureHint: String? = null,
    /** For a question about a map: which map, which regions to colour, which letters to show. */
    val map: MapPrompt? = null,
    /** True when showing this picture whole makes the question trivial: ask it uncovered or not at all. */
    val revealOnly: Boolean = false,
    /** 1 easy, 2 medium, 3 hard (a heuristic, see [QuestionGenerator.difficultyOf]); 0 when not rated. */
    val difficulty: Int = 0,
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
    init { phraser.gender = { id -> kb.traitsById[id]?.gender } }

    private val byType: Map<String, List<KbEntity>> = kb.entities
        .filter { phraser.effectiveType(it) != PLACEHOLDER_TYPE }
        .groupBy { phraser.effectiveType(it) }

    private val termCountries: Set<String> = kb.terms.map { it.country }.toSet()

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

    /** What a work, building or event dates from, for the ones that have no birth year of their own. */
    private val datedYear: Map<String, Int> by lazy {
        kb.facts.filter { it.isDated && !it.predicate.startsWith("person.") }.groupBy { it.subjectId }.mapValues { (_, f) -> f.minOf { it.year!! } }
    }

    /** A year to say how close two things are in time: a person's birth, else when it was made, built or took place. */
    private fun eraOf(id: String): Int? = kb.traitsById[id]?.year ?: datedYear[id]

    private fun isRoot(categoryId: String) = kb.categoriesById[categoryId]?.parentId == null

    /** Higher is a better (harder) distractor. */
    private fun closeness(answer: KbEntity, other: KbEntity, fact: KbFact?, anchor: KbEntity): Int {
        var score = 0
        if (fact != null) {
            if (playsSameRole(other, fact, anchor, answerIsTarget = fact.targetId == answer.id)) score += 6
            roleKey(fact)?.let { if (it in roleKeys(other.id)) score += 2 }
        }
        if (franchises(answer.id).intersect(franchises(other.id)).isNotEmpty()) score += 4
        // A composer among composers, a Roman god among Roman gods.
        if (kb.circleOf(answer.id)?.let { it == kb.circleOf(other.id) } == true) score += 12
        val shared = answer.categoryIds.intersect(other.categoryIds.toSet())
        if (shared.any { !isRoot(it) }) score += 2 else if (shared.isNotEmpty()) score += 1
        // Asked for a fresco, other frescoes are the believable wrong answers.
        if (!answer.kind.isNullOrBlank() && answer.kind == other.kind) score += 8
        // The same period, the same country: a king among kings of his time, a city among cities of her country.
        val a = kb.traitsById[answer.id]
        val ya = eraOf(answer.id); val yo = eraOf(other.id)
        if (ya != null && yo != null) score -= minOf(Math.abs(ya - yo) / 25, 40)
        if (a?.country != null && a.country == kb.traitsById[other.id]?.country) score += 5
        return score
    }

    /**
     * Can [other] stand in for [answer] without being obviously wrong? A queen is not offered among kings,
     * a Greek monster among heroes; a river is on the same continent, singular goes with singular and a title
     * in French with titles in French. [level] 0 asks for all of it, 1 gives up the continent, 2 the number
     * and the language; gender and role are never given up.
     */
    private fun compatible(answer: KbEntity, other: KbEntity, level: Int): Boolean {
        val a = kb.traitsById[answer.id]; val o = kb.traitsById[other.id]
        if (a?.gender != null && a.gender != o?.gender) return false
        if (level < 2 && a?.role != null && a.role != o?.role) return false
        if (level < 1 && a?.region != null && a.region != o?.region && phraser.effectiveType(answer) in PLACE_TYPES) return false
        // A Roman amphitheatre is not offered among buildings of 1889, nor Louis XIV beside Obama.
        if (level < 2) {
            val ya = eraOf(answer.id); val yo = eraOf(other.id)
            if (ya != null && yo != null && Math.abs(ya - yo) > MAX_ERA_GAP) return false
        }
        if (level < 2) {
            if (phraser.effectiveType(answer) in PLURAL_PRONE && isPlural(answer) != isPlural(other)) return false
            if (answer.originalLanguage != other.originalLanguage && (answer.originalLanguage == null || other.originalLanguage == null)) return false
        }
        return true
    }

    private fun isPlural(e: KbEntity): Boolean {
        val name = plainName(e)
        if (e.article == "les" || name.startsWith("Les ") || name.startsWith("Des ")) return true
        val type = phraser.effectiveType(e)
        val first = name.substringBefore(' ').lowercase()
        return type in PLURAL_PRONE && first.length >= 5 && (first.endsWith("s") || first.endsWith("x")) && first !in SINGULAR_S
    }

    /** Wrong answers for [answer] when asking about [anchor]; fewer than needed means fall back. */
    fun distractors(answer: KbEntity, anchor: KbEntity, random: Random, fact: KbFact? = null, limit: Int = choiceCount - 1): List<KbEntity> {
        val forbidden = HashSet<String>().apply {
            add(answer.id); add(anchor.id)
            addAll(kb.linkedEntityIds(answer.id)); addAll(kb.linkedEntityIds(anchor.id))
        }
        val taken = HashSet<String>().apply {
            add(normalize(plainName(answer))); answer.aliases.forEach { add(normalize(it)) }
            // Nor a namesake of anything linked: "Tintin" the series and "Tintin" the hero read the same.
            forbidden.mapNotNull { kb.entitiesById[it] }.forEach { add(normalize(plainName(it))) }
        }
        // "Which object belongs to Athena?": an object known to belong to someone else gives itself away.
        val owned = if (fact?.predicate == "belongs_to" && fact.targetId == anchor.id) kb.facts.filter { it.predicate == "belongs_to" }.map { it.subjectId }.toSet() else emptySet()
        // Members of the answer's circle count whatever their type: "Caton le Jeune" among Romans, typed or not.
        val circleMates = kb.circleOf(answer.id)?.let { c -> kb.circleMembers(c) }.orEmpty()
            .mapNotNull { kb.entitiesById[it] }.filter { sameKind(answer, it) }
        // "Which character is from DC?": a character with no franchise recorded might be from DC too (Green Lantern,
        // Clark Kent), so only characters known to belong to another franchise are offered. Absence is no proof.
        val closedWorld = fact?.predicate == "part_of_franchise" && fact.subjectId == answer.id
        val pool = (byType[phraser.effectiveType(answer)].orEmpty() + circleMates).distinct()
            .filter { it.id !in forbidden && it.id !in owned && normalize(plainName(it)) !in taken && !isPlaceholderName(it) }
            .filter { !closedWorld || franchises(it.id).let { f -> f.isNotEmpty() && fact!!.targetId !in f } }
            .shuffled(random)
            .sortedByDescending { closeness(answer, it, fact, anchor) }
        var picked = emptyList<KbEntity>()
        // The strictest similarity that still gives enough believable wrong answers.
        for (level in 0..2) {
            picked = pick(pool.filter { compatible(answer, it, level) }, limit)
            if (picked.size == limit) break
        }
        return picked
    }

    /** Two people, or two things of one type: what a circle may mix. */
    private fun sameKind(a: KbEntity, b: KbEntity): Boolean =
        phraser.effectiveType(a) == phraser.effectiveType(b) ||
            (kb.traitsById[a.id]?.gender != null && kb.traitsById[b.id]?.gender != null)

    private fun pick(pool: List<KbEntity>, limit: Int): List<KbEntity> {
        val picked = mutableListOf<KbEntity>()
        for (candidate in pool) {
            if (picked.size == limit) break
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
            // "Who led this country?" has many right answers there; [term] asks about a period instead.
            if (fact.predicate == "leader_of" && phrased.direction == PhrasedQuestion.DIRECTION_SUBJECT &&
                fact.targetId in termCountries) return@mapNotNull null
            // "Who is a parent of Son Gohan?" has two right answers and "a child of Oedipus" several: no single answer, no question.
            if (fact.predicate == "parent_of") {
                val sameAsked = kb.facts.count { it.predicate == "parent_of" && (if (answerEntity.id == fact.subjectId) it.targetId == fact.targetId else it.subjectId == fact.subjectId) }
                if (sameAsked > 1) return@mapNotNull null
            }
            val shown = plainName(answerEntity)
            // A prompt that already contains the answer ("... la Pyramide du Soleil (Teotihuacan) ?") is dropped.
            if (containsName(phrased.question, listOf(shown, answerEntity.displayName))) return@mapNotNull null
            // ... and so does an answer that holds the name of what is asked about ("Quel site se trouve à Gizeh ?" -> "Pyramides de Gizeh").
            if (shown.length >= 5 && anchor.type != "question-anchor" && plainName(anchor).length >= 5 &&
                (normalize(shown).contains(normalize(plainName(anchor))) || normalize(plainName(anchor)).contains(normalize(shown)))) return@mapNotNull null
            // "Quel personnage apparaît dans « Monsieur Lazhar » ?" -> "Bachir Lazhar": a word of the title is in the answer.
            if (anchor.type != "question-anchor" && sharesLongWord(shown, plainName(anchor))) return@mapNotNull null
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
                reveal = answerEntity.revealName?.takeIf { !it.equals(shown, ignoreCase = true) } ?: characterOrigin(subject, fact, phrased.direction)
            )
        }
    }

    /** "Bachir Lazhar est un personnage de « Monsieur Lazhar »": not everyone knows the work a character comes from. */
    private fun characterOrigin(subject: KbEntity, fact: KbFact, direction: String): String? {
        if (direction != PhrasedQuestion.DIRECTION_TARGET || fact.predicate == "appears_in") return null
        if (phraser.effectiveType(subject) != "fictional-character") return null
        val work = kb.factsBySubject[subject.id].orEmpty().firstOrNull { it.predicate == "appears_in" }
            ?.targetId?.let { kb.entitiesById[it] } ?: return null
        return "${plainName(subject)} est un personnage de « ${plainName(work)} »."
    }

    /**
     * "What is this?" with the entity's first picture. The title is the answer (and among the
     * options), so only the prompt must not give it away.
     */
    fun identify(entity: KbEntity, random: Random = Random.Default): GeneratedQuestion? {
        val image = kb.media.firstOrNull { it.subjectId == entity.id }?.path ?: return null
        return picture(pictureId(entity.id, image), entity, image, null, emptySet(), random)
    }

    /** One id per picture, the same whichever way it is built, and stable when another picture is added or excluded. */
    private fun pictureId(entityId: String, path: String) = "gen:identify:$entityId:$path"

    /** One question per picture; how it is shown (whole, or uncovered under a hint) is up to the game. */
    private fun pictureQuestions(random: Random): List<GeneratedQuestion> =
        kb.media.groupBy { it.subjectId }.flatMap { (id, list) ->
            val entity = kb.entitiesById[id] ?: return@flatMap emptyList()
            list.mapNotNull { m ->
                picture(pictureId(id, m.path), entity, m.path, null, emptySet(), random)
            }
        }

    /**
     * Plain things whose picture makes a trivial question when shown whole: a harp, an octopus,
     * a famous cartoon character. They are only worth asking uncovered step by step.
     */
    private fun isRevealOnly(entity: KbEntity) = phraser.effectiveType(entity) in REVEAL_ONLY_TYPES

    /** Categories an entity can be shown under: what it is, then every category it belongs to. */
    private fun hintsOf(entity: KbEntity): List<String> =
        (listOfNotNull(phraser.typeHint(phraser.effectiveType(entity))) + entity.categoryIds.mapNotNull { kb.categoriesById[it]?.label })
            .filter { it.isNotBlank() && !containsName(it, listOf(plainName(entity), entity.displayName)) }
            .distinct()

    /** How many pictured things each category could be shown with (for review and tests). */
    fun pictureHints(): Map<String, Int> {
        val pictured = kb.media.map { it.subjectId }.distinct().mapNotNull { kb.entitiesById[it] }
            .filter { !isPlaceholderName(it) && phraser.identifyQuestion(it) != null }
        return pictured.flatMap { hintsOf(it) }.groupingBy { it }.eachCount()
    }

    /**
     * Wrong answers: same type as the answer, those under the same [hint] first so the visible
     * category does not rule them out.
     */
    private fun picture(id: String, entity: KbEntity, image: String, hint: String?, pool: Set<String>, random: Random): GeneratedQuestion? {
        val prompt = phraser.identifyQuestion(entity) ?: return null
        if (isPlaceholderName(entity) || mentionsAny(prompt, namesOf(entity))) return null
        val shown = plainName(entity)
        val wrong = distractors(entity, entity, random, limit = Int.MAX_VALUE)
            .sortedByDescending { it.id in pool }
            .take(choiceCount - 1)
        val all = if (wrong.size == choiceCount - 1) (wrong.map { plainName(it) } + shown).shuffled(random) else emptyList()
        return GeneratedQuestion(
            id = id, prompt = prompt, answer = shown,
            acceptableAnswers = acceptedAnswers(entity, shown, entity.displayName),
            options = all, correctIndex = if (all.isEmpty()) null else all.indexOf(shown),
            direction = PhrasedQuestion.DIRECTION_IDENTIFY, fact = null, angle = "identify",
            subjectIds = listOf(entity.id), categoryIds = entity.categoryIds, imagePath = image,
            showsSubjectTitle = true,
            reveal = entity.revealName?.takeIf { !it.equals(shown, ignoreCase = true) },
            pictureHint = hint, revealOnly = isRevealOnly(entity)
        )
    }

    /**
     * One "who or what is this?" question per picture, for the pool: the first category the thing can be
     * shown under is its only clue ([GeneratedQuestion.pictureHint]). The round, the effect and the
     * steps are the app's to draw; nothing about them is stored.
     */
    fun pictureItems(random: Random): List<GeneratedQuestion> {
        val pictured = kb.media.groupBy { it.subjectId }.mapNotNull { (id, list) -> kb.entitiesById[id]?.let { it to list } }
            .filter { (e, _) -> !isPlaceholderName(e) && phraser.identifyQuestion(e) != null }
        return pictured.flatMap { (e, list) ->
            list.mapNotNull { m ->
                picture(pictureId(e.id, m.path), e, m.path, hintsOf(e).firstOrNull(), emptySet(), random)
                    ?.let { it.copy(difficulty = difficultyOf(it)) }
            }
        }
    }

    /**
     * A round of [count] pictures built for a game: a category is drawn among those that have enough
     * pictured things (and not so many that it says nothing), then one picture of [count] of them. The
     * category is the only clue shown, and one effect is drawn for the whole round. Nothing about
     * either is stored with a picture. [hint] forces the category.
     */
    fun pictureRound(count: Int, random: Random, hint: String? = null, maxPool: Int = 120): PictureRound? {
        val pictured = kb.media.map { it.subjectId }.distinct().mapNotNull { kb.entitiesById[it] }
            .filter { !isPlaceholderName(it) && phraser.identifyQuestion(it) != null }
        // A round asks about one kind of thing ("Qui est cette personne ?" five times), so each category
        // is split by type. A category that holds exactly the same things as one already listed is the same clue.
        val pools = LinkedHashMap<Pair<String, String>, MutableList<KbEntity>>()
        pictured.forEach { e -> hintsOf(e).forEach { pools.getOrPut(it to phraser.effectiveType(e)) { mutableListOf() } += e } }
        val seen = HashSet<Set<String>>()
        val eligible = pools.entries.sortedBy { it.key.first }
            .filter { (key, list) -> list.size in (count + 3)..maxPool && (hint == null || key.first == hint) }
            .filter { (_, list) -> seen.add(list.map { it.id }.toSet()) }
        if (eligible.isEmpty()) return null
        val (key, entities) = eligible.random(random)
        val label = key.first
        val pool = entities.map { it.id }.toSet()
        // A thing that cannot be asked (its prompt names it) is replaced by the next one of the category.
        val questions = entities.shuffled(random).asSequence().mapNotNull { e ->
            val list = kb.media.filter { it.subjectId == e.id }
            val index = list.indices.random(random)
            picture(pictureId(e.id, list[index].path), e, list[index].path, label, pool, random)
        }.take(count).toList()
        if (questions.size < count) return null
        return PictureRound(label, RevealEffect.ALL.random(random), RevealEffect.STEPS, questions)
    }

    // ---------------------------------------------------------------- maps

    private val regionById: Map<String, KbMapRegion> = kb.maps.flatMap { it.regions }.associateBy { it.id }

    /** Four shapes of question per region of every map: which one is it, which letter, which neighbour, "Qui suis-je ?". */
    fun mapQuestions(random: Random = Random.Default): List<GeneratedQuestion> = kb.maps.flatMap { mapQuestions(it, random) }

    private val TERRITORIES = setOf("nunavut", "yukon", "northwest-territories")

    fun mapQuestions(map: KbMap, random: Random = Random.Default): List<GeneratedQuestion> {
        val regions = map.regions.filter { kb.entitiesById[it.id] != null }
        val byId = regions.associateBy { it.id }
        fun entity(r: KbMapRegion) = kb.entitiesById.getValue(r.id)
        fun near(r: KbMapRegion, count: Int, excluded: Set<String> = emptySet()): List<KbMapRegion> {
            if (r.centre.size < 2) return emptyList()
            return regions.filter { it.id != r.id && it.id !in excluded && it.centre.size == 2 }
                .sortedBy { Math.hypot((it.centre[0] - r.centre[0]).toDouble(), (it.centre[1] - r.centre[1]).toDouble()) }
                .take(count + 3).shuffled(random).take(count)
        }
        fun question(id: String, prompt: String, answer: String, accepted: List<String>, options: List<String>, r: KbMapRegion,
                     prompt2: MapPrompt, clues: List<String> = emptyList(), direction: String? = null): GeneratedQuestion {
            val e = entity(r)
            val ok = options.size == choiceCount && options.distinct().size == choiceCount
            return GeneratedQuestion(
                id = id, prompt = prompt, answer = answer, acceptableAnswers = accepted,
                options = if (ok) options else emptyList(), correctIndex = if (ok) options.indexOf(answer) else null,
                direction = PhrasedQuestion.DIRECTION_MAP, fact = null, angle = "map ${map.kind} ${direction ?: "identifier"}",
                subjectIds = listOf(e.id), categoryIds = e.categoryIds, clues = clues, map = prompt2
            )
        }
        val capitals: Map<String, String> = kb.facts.filter { it.predicate == "capital_of" && it.targetId != null }
            .mapNotNull { f -> kb.entitiesById[f.subjectId]?.let { f.targetId!! to plainName(it) } }.toMap()
        val out = mutableListOf<GeneratedQuestion>()
        regions.forEach { r ->
            val e = entity(r)
            if (isPlaceholderName(e)) return@forEach
            val shown = plainName(e)
            val accepted = acceptedAnswers(e, shown, e.displayName)
            fun optionsWith(others: List<KbMapRegion>) = (others.map { plainName(entity(it)) } + shown).shuffled(random)
            // 1. Which is it? Only for regions everyone knows; the others are asked by letter or by clue.
            if (r.tier == "known") {
                val prompt = when (map.kind) { "etat" -> "Quel est cet État ?"; "province" -> "Quelle est cette province ou ce territoire ?"; else -> "Quel est ce pays ?" }
                out += question("gen:map:identify:${map.id}:${r.id}", prompt, shown, accepted, optionsWith(near(r, choiceCount - 1)), r, MapPrompt(map.id, listOf(r.id)))
            }
            // 2. Which letter? Three nearby regions share the map, each in its own colour.
            // Letters sit on the regions, so the four must be big enough and far enough apart to be read.
            fun apart(a: KbMapRegion, b: KbMapRegion) = Math.hypot((a.centre[0] - b.centre[0]).toDouble(), (a.centre[1] - b.centre[1]).toDouble()) >= 45
            val others = mutableListOf<KbMapRegion>()
            if (!r.tiny && r.centre.size == 2) {
                regions.filter { it.id != r.id && !it.tiny && it.centre.size == 2 }
                    .sortedBy { Math.hypot((it.centre[0] - r.centre[0]).toDouble(), (it.centre[1] - r.centre[1]).toDouble()) }
                    .take(choiceCount + 4).shuffled(random).forEach { c -> if (others.size < choiceCount - 1 && apart(c, r) && others.all { apart(c, it) }) others += c }
            }
            if (others.size == choiceCount - 1) {
                val group = (others + r).shuffled(random)
                val letters = group.mapIndexed { i, g -> g.id to "ABCD"[i].toString() }.toMap()
                val letter = letters.getValue(r.id)
                out += question("gen:map:letters:${map.id}:${r.id}", "Quelle lettre correspond ${r.a} sur la carte ?", letter, listOf(letter, letter.lowercase()),
                    letters.values.sorted(), r, MapPrompt(map.id, emptyList(), letters), direction = "lettre")
            }
            // 3. Which neighbour is to the north? The map is only a support: nothing is coloured.
            val onMap = r.neighbours.filter { it in byId }
            r.towards.forEach { (cardinal, answerId) ->
                val answer = byId[answerId] ?: return@forEach
                val phrase = mapOf("nord" to "au nord", "sud" to "au sud", "est" to "à l’est", "ouest" to "à l’ouest")[cardinal] ?: return@forEach
                val wrong = (onMap.filter { it != answerId && it !in r.towards.values }.shuffled(random).mapNotNull { byId[it] } +
                    near(r, 4, excluded = onMap.toSet())).distinctBy { it.id }.take(choiceCount - 1)
                val noun = when {
                    map.kind == "pays" -> "Quel pays voisin"
                    map.kind == "etat" -> "Quel État voisin"
                    answerId in TERRITORIES -> "Quelle province ou quel territoire voisin"
                    else -> "Quelle province voisine"
                }
                out += question("gen:map:direction:${map.id}:${r.id}:$cardinal", "$noun se trouve $phrase ${r.de} ?", plainName(entity(answer)),
                    acceptedAnswers(entity(answer), plainName(entity(answer)), entity(answer).displayName),
                    (wrong.map { plainName(entity(it)) } + plainName(entity(answer))).shuffled(random), r, MapPrompt(map.id), direction = "voisin $cardinal")
            }
            // 4. "Qui suis-je ?" with the map as a support, hardest clue first and the first letter last.
            // Land borders are listed, never counted: the data cannot say how many a country really has.
            if (map.kind != "pays" || map.regions.size >= 20) {
                val clues = mutableListOf<String>()
                if (map.kind == "pays") {
                    clues += if (r.island) "Je suis une île, ou un archipel." else if (r.landlocked) "Je n’ai aucun accès à la mer." else "Je borde un océan ou une mer."
                    if (r.subregion.isNotBlank()) clues += "Je suis un pays ${r.subregion}."
                }
                capitals[r.id]?.let { clues += "Ma capitale est $it." }
                if (r.neighbours.size >= 2) {
                    val named = r.neighbours.shuffled(random).take(3).mapNotNull { regionById[it]?.det }
                    if (named.size >= 2) clues += "Je partage une frontière terrestre avec " + named.dropLast(1).joinToString(", ") + " et " + named.last() + "."
                }
                val first = java.text.Normalizer.normalize(r.name, java.text.Normalizer.Form.NFD).first { it.isLetter() }.uppercaseChar()
                clues += "Mon nom commence par la lettre $first."
                // The wrong answers share the subregion and are not named in the clues, so none can be ruled out at a glance.
                val named = r.neighbours.toSet()
                val sameKind = regions.filter { it.id != r.id && it.id !in named && it.subregion == r.subregion && !isPlaceholderName(entity(it)) }
                val wrong = (sameKind.shuffled(random) + near(r, 6, excluded = named).shuffled(random)).distinctBy { it.id }.take(choiceCount - 1)
                if (clues.size >= (if (map.kind == "pays") 4 else 3) && wrong.size == choiceCount - 1 &&
                    clues.none { containsName(it, listOf(shown, e.displayName)) }) {
                    out += question("gen:map:riddle:${map.id}:${r.id}", "Qui suis-je ?", shown, accepted, optionsWith(wrong), r,
                        MapPrompt(map.id), clues = clues, direction = "riddle")
                }
            }
        }
        return out
    }

    private val groups: Map<String, String> = kb.definitions.mapNotNull { d -> d.group?.let { d.id to it } }.toMap()

    /** One question per written clue: the thing is asked, among others of its type, its own group first. */
    fun define(definition: KbDefinition, random: Random = Random.Default): List<GeneratedQuestion> {
        val entity = kb.entitiesById[definition.id] ?: return emptyList()
        if (phraser.effectiveType(entity) == PLACEHOLDER_TYPE) return emptyList()
        val shown = plainName(entity)
        return definition.clues.mapIndexedNotNull { index, clue ->
            if (containsName(clue, listOf(shown, entity.displayName))) return@mapIndexedNotNull null
            val written = definition.wrong.takeIf { it.size >= choiceCount - 1 }?.shuffled(random)?.take(choiceCount - 1)
            val wrong = if (written != null) emptyList() else distractors(entity, entity, random, limit = Int.MAX_VALUE)
                .filter { it.id !in definition.exclude }
                .sortedByDescending { definition.group != null && groups[it.id] == definition.group }
                .take(choiceCount - 1)
            val all = when {
                written != null -> (written + shown).shuffled(random)
                wrong.size == choiceCount - 1 -> (wrong.map { plainName(it) } + shown).shuffled(random)
                else -> emptyList()
            }
            GeneratedQuestion(
                id = "gen:define:${entity.id}:$index", prompt = clue, answer = shown,
                acceptableAnswers = acceptedAnswers(entity, shown, entity.displayName),
                options = all, correctIndex = if (all.isEmpty()) null else all.indexOf(shown),
                direction = PhrasedQuestion.DIRECTION_DEFINITION, fact = null, angle = "definition",
                subjectIds = listOf(entity.id), categoryIds = entity.categoryIds, showsSubjectTitle = true,
                reveal = entity.revealName?.takeIf { !it.equals(shown, ignoreCase = true) }
            )
        }
    }

    /** A hand-found hook (see [KbHook]) as a multiple-choice question; the options all have the answer's kind. */
    fun hook(hook: KbHook, random: Random = Random.Default): GeneratedQuestion {
        val options = (hook.wrong.shuffled(random).take(choiceCount - 1) + hook.answer).shuffled(random)
        return GeneratedQuestion(
            id = "gen:hook:${hook.id}", prompt = hook.prompt, answer = hook.answer,
            acceptableAnswers = (listOf(hook.answer) + hook.accept).distinct(),
            options = options, correctIndex = options.indexOf(hook.answer),
            direction = PhrasedQuestion.DIRECTION_DEFINITION, fact = null, angle = "hook/${hook.pattern}",
            subjectIds = hook.about, categoryIds = hook.categories, showsSubjectTitle = true,
            reveal = hook.note?.let { "${hook.answer} : $it" }
        )
    }

    private val hookDifficulty: Map<String, Int> = kb.hooks.associate { "gen:hook:${it.id}" to it.difficulty }

    private val riddlesById: Map<String, List<KbRiddle>> = kb.riddles.groupBy { it.id }

    /** [about] is the other thing a relation clue speaks of; null for a hand-written clue. */
    private data class Clue(
        val text: String, val level: Int, val identifies: Boolean, val about: KbEntity? = null,
        /** The kind of clue ("created_by/true"): a riddle does not repeat one kind when it can avoid it. */
        val family: String = "",
        /** How much is known about [about]: the better known, the closer to the end the clue goes. */
        val fame: Int = 0
    )

    /** The clues the relations of [entity] give, in the first person. */
    /** True when one name contains the other as whole words ("Chihiro" in "Le Voyage de Chihiro"). */
    private fun sharesLongWord(a: String, b: String): Boolean {
        fun words(t: String) = normalize(t).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 5 }.toSet()
        return words(a).intersect(words(b)).isNotEmpty()
    }

    private fun sharesAWord(a: String, b: String): Boolean {
        val x = normalize(a); val y = normalize(b)
        if (x.length < 4 || y.length < 4) return false
        return " $x ".contains(" $y ") || " $y ".contains(" $x ")
    }

    private fun factClues(entity: KbEntity): List<Clue> {
        val asSubject = kb.factsBySubject[entity.id].orEmpty().filter { it.isRelation }
        val asTarget = kb.relationsByTarget[entity.id].orEmpty()
        val said = HashMap<String, Int>()
        return (asSubject.map { it to false } + asTarget.map { it to true }).mapNotNull { (fact, answerIsTarget) ->
            val other = kb.entitiesById[if (answerIsTarget) fact.subjectId else fact.targetId] ?: return@mapNotNull null
            if (isPlaceholderName(other) || phraser.effectiveType(other) == PLACEHOLDER_TYPE) return@mapNotNull null
            if (fact.predicate == "depicts" && answerIsTarget) return@mapNotNull shownByArtClue(other)
            val text = phraser.riddleClue(fact, answerIsTarget, said.merge("${fact.predicate}/$answerIsTarget", 1, Int::plus)!! - 1) ?: return@mapNotNull null
            // Only one thing stands in this relation with the other one: the clue alone points to the answer.
            val sharing = if (answerIsTarget) kb.factsBySubject[other.id].orEmpty() else kb.relationsByTarget[other.id].orEmpty()
            val level = when (fact.predicate) {
                in HARD_CLUES -> HARD
                in EASY_CLUES -> EASY
                else -> MEDIUM
            }
            Clue(text, level, sharing.count { it.predicate == fact.predicate } == 1, other, "${fact.predicate}/$answerIsTarget",
                kb.factsBySubject[other.id].orEmpty().size + kb.relationsByTarget[other.id].orEmpty().size)
        }
    }

    /** "Un célèbre tableau de X me représente.": a work as a clue, through its author rather than its title. */
    private fun shownByArtClue(work: KbEntity): Clue? {
        val type = phraser.effectiveType(work)
        val noun = work.kind?.takeIf { it.isNotBlank() } ?: ART_NOUNS[type] ?: return null
        if (type !in ART_NOUNS) return null
        val creator = kb.factsBySubject[work.id].orEmpty().filter { it.predicate == "created_by" }
            .mapNotNull { kb.entitiesById[it.targetId] }.singleOrNull() ?: return null
        val famous = (if (noun.startsWith("une ")) "Une célèbre " else "Un célèbre ") + noun.substringAfter(' ')
        return Clue("$famous ${phraser.of(creator)} me représente.", MEDIUM, false)
    }

    /**
     * "Qui suis-je ?" questions about one thing: one per fixed list, and one drawn from the pool of
     * its hand-written clues and the clues its relations give. A drawn question has [RIDDLE_CLUES]
     * clues (never fewer than [MIN_CLUES]), hardest first, and holds at least one clue that is
     * hand-written or true of this thing only.
     */
    /**
     * Four clues from [pool]: no two about things that are linked to each other (Mario and Luigi
     * are one clue), one clue of a kind where possible, the giveaway last. Hardest first; at the same
     * level the clue about the better-known thing comes later.
     */
    private fun drawClues(pool: List<Clue>): List<String> {
        val picked = mutableListOf<Clue>()
        fun linked(a: Clue, b: Clue) = a.about != null && b.about != null &&
            (b.about.id in kb.linkedEntityIds(a.about.id) || a.about.id in kb.linkedEntityIds(b.about.id))
        fun fits(c: Clue, perFamily: Int) = c !in picked && picked.none { linked(it, c) } &&
            (c.family.isEmpty() || picked.count { it.family == c.family } < perFamily)
        fun take(level: Int, upTo: Int, perFamily: Int) {
            var n = 0
            for (c in pool) {
                if (picked.size == RIDDLE_CLUES || n == upTo) break
                if (c.level == level && fits(c, perFamily)) { picked += c; n++ }
            }
        }
        for (perFamily in 1..RIDDLE_CLUES) {
            if (picked.none { it.level == EASY }) take(EASY, 1, perFamily)
            if (picked.none { it.identifies }) pool.firstOrNull { it.identifies && fits(it, perFamily) }?.let { picked += it }
            take(HARD, 2, perFamily); take(MEDIUM, RIDDLE_CLUES, perFamily); take(HARD, RIDDLE_CLUES, perFamily); take(EASY, RIDDLE_CLUES, perFamily)
            if (picked.size == RIDDLE_CLUES) break
        }
        if (picked.size < MIN_CLUES) return emptyList()
        // Four clues of one kind ("X compte parmi mes membres" four times) are not a riddle.
        if (picked.none { it.family.isEmpty() } && picked.map { it.family }.distinct().size < 2) return emptyList()
        return picked.sortedWith(compareBy({ it.level }, { it.fame })).map { it.text }
    }

    fun riddles(entity: KbEntity, random: Random = Random.Default): List<GeneratedQuestion> {
        if (isPlaceholderName(entity) || phraser.effectiveType(entity) == PLACEHOLDER_TYPE) return emptyList()
        val rows = riddlesById[entity.id].orEmpty()
        val names = listOf(plainName(entity), entity.displayName) + entity.aliases
        fun clean(clues: List<Clue>) = clues.filterNot { containsName(it.text, names) }.distinctBy { it.text }
        val written = rows.flatMap { r ->
            r.hard.map { Clue(it, HARD, true) } + r.medium.map { Clue(it, MEDIUM, true) } + r.easy.map { Clue(it, EASY, true) }
        }
        // What a hand-written clue already says is not said again by a relation ("Ma capitale est Oslo").
        val told = factClues(entity).filterNot { c ->
            c.about != null && written.any { containsName(it.text, listOf(plainName(c.about), c.about.displayName)) }
        }.filterNot { c ->
            // "Chihiro" is in "Le Voyage de Chihiro": a clue about a thing whose name is part of the answer gives it away.
            c.about != null && names.any { sharesAWord(it, plainName(c.about)) }
        }
        val pool = clean(written + told).shuffled(random)
        val drawn = if (rows.any { it.noDraw } || pool.size < MIN_CLUES || pool.none { it.identifies }) emptyList() else drawClues(pool)
        // The game uses four clues, so a longer list keeps its first ones and its two easiest.
        fun four(texts: List<String>) = if (texts.size <= RIDDLE_CLUES) texts else texts.take(RIDDLE_CLUES - 2) + texts.takeLast(2)
        val fixed = rows.filter { it.fixed.isNotEmpty() }.map { row -> four(clean(row.fixed.map { Clue(it, MEDIUM, true) }).map { it.text }) }
        val lists = (fixed.mapIndexed { index, clues -> "original:$index" to clues } + ("drawn" to drawn))
            .filter { it.second.size >= MIN_CLUES }
        if (lists.isEmpty()) return emptyList()
        val shown = plainName(entity)
        val group = rows.firstNotNullOfOrNull { it.group } ?: groups[entity.id]
        val exclude = rows.flatMap { it.exclude }.toSet()
        return lists.map { (key, clues) ->
            val wrong = distractors(entity, entity, random, limit = Int.MAX_VALUE)
                .filter { it.id !in exclude }
                .sortedByDescending { group != null && groupOf(it.id) == group }
                // A year in a clue must not be matched by a year in an option ("Acte constitutionnel de 1791").
                .sortedBy { o -> clues.any { YEAR.containsMatchIn(it) } && YEAR.containsMatchIn(plainName(o)) }
                .take(choiceCount - 1)
            val all = if (wrong.size == choiceCount - 1) (wrong.map { plainName(it) } + shown).shuffled(random) else emptyList()
            GeneratedQuestion(
                id = "gen:riddle:${entity.id}:$key", prompt = "Qui suis-je ?", answer = shown, clues = clues,
                acceptableAnswers = acceptedAnswers(entity, shown, entity.displayName),
                options = all, correctIndex = if (all.isEmpty()) null else all.indexOf(shown),
                direction = PhrasedQuestion.DIRECTION_RIDDLE, fact = null, angle = "riddle",
                subjectIds = listOf(entity.id), categoryIds = entity.categoryIds, showsSubjectTitle = true,
                reveal = entity.revealName?.takeIf { !it.equals(shown, ignoreCase = true) }
            )
        }
    }

    private fun groupOf(id: String): String? = riddlesById[id]?.firstNotNullOfOrNull { it.group } ?: groups[id]

    /**
     * An original picture puzzle (rebus, visual charade, drawn expression), as written: its picture,
     * prompt and accepted answers. Nothing about it can be built from facts.
     */
    fun puzzle(question: KbQuestion): GeneratedQuestion? {
        val shown = KnowledgeBase.puzzlePresentation(question) ?: return null
        val answer = question.answers.firstOrNull() ?: return null
        return GeneratedQuestion(
            id = "gen:puzzle:${question.id}", prompt = shown.prompt?.takeIf { it.isNotBlank() } ?: question.prompt,
            answer = answer, acceptableAnswers = (question.answers + shown.acceptableAnswers).distinct(),
            options = emptyList(), correctIndex = null, direction = PhrasedQuestion.DIRECTION_PUZZLE, fact = null,
            angle = "puzzle", subjectIds = question.subjectIds, categoryIds = question.categoryIds, imagePath = shown.imageUrl
        )
    }

    /**
     * "Who led this country at that time?". Wrong options are others who held the same office there
     * at another time, nearest first (any office there for a "ruler"); where there are too few, other
     * leaders in the answer's circle.
     */
    fun term(term: KbTerm, random: Random = Random.Default): GeneratedQuestion? {
        val answer = kb.entitiesById[term.leader] ?: return null
        val country = kb.entitiesById[term.country] ?: return null
        val shown = plainName(answer)
        val here = kb.terms.filter { it.country == term.country }
        val present = here.filter { it.overlaps(term.asked) }.map { it.leader }.toSet()
        fun distance(other: KbTerm) = other.spans.minOf { maxOf(it[0] - term.asked[1], term.asked[0] - it[1]) }
        val near = here.filter { (term.office == ANY_OFFICE || it.office == term.office) && it.leader !in present }
            .sortedBy(::distance).take(NEARBY_LEADERS)
            .mapNotNull { kb.entitiesById[it.leader] }.shuffled(random).take(choiceCount - 1).toMutableList()
        if (near.size < choiceCount - 1) {
            // Anyone ever linked to the country is left out here, so none of these can be right.
            val fact = kb.factsBySubject[answer.id].orEmpty().firstOrNull { it.predicate == "leader_of" && it.targetId == country.id }
            // Someone in office during the asked years is right too, whether or not a fact links them to the country.
            near += distractors(answer, country, random, fact, limit = Int.MAX_VALUE)
                .filter { it.id !in present }.take(choiceCount - 1 - near.size)
        }
        if (near.size < choiceCount - 1) return null
        val options = (near.map { plainName(it) } + shown).shuffled(random)
        return GeneratedQuestion(
            id = "gen:term:${term.country}:${term.leader}:${term.office}", prompt = term.prompt, answer = shown,
            acceptableAnswers = acceptedAnswers(answer, shown, shown), options = options, correctIndex = options.indexOf(shown),
            direction = PhrasedQuestion.DIRECTION_TERM, fact = null, angle = "leader_of période",
            subjectIds = listOf(answer.id, country.id), categoryIds = (answer.categoryIds + country.categoryIds).distinct(),
            showsSubjectTitle = true
        )
    }

    /** Three works whose titles share something, and one whose title does not: that one is asked. */
    fun titleIntruder(group: KbTitleGroup, random: Random = Random.Default): GeneratedQuestion? {
        val members = group.members.mapNotNull { kb.entitiesById[it] }.shuffled(random).take(choiceCount - 1)
        val intruder = group.intruders.filter { it !in group.members }.mapNotNull { kb.entitiesById[it] }.randomOrNull(random) ?: return null
        if (members.size < choiceCount - 1) return null
        val shown = plainName(intruder)
        val options = (members.map { plainName(it) } + shown).shuffled(random)
        return GeneratedQuestion(
            id = "gen:titles:${group.id}", prompt = group.prompt, answer = shown,
            acceptableAnswers = acceptedAnswers(intruder, shown, shown), options = options, correctIndex = options.indexOf(shown),
            direction = PhrasedQuestion.DIRECTION_TITLES, fact = null, angle = "titres",
            subjectIds = members.map { it.id } + intruder.id, categoryIds = intruder.categoryIds, showsSubjectTitle = true
        )
    }

    /**
     * The whole pool of valid questions: every angle on every subject (relation asked in both
     * directions, each with the title shown and, where an image exists, with the image shown, plus
     * identification). Choosing among them, and keeping one subject's angles from giving each other
     * away, is the sampler's job, not the pool's.
     */
    fun generateAll(random: Random = Random.Default): List<GeneratedQuestion> {
        val base = acceptEveryRightAnswer(kb.facts.filter { it.isRelation }.flatMap { generate(it, random) }, random) +
            kb.facts.filter { it.isDated }.flatMap { generateDated(it, random) } +
            pictureQuestions(random) +
            kb.definitions.flatMap { define(it, random) } +
            kb.hooks.map { hook(it, random) } +
            kb.titleGroups.mapNotNull { titleIntruder(it, random) } +
            kb.terms.mapNotNull { term(it, random) } +
            kb.questions.filter { it.id in kb.puzzles }.mapNotNull { puzzle(it) } +
            kb.entities.flatMap { riddles(it, random) } +
            mapQuestions(random)
        return base.map { it.copy(difficulty = difficultyOf(it)) }
    }

    /**
     * Everything [generateAll] gives plus the shapes built from its questions or from dates: true or false and
     * putting four things in order. Kept apart because they are not multiple choice of four, as the rest is.
     */
    fun generateWithShapes(random: Random = Random.Default): List<GeneratedQuestion> {
        val base = generateAll(random)
        return base + trueFalse(base) + orderings(random).map { it.copy(difficulty = difficultyOf(it)) }
    }

    // ---------------------------------------------------------------- true or false, ordering, difficulty

    /**
     * "True or false": a statement shown on its own ("Edward Hopper a peint « Nighthawks »."), with
     * Vrai and Faux as the options. One fact in three among those that make a multiple-choice question;
     * half are true, the others name a believable wrong entity in place of one side (one that the
     * multiple-choice question would offer as a wrong option). The reveal of a false one is the true
     * statement. The same fact always gives the same statement.
     */
    private fun trueFalse(source: List<GeneratedQuestion>): List<GeneratedQuestion> =
        source.filter { q ->
            q.fact != null && q.imagePath == null && q.answersNeeded == 1 && q.options.size == choiceCount &&
                (q.direction == PhrasedQuestion.DIRECTION_TARGET || q.direction == PhrasedQuestion.DIRECTION_SUBJECT) &&
                !q.angle.contains("intrus") && !q.id.endsWith(":all") &&
                // "La Prise de la Bastille fait partie du Naufrage du Titanic": a wrong whole is absurd, not false.
                q.fact!!.predicate != "part_of"
        }.groupBy { it.fact!! }.mapNotNull { (fact, questions) ->
            val key = "${fact.predicate}:${fact.subjectId}:${fact.targetId}:${fact.role.orEmpty()}"
            val h = key.hashCode()
            if (Math.floorMod(h, 3) != 0) return@mapNotNull null
            val subject = kb.entitiesById[fact.subjectId] ?: return@mapNotNull null
            val target = fact.targetId?.let { kb.entitiesById[it] } ?: return@mapNotNull null
            val trueText = phraser.statement(fact)?.let { agree(it, subject, target) } ?: return@mapNotNull null
            val truth = Math.floorMod(h / 3, 2) == 0
            val q = questions.firstOrNull { it.direction == PhrasedQuestion.DIRECTION_TARGET } ?: questions.first()
            // False: the target replaced by a believable wrong one, so the reveal corrects the thing shown
            // ("Chambord se trouve en France"); the subject only when no wrong target can be found.
            val text = if (truth) trueText else {
                val wrongTarget = distractors(target, subject, Random(h), fact, limit = 1).firstOrNull()
                val (s, t) = if (wrongTarget != null) subject to wrongTarget else
                    (distractors(subject, target, Random(h), fact, limit = 1).firstOrNull() ?: return@mapNotNull null) to target
                phraser.statement(fact, s, t)?.let { agree(it, s, t) } ?: return@mapNotNull null
            }
            GeneratedQuestion(
                id = "gen:tf:$key", prompt = text,
                answer = if (truth) "Vrai" else "Faux", acceptableAnswers = if (truth) listOf("Vrai", "Oui") else listOf("Faux", "Non"),
                options = listOf("Vrai", "Faux"), correctIndex = if (truth) 0 else 1,
                direction = PhrasedQuestion.DIRECTION_TRUE_FALSE, fact = fact,
                angle = "${fact.predicate}${fact.role?.let { "/$it" }.orEmpty()} vrai-faux",
                subjectIds = listOf(subject.id, target.id).distinct(),
                categoryIds = (subject.categoryIds + target.categoryIds).distinct(), showsSubjectTitle = true,
                reveal = if (truth) q.reveal else trueText,
                difficulty = maxOf(1, difficultyOf(q) - 2)
            )
        }

    /** "Les Pyramides se trouvent…": the verb after a plural name at the start of a statement agrees with it. */
    private fun agree(text: String, vararg entities: KbEntity): String {
        val lead = entities.firstOrNull { e ->
            val named = phraser.named(e)
            text.startsWith(named.replaceFirstChar { it.uppercase() })
        } ?: return text
        if (!isPlural(lead) && !plainName(lead).contains(" et ")) return text
        val cut = phraser.named(lead).length
        val rest = text.substring(cut)
        val verb = PLURAL_VERBS.keys.firstOrNull { rest.startsWith(it) } ?: return text
        return text.substring(0, cut) + PLURAL_VERBS.getValue(verb) + rest.substring(verb.length)
    }

    /**
     * "Classez ces événements" is about history: a film or a legend that carries an event date
     * (Excalibur, Sacré Graal!) must not sit beside the Révolution française.
     */
    private fun isOrderable(predicate: String, e: KbEntity): Boolean {
        if (predicate != "event.date") return true
        if (e.type !in setOf("event", "law", "document", "question-anchor")) return false
        return e.categoryIds.none { it.startsWith("cinema") || it.startsWith("folklore") } &&
            (e.type != "question-anchor" || e.categoryIds.any { it.startsWith("history") })
    }

    /** How each dated relation is worded when four of them are to be put in order. */
    private val ORDER_PROMPTS = mapOf(
        "artwork.creation" to "Classez ces œuvres de la plus ancienne à la plus récente (date de création) :",
        "building.completed" to "Classez ces édifices du plus ancien au plus récent (date d’achèvement) :",
        "event.date" to "Classez ces événements du plus ancien au plus récent :",
        "comics.first_appearance" to "Classez ces séries et personnages de bande dessinée, du plus ancien au plus récent (première apparition) :"
    )

    /**
     * "Put these four in order": four things with an exact date of one kind, far enough apart that
     * nobody needs the year itself. The choices are four orders, one right.
     */
    private fun orderings(random: Random): List<GeneratedQuestion> {
        val out = mutableListOf<GeneratedQuestion>()
        for ((predicate, lead) in ORDER_PROMPTS) {
            val items = kb.facts.filter { it.predicate == predicate && it.isDated && !it.approximate && (it.yearEnd ?: 0) == 0 }
                .mapNotNull { f -> kb.entitiesById[f.subjectId]?.takeIf { !isPlaceholderName(it) && it.id !in NOT_ASKED_DATES && isOrderable(predicate, it) }?.let { it to f.year!! } }
                .filter { (e, _) -> !Regex("""\d{3,4}""").containsMatchIn(plainName(e)) }
                .distinctBy { it.first.id }.distinctBy { normalize(plainName(it.first)) }
            if (items.size < 4) continue
            // Works and buildings are spread over centuries; events and characters need a smaller gap.
            val gap = if (predicate == "artwork.creation" || predicate == "building.completed") 40 else 12
            var made = 0
            val most = if (items.size >= 30) 8 else 5
            repeat(80) {
                if (made >= most) return@repeat
                val picked = items.shuffled(random).take(4).sortedBy { it.second }
                if ((0 until 3).any { picked[it + 1].second - picked[it].second < gap }) return@repeat
                val key = picked.joinToString("+") { it.first.id }
                if (out.any { it.id == "gen:order:$predicate:$key" }) return@repeat
                val right = picked.map { plainName(it.first) }
                val answer = right.joinToString(" → ")
                val orders = linkedSetOf(right)
                val alternatives = listOf(
                    listOf(1, 0, 2, 3), listOf(0, 2, 1, 3), listOf(0, 1, 3, 2), listOf(3, 2, 1, 0), listOf(1, 2, 3, 0), listOf(2, 0, 1, 3)
                ).shuffled(random)
                for (perm in alternatives) { if (orders.size == choiceCount) break; orders += perm.map { right[it] } }
                val options = orders.map { it.joinToString(" → ") }.shuffled(random)
                val shown = picked.map { plainName(it.first) }.shuffled(random)
                out += GeneratedQuestion(
                    id = "gen:order:$predicate:$key", prompt = "$lead ${shown.joinToString(", ")}", answer = answer,
                    acceptableAnswers = listOf(answer), options = options, correctIndex = options.indexOf(answer),
                    direction = PhrasedQuestion.DIRECTION_ORDER, fact = null, angle = "$predicate (classement)",
                    subjectIds = picked.map { it.first.id }, categoryIds = picked.flatMap { it.first.categoryIds }.distinct(),
                    showsSubjectTitle = true
                )
                made++
            }
        }
        return out
    }

    private val pictured: Set<String> by lazy { kb.media.map { it.subjectId }.toSet() }

    /** How much the bank knows about a thing: the more links and a picture, the better known it is likely to be. */
    private fun fame(id: String): Int =
        kb.factsBySubject[id].orEmpty().size + kb.relationsByTarget[id].orEmpty().size + if (id in pictured) 2 else 0

    /**
     * A rough difficulty, 1 (easy) to 3 (hard): from how well known the things in the question are
     * (see [fame]), or from the shape: a century is easier than a decade, a decade than a year, a country on
     * a map than a small province. It is a first guess for choosing rounds, to be corrected by reviews.
     */
    fun difficultyOf(q: GeneratedQuestion): Int {
        fun bucket(ids: List<String>): Int {
            val f = if (ids.isEmpty()) 0 else ids.sumOf(::fame) / ids.size
            return if (f >= 6) 1 else if (f >= 3) 2 else 3
        }
        kb.difficulties[q.id]?.let { return it.coerceIn(1, 3) }
        hookDifficulty[q.id]?.let { return it.coerceIn(1, 3) }
        return when {
            q.map != null -> if (q.subjectIds.any { regionById[it]?.tier == "known" }) 1 else 2
            q.revealOnly -> 1
            // Reviews: the odd one out and the picture to identify are one level easier than the fame of their subjects says;
            // a visual puzzle is always a medium one.
            q.direction == PhrasedQuestion.DIRECTION_PUZZLE -> 2
            q.angle.contains("intrus") || q.direction == PhrasedQuestion.DIRECTION_IDENTIFY -> maxOf(1, bucket(q.subjectIds) - 1)
            q.direction == PhrasedQuestion.DIRECTION_DATE -> when {
                q.id.endsWith(":century") -> 1
                q.id.endsWith(":decade") -> 2
                else -> 3
            }
            q.direction == PhrasedQuestion.DIRECTION_ORDER -> 2
            else -> bucket(q.subjectIds)
        }
    }

    /**
     * A dated fact asked as multiple choice. Policy: from 1800 on, the exact year; before that only
     * the century (the era for ancient dates), except for dates everyone knows ([MEMORABLE_YEARS]).
     * Approximate dates and date ranges are never asked as an exact year: from 1800 on they are asked as a decade.
     */
    fun generateDated(fact: KbFact, random: Random = Random.Default): List<GeneratedQuestion> {
        val year = fact.year ?: return emptyList()
        val subject = kb.entitiesById[fact.subjectId] ?: return emptyList()
        if (isPlaceholderName(subject)) return emptyList()
        val phrased = phraser.questions(fact).firstOrNull { it.direction == PhrasedQuestion.DIRECTION_DATE } ?: return emptyList()
        // The precise year of an artwork or a building is trivia only for specialists: never ask it. The
        // famous ones get their decade instead, the others nothing from 1800 on (before, the century).
        val artOrBuilding = subject.type in setOf("painting", "sculpture", "building-or-site") && fact.predicate in ART_DATES && subject.id != "saint-lawrence-seaway"
        val famousWork = subject.id in FAMOUS_WORKS
        // Lesser-known Canadian dates: the decade is enough; people and mandates only matter to specialists.
        if (subject.id in NOT_ASKED_DATES) return emptyList()
        val decadeOnly = subject.id in DECADE_ONLY_DATES
        val isRange = fact.approximate || (fact.yearEnd ?: 0) != 0
        val exactAllowed = !artOrBuilding && !decadeOnly && !isRange && (year >= 1800 || year in MEMORABLE_YEARS)
        // An approximate date or a range from 1800 on is asked as a decade, if it stays inside one.
        val decadeAllowed = (isRange || artOrBuilding || decadeOnly) && (!artOrBuilding || famousWork) && year >= 1800 && ((fact.yearEnd ?: 0) == 0 || fact.yearEnd!! / 10 == year / 10)
        val prompt: String
        val answer: String
        val wrong: List<String>
        val accepted: List<String>
        val form: String
        var centuryOrder: List<Int> = emptyList()
        if (exactAllowed) {
            prompt = phrased.question; form = "year"; answer = year.toString(); accepted = listOf(answer)
            val steps = listOf(1, 2, 3, 5, 8, 10, 15, 20, 30).shuffled(random)
            val candidates = steps.flatMap { listOf(year + it, year - it) }.filter { it in 1..THIS_YEAR && it != year }.distinct()
            // Spread: a near one, the others farther; never two options a year apart from each other.
            val picked = mutableListOf<Int>()
            for (c in candidates.shuffled(random).sortedBy { kotlin.math.abs(it - year) / 6 }) {
                if (picked.size == choiceCount - 1) break
                if (picked.none { kotlin.math.abs(it - c) < 2 }) picked += c
            }
            wrong = picked.map { it.toString() }
        } else if (decadeAllowed) {
            val decade = year / 10 * 10
            val rewritten = decadePrompt(phrased.question) ?: return emptyList()
            prompt = rewritten; form = "decade"; answer = "Années $decade"
            accepted = listOf(answer, "${decade}s", decade.toString(), "Les années $decade", "$decade-${decade + 9}").distinct()
            wrong = listOf(-30, -20, -10, 10, 20, 30).map { decade + it }.filter { it in 1800..THIS_YEAR }
                .shuffled(random).take(choiceCount - 1).map { "Années $it" }
        } else {
            if (artOrBuilding && year >= 1800) return emptyList()
            val century = centuryIndex(year)
            val text = centuryText(century)
            val rewritten = centuryPrompt(phrased.question) ?: return emptyList()
            prompt = rewritten; form = "century"; answer = text
            accepted = listOf(text, text.removeSuffix(" siècle"), arabicCentury(century), arabicCentury(century).removeSuffix(" siècle")).distinct()
            // Only nearby centuries (two either side), so the wrong options are plausible; farther ones only if too few.
            val near = listOf(-2, -1, 1, 2).map { shiftCentury(century, it) }.filter { it <= THIS_CENTURY }
            val far = listOf(-3, 3).map { shiftCentury(century, it) }.filter { it <= THIS_CENTURY }
            val chosen = (near.shuffled(random) + far.shuffled(random)).take(choiceCount - 1)
            centuryOrder = (chosen + century).sorted()
            wrong = chosen.map(::centuryText)
        }
        if (wrong.size < choiceCount - 1) return emptyList()
        // A title that already holds the year ("Exposition universelle de 1889") would give the answer away.
        if (containsName(prompt, listOf(answer))) return emptyList()
        // For a decade or a century, any year of that span written in the title gives it away too.
        val span = when (form) {
            "decade" -> year / 10 * 10..year / 10 * 10 + 9
            "century" -> if (year > 0) (centuryIndex(year) - 1) * 100 + 1..centuryIndex(year) * 100 else IntRange.EMPTY
            else -> IntRange.EMPTY
        }
        if (!span.isEmpty() && Regex("""\d{3,4}""").findAll(prompt).any { it.value.toInt() in span }) return emptyList()
        // Options read in chronological order.
        val all = when (form) {
            "century" -> centuryOrder.map(::centuryText)
            "decade" -> (wrong + answer).sortedBy { it.removePrefix("Années ").toInt() }
            else -> (wrong + answer).sortedBy { it.toInt() }
        }
        return listOf(
            GeneratedQuestion(
                id = "gen:date:${fact.predicate}:${fact.subjectId}:$form", prompt = prompt, answer = answer, acceptableAnswers = accepted,
                options = all, correctIndex = all.indexOf(answer), direction = PhrasedQuestion.DIRECTION_DATE, fact = fact,
                angle = "${fact.predicate} date ($form)", subjectIds = listOf(subject.id), categoryIds = subject.categoryIds,
                showsSubjectTitle = true
            )
        )
    }

    /** "En quelle année a eu lieu X ?" becomes "À quel siècle a eu lieu X ?"; null when the wording has no such form. */
    private fun centuryPrompt(prompt: String): String? = when {
        prompt.startsWith("En quelle année ") -> "À quel siècle " + prompt.removePrefix("En quelle année ")
        prompt.startsWith("De quand date ") -> "De quel siècle date " + prompt.removePrefix("De quand date ")
        prompt.startsWith("Quand ") -> "À quel siècle " + prompt.removePrefix("Quand ")
        prompt.startsWith("Quelle est l’année de ") -> "Quel est le siècle de " + prompt.removePrefix("Quelle est l’année de ")
        else -> null
    }

    /** "En quelle année a eu lieu X ?" becomes "Dans quelle décennie a eu lieu X ?". */
    private fun decadePrompt(prompt: String): String? = when {
        prompt.startsWith("En quelle année ") -> "Dans quelle décennie " + prompt.removePrefix("En quelle année ")
        prompt.startsWith("De quand date ") -> "De quelle décennie date " + prompt.removePrefix("De quand date ")
        prompt.startsWith("Quand ") -> "Dans quelle décennie " + prompt.removePrefix("Quand ")
        prompt.startsWith("Quelle est l’année de ") -> "Quelle est la décennie de " + prompt.removePrefix("Quelle est l’année de ")
        else -> null
    }

    /** Signed century: 18 for 1701-1800, -5 for 500 to 401 BC. */
    private fun centuryIndex(year: Int) = if (year > 0) (year - 1) / 100 + 1 else -((-year) / 100 + 1)

    private fun shiftCentury(index: Int, by: Int): Int {
        val n = index + by
        return when {
            index > 0 && n <= 0 -> n - 1
            index < 0 && n >= 0 -> n + 1
            else -> n
        }
    }

    private fun roman(n: Int): String {
        var left = n
        val sb = StringBuilder()
        for ((value, symbol) in ROMAN) while (left >= value) { sb.append(symbol); left -= value }
        return sb.toString()
    }

    private fun centuryText(index: Int): String {
        val n = kotlin.math.abs(index)
        return (if (n == 1) "Ier" else roman(n) + "e") + " siècle" + if (index < 0) " av. J.-C." else ""
    }

    private fun arabicCentury(index: Int): String =
        kotlin.math.abs(index).toString() + "e siècle" + if (index < 0) " av. J.-C." else ""

    /**
     * Questions that ask the same thing about the same entity share their right answers (two
     * architects, many characters by one author): each accepts any of them. Where the answers are
     * the two or three co-creators or countries of one thing, a harder question asking for all of
     * them is added, and the easier form says that one is enough.
     */
    private fun acceptEveryRightAnswer(questions: List<GeneratedQuestion>, random: Random): List<GeneratedQuestion> {
        fun reverse(q: GeneratedQuestion) = q.direction == PhrasedQuestion.DIRECTION_SUBJECT
        fun asked(q: GeneratedQuestion) = if (reverse(q)) q.fact!!.targetId!! else q.fact!!.subjectId
        fun answerId(q: GeneratedQuestion) = if (reverse(q)) q.fact!!.subjectId else q.fact!!.targetId!!
        return questions.groupBy { Triple(asked(it), it.prompt, it.imagePath) }.values.flatMap { group ->
            val answers = group.distinctBy(::answerId)
            if (phraser.oddOnly(group.first().fact!!)) {
                // The known answers are only some of the right ones: never ask for one of them.
                val wording = phraser.oddQuestion(group.first().fact!!, reverse(group.first()))
                val odd = if (wording != null && answers.size >= 3 && group.first().imagePath == null)
                    oddOneOut(group.first(), answers.map(::answerId), wording, ::asked, random) else null
                return@flatMap listOfNotNull(odd)
            }
            if (answers.size < 2) return@flatMap group
            val any = answers.flatMap { it.acceptableAnswers }.distinct()
            val first = answers.first()
            val oddWording = phraser.oddQuestion(first.fact!!, reverse(first))
            val together = !reverse(first) && answers.size <= 3 && first.fact!!.predicate in ASKED_TOGETHER &&
                answers.map { phraser.effectiveType(kb.entitiesById.getValue(answerId(it))) }.distinct().size == 1
            // Naming one of several known answers is too easy: with a wording for it, ask which of
            // these is NOT one of them instead (three right options, one intruder), and keep only
            // the "name them all" form for two or three co-creators.
            if (oddWording != null) {
                val all = if (together) listOf(allRequired(first, answers, random)) else emptyList()
                val odd = if (answers.size >= 3 && first.imagePath == null) oddOneOut(first, answers.map(::answerId), oddWording, ::asked, random) else null
                return@flatMap all + listOfNotNull(odd)
            }
            if (!together) return@flatMap group.map { it.copy(acceptableAnswers = any) }
            group.map { it.copy(acceptableAnswers = any, prompt = "${it.prompt} (une réponse suffit)") } + allRequired(first, answers, random)
        }
    }

    /** The harder form of a question with two or three right answers: all of them are needed. */
    private fun allRequired(first: GeneratedQuestion, answers: List<GeneratedQuestion>, random: Random): GeneratedQuestion {
        val text = answers.joinToString(" et ") { it.answer }
        val options = pairedOptions(first, answers, random)
        return first.copy(
            id = "${first.id}:all", angle = "${first.angle} (toutes)",
            // With whole sets to choose from, the number of answers is plain; typed, it has to be said.
            prompt = if (options != null) first.prompt else "${first.prompt} (${answers.size} réponses)",
            answer = text, acceptableAnswers = emptyList(),
            options = options.orEmpty(), correctIndex = options?.indexOf(text), reveal = null,
            subjectIds = answers.flatMap { it.subjectIds }.distinct(),
            answersNeeded = answers.size, requiredAnswers = answers.map { it.acceptableAnswers }
        )
    }

    /**
     * Four choices for a question that needs all its answers: each choice is a whole set ("Danemark et Suède"),
     * the wrong ones replace one right element or all of them by believable others of the same kind.
     */
    private fun pairedOptions(first: GeneratedQuestion, answers: List<GeneratedQuestion>, random: Random): List<String>? {
        fun reverse(q: GeneratedQuestion) = q.direction == PhrasedQuestion.DIRECTION_SUBJECT
        val entities = answers.map { q -> kb.entitiesById[if (reverse(q)) q.fact!!.subjectId else q.fact!!.targetId!!] ?: return null }
        val anchor = kb.entitiesById[if (reverse(first)) first.fact!!.targetId!! else first.fact!!.subjectId] ?: return null
        val wrong = entities.map { e -> distractors(e, anchor, random, first.fact, limit = 12).filter { " et " !in plainName(it) }.take(4).map(::plainName) }
        if (wrong.any { it.size < 2 }) return null
        val right = answers.map { it.answer }
        val sets = linkedSetOf(right)
        var tries = 0
        while (sets.size < choiceCount && tries++ < 40) {
            val keep = if (tries % 3 == 0) emptyList() else listOf(random.nextInt(right.size))   // 0 = replace every element
            val candidate = right.indices.map { i -> if (i in keep) right[i] else wrong[i].random(random) }
            if (candidate.distinct().size == right.size) sets += candidate
        }
        if (sets.size < choiceCount) return null
        return sets.map { it.joinToString(" et ") }.shuffled(random)
    }

    /**
     * "Which of these is not …": three of the known right answers and one entity that is linked to
     * neither the asked thing nor any of them; the intruder is the answer.
     */
    private fun oddOneOut(
        first: GeneratedQuestion, answerIds: List<String>, prompt: String, askedId: (GeneratedQuestion) -> String, random: Random
    ): GeneratedQuestion? {
        val asked = kb.entitiesById[askedId(first)] ?: return null
        val right = answerIds.distinct().mapNotNull { kb.entitiesById[it] }.shuffled(random).take(choiceCount - 1)
        if (right.size < choiceCount - 1) return null
        val taken = right.map { normalize(plainName(it)) }.toSet()
        // The intruder must be known to stand in this relation elsewhere (a museum with a known other city, a
        // painting with a known other painter); an entity with no known links could still be a right answer.
        val fact = first.fact!!
        val answerIsTarget = first.direction != PhrasedQuestion.DIRECTION_SUBJECT
        val candidates = distractors(right.first(), asked, random, fact, limit = 400).filter {
            normalize(plainName(it)) !in taken && (asked.id in COMPLETE_LISTS || playsSameRole(it, fact, asked, answerIsTarget))
        }
        // "Which of these is not in North America?": a country of a neighbouring continent, not Nepal.
        val near = NEIGHBOURS[asked.id].orEmpty()
        val intruder = candidates.firstOrNull { kb.traitsById[it.id]?.region in near } ?: candidates.firstOrNull() ?: return null
        val shown = plainName(intruder)
        val options = (right.map { plainName(it) } + shown).shuffled(random)
        return first.copy(
            id = "gen:odd:${first.fact!!.predicate}:${askedId(first)}:${first.direction}:${first.fact.role.orEmpty()}",
            angle = "${first.angle} (intrus)", prompt = prompt, answer = shown,
            acceptableAnswers = acceptedAnswers(intruder, shown, shown), options = options, correctIndex = options.indexOf(shown),
            subjectIds = (listOf(asked.id) + right.map { it.id } + intruder.id).distinct(),
            categoryIds = (asked.categoryIds + intruder.categoryIds).distinct(), imagePath = null,
            showsSubjectTitle = mentionsAny(prompt, namesOf(asked)), reveal = null, answersNeeded = 1, requiredAnswers = emptyList()
        )
    }

    /**
     * Name as shown in options and answers. A trailing disambiguation such as "(Botticelli)" on a
     * work or site is dropped: it looks unlike the other options and can give the answer away.
     * People keep theirs ("(attribué)" is information).
     */
    fun plainName(e: KbEntity): String {
        val name = e.displayName
        val trimmed = if (phraser.effectiveType(e) in TITLED_TYPES) name.replace(SUFFIX, "").ifEmpty { name } else name
        // "mont Rainier", "océan Pacifique" read better as options with a capital.
        val french = if (phraser.effectiveType(e) in LOWERCASE_NOUN_TYPES) trimmed.replaceFirstChar { it.uppercase() } else trimmed
        // A work originally in another language is shown as "Original (Français)"; a character as "Français (Original)".
        val original = e.originalTitle?.takeIf { it.isNotBlank() && !it.equals(french, ignoreCase = true) }
        return when {
            original == null -> french
            phraser.isWork(e) -> "$original ($french)"
            else -> "$french ($original)"
        }
    }

    /**
     * What a player may type: the displayed form, the French title, the original title and the
     * stored label, with any disambiguation suffix removed, plus aliases.
     */
    private fun acceptedAnswers(e: KbEntity, shown: String, phrased: String): List<String> {
        val base = (listOf(shown, phrased) + e.acceptedTitles + e.acceptedTitles.map { it.replace(SUFFIX, "").ifEmpty { it } } + e.aliases + listOfNotNull(e.labelEn))
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return (base + familyName(e, shown) + base.flatMap(::abbreviated)).distinct()
    }

    /** How many people of the bank end in each last word: "Trudeau" alone names two of them. */
    private val lastWords: Map<String, Int> by lazy {
        kb.entities.filter { phraser.effectiveType(it) in PERSON_TYPES }
            .mapNotNull { lastWord(plainName(it)) }.groupingBy { normalize(it) }.eachCount()
    }

    private fun lastWord(name: String): String? {
        if ('’' in name || '\'' in name) return null   // "Jeanne d’Arc": "Arc" alone is no answer
        val words = name.trim().split(' ')
        val last = words.last()
        if (words.size < 2 || last.length < 4 || !last.all { it.isLetter() || it == '-' } || last.all { it in "IVXLC" }) return null
        return last
    }

    /** The family name of a person, when nobody else of the bank carries it. */
    private fun familyName(e: KbEntity, shown: String): List<String> {
        if (phraser.effectiveType(e) !in PERSON_TYPES) return emptyList()
        val last = lastWord(shown) ?: return emptyList()
        return if (lastWords[normalize(last)] == 1) listOf(last) else emptyList()
    }

    /** "Saint-Laurent" is typed "St-Laurent" too. */
    private fun abbreviated(name: String): List<String> {
        val short = name.replace(Regex("""\bSaint(e?)\b"""), "St$1")
        return if (short != name) listOf(short) else emptyList()
    }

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
        val REVEAL_ONLY_TYPES = setOf("animal", "dish", "musical-instrument", "natural-phenomenon", "fictional-character")
        const val RIDDLE_CLUES = 4
        val PERSON_TYPES = setOf("person", "political-figure")
        const val NEARBY_LEADERS = 5
        const val ANY_OFFICE = "ruler"
        const val MIN_CLUES = 4
        val NEIGHBOURS = mapOf(
            "north-america" to setOf("south-america"), "south-america" to setOf("north-america"),
            "europe" to setOf("asia", "africa"), "asia" to setOf("europe", "oceania", "africa"),
            "africa" to setOf("europe", "asia"), "oceania" to setOf("asia")
        )
        val YEAR = Regex("""\b(1\d{3}|20\d{2})\b""")
        const val HARD = 0
        const val MEDIUM = 1
        const val EASY = 2
        /** Things named in the plural without an article: "Guerres de l’opium", "Cochons". */
        /** Singular verb after a name -> plural, for [agree]. */
        val PLURAL_VERBS = linkedMapOf(
            " se trouve " to " se trouvent ", " se déroule " to " se déroulent ", " se rattache " to " se rattachent ",
            " fait partie " to " font partie ", " a été " to " ont été ", " a " to " ont ", " est " to " sont ",
            " coule " to " coulent ", " apparaît " to " apparaissent ", " accompagne " to " accompagnent ",
            " représente " to " représentent ", " appartient " to " appartiennent ", " correspond " to " correspondent ",
            " règne " to " règnent ", " porte " to " portent ", " relève " to " relèvent "
        )
        /** Years between the answer and a wrong option beyond which the option is not believable. */
        const val MAX_ERA_GAP = 300
        /** Things whose known answers are all of them (the four presidents of Mount Rushmore): anyone else is an intruder. */
        val COMPLETE_LISTS = setOf("mount-rushmore")
        val PLURAL_PRONE = setOf("event", "animal", "animal-class", "people-group", "invention", "everyday-object", "object", "nickname", "ingredient", "dish", "civilization", "law", "policy")
        val SINGULAR_S = setOf("paris", "corps", "pays", "temps", "bras", "repas", "cours", "souris", "fils", "tennis", "palais", "marais")
        /** Places whose wrong answers come from the same continent; buildings are not: designers work anywhere. */
        val PLACE_TYPES = setOf("city", "river", "landscape", "country", "island", "sea", "lake", "mountain-range", "region", "province", "desert", "valley", "museum")
        val HARD_CLUES = setOf("in_style", "part_of_franchise", "borders", "genre")
        val EASY_CLUES = setOf("capital_of", "nicknamed")
        val ART_NOUNS = mapOf("painting" to "un tableau", "sculpture" to "une sculpture")
        val ART_DATES = setOf("artwork.creation", "building.completed", "construction.start", "inauguration", "design.competition")

        /** Artworks and buildings whose year a general audience can plausibly know. */
        val FAMOUS_WORKS = setOf(
            "the-scream", "the-persistence-of-memory", "guernica", "the-starry-night", "liberty-leading-the-people",
            "impression-sunrise", "sunflowers", "the-great-wave-off-kanagawa", "the-raft-of-the-medusa", "the-kiss-klimt",
            "the-coronation-of-napoleon", "nighthawks", "sagrada-familia", "brooklyn-bridge", "empire-state-building",
            "statue-of-liberty", "christ-the-redeemer"
        )

        /** Dated facts whose exact year is too specialized, but whose decade is a fair question. */
        val DECADE_ONLY_DATES = setOf(
            "national-policy", "persons-case", "military-service-act", "statute-of-westminster-1931",
            "saint-lawrence-seaway", "king-byng-affair", "laurendeau-dunton-commission",
            "the-maple-leaf-forever", "prince-edward-island"
        )

        /** Dated facts not worth a question: a birth year or a short mandate is a specialist's detail. */
        val NOT_ASKED_DATES = setOf("kim-campbell", "elsie-macgill")

        const val THIS_YEAR = 2026
        const val THIS_CENTURY = 21
        /** Dates asked as an exact year even though they are before 1800: dates a general audience knows. */
        val MEMORABLE_YEARS = setOf(476, 800, 1066, 1453, 1492, 1515, 1789)
        val ROMAN = listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")
        val ASKED_TOGETHER = setOf("created_by", "located_in", "set_in")
        val LOWERCASE_NOUN_TYPES = setOf("landscape", "island", "river", "sea", "place", "mountain-range", "genre", "animal", "invention", "event", "policy")
        val TITLED_TYPES = setOf("painting", "sculpture", "building-or-site", "museum", "landscape")
        val NOT_WORD = Regex("""[^\p{L}\p{N}'’]+""")
        val SUFFIX = Regex("""\s*\([^)]*\)\s*$""")
    }
}
