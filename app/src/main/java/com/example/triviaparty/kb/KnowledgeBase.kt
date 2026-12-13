package com.example.triviaparty.kb

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** In-memory view of the seed with the indexes a question generator needs. */
class KnowledgeBase(
    val categories: List<KbCategory>,
    val entities: List<KbEntity>,
    val facts: List<KbFact>,
    val questions: List<KbQuestion>,
    val media: List<KbMedia>,
    val definitions: List<KbDefinition> = emptyList(),
    val hooks: List<KbHook> = emptyList(),
    val titleGroups: List<KbTitleGroup> = emptyList(),
    val riddles: List<KbRiddle> = emptyList(),
    val circles: List<KbCircle> = emptyList(),
    val terms: List<KbTerm> = emptyList(),
    /** Ids of original questions that are picture puzzles (puzzles.json): replayed as written. */
    val puzzles: List<String> = emptyList(),
    /** Optional files that exist but could not be read, found while loading (reported by [validate]). */
    val loadProblems: List<String> = emptyList(),
    val maps: List<KbMap> = emptyList(),
    val traits: List<KbTrait> = emptyList(),
    /** Difficulty (1 to 3) a reviewer gave to a question, by question id (difficulty.json): wins over the generator's guess. */
    val difficulties: Map<String, Int> = emptyMap()
) {
    val entitiesById: Map<String, KbEntity> = entities.associateBy { it.id }
    val categoriesById: Map<String, KbCategory> = categories.associateBy { it.id }
    val questionsById: Map<String, KbQuestion> = questions.associateBy { it.id }
    val factsBySubject: Map<String, List<KbFact>> = facts.groupBy { it.subjectId }

    /** Relations pointing at an entity (reverse lookup: who links to me). */
    val relationsByTarget: Map<String, List<KbFact>> =
        facts.filter { it.isRelation }.groupBy { it.targetId!! }

    /** What a wrong answer has to share with the right one, by entity id. */
    val traitsById: Map<String, KbTrait> = traits.associateBy { it.id }

    private val circleById: Map<String, String> = circles.flatMap { c -> c.members.map { it to c.id } }.toMap()

    /** The [KbCircle] of an entity, if it has one. */
    fun circleOf(id: String): String? = circleById[id]

    private val circleMembers: Map<String, List<String>> = circles.associate { it.id to it.members }

    /** The ids in a circle. */
    fun circleMembers(circleId: String): List<String> = circleMembers[circleId].orEmpty()

    private val nameCounts: Map<String, Int> = entities.filter { it.type != "question-anchor" }
        .groupingBy { nameKey(it) }.eachCount()

    /** True when another thing goes by the same name, so a question has to say which one it means. */
    fun sharesName(e: KbEntity): Boolean = (nameCounts[nameKey(e)] ?: 0) > 1

    /** Display name without a disambiguation suffix, compared the way answers are. */
    fun nameKey(e: KbEntity): String = AnswerMatcher.key(e.displayName.replace(NAME_SUFFIX, ""))

    /** Every entity linked to [id] by any relation, in either direction. */
    fun linkedEntityIds(id: String): Set<String> =
        (factsBySubject[id].orEmpty().mapNotNull { it.targetId } +
            relationsByTarget[id].orEmpty().map { it.subjectId }).toSet()

    /**
     * Integrity problems; an empty list means the seed is consistent. These are the checks
     * the seed's REPORT.md says passed when it was produced.
     */
    fun validate(): List<String> {
        val problems = loadProblems.toMutableList()
        fun duplicates(label: String, ids: List<String>) {
            if (ids.distinct().size != ids.size) problems += "duplicate $label ids"
        }
        duplicates("category", categories.map { it.id })
        duplicates("entity", entities.map { it.id })
        duplicates("question", questions.map { it.id })
        categories.filter { it.parentId != null && it.parentId !in categoriesById }
            .forEach { problems += "category ${it.id}: unknown parent ${it.parentId}" }
        entities.forEach { e ->
            e.categoryIds.filter { it !in categoriesById }.forEach { problems += "entity ${e.id}: unknown category $it" }
        }
        facts.filter { it.subjectId !in entitiesById }.forEach { problems += "fact subject ${it.subjectId} unknown" }
        facts.filter { it.targetId != null && it.targetId !in entitiesById }
            .forEach { problems += "fact ${it.subjectId} -> unknown target ${it.targetId}" }
        questions.forEach { q ->
            q.subjectIds.filter { it !in entitiesById }.forEach { problems += "question ${q.id}: unknown subject $it" }
            q.categoryIds.filter { it !in categoriesById }.forEach { problems += "question ${q.id}: unknown category $it" }
            if (q.difficulty != null && q.difficulty !in 0..5) problems += "question ${q.id}: difficulty out of range"
            q.presentations.filter { it.kind == "multipleChoice" }.forEach { p ->
                val index = p.correctOptionIndex
                if (index == null || index !in p.options.indices) problems += "question ${q.id}: bad correctOptionIndex"
            }
        }
        media.forEach { m ->
            if (m.subjectId !in entitiesById) problems += "media ${m.path}: unknown subject ${m.subjectId}"
            m.questionIds.filter { it !in questionsById }.forEach { problems += "media ${m.path}: unknown question $it" }
        }
        maps.forEach { m ->
            m.regions.forEach { r ->
                if (r.id !in entitiesById) problems += "map ${m.id}: region of unknown entity ${r.id}"
                (r.neighbours + r.towards.values).filter { it !in entitiesById }.forEach { problems += "map ${m.id}: ${r.id} has unknown neighbour $it" }
            }
            if (m.regions.map { it.id }.distinct().size != m.regions.size) problems += "map ${m.id}: duplicate regions"
        }
        entities.filter { it.labelEn == null && !PLACEHOLDER_ID.containsMatchIn(it.id) }
            .forEach { problems += "entity ${it.id} has no English name" }
        entities.filter { it.labelEn != null }.forEach { e ->
            val s = slugOf(e.labelEn!!)
            if (e.id != s && !e.id.startsWith("$s-")) problems += "entity ${e.id}: id does not come from its English name \"${e.labelEn}\""
        }
        entities.filter { it.labelEn != null }.groupBy { slugOf(it.labelEn!!) to it.type }.filter { it.value.size > 1 }
            .forEach { (key, same) -> problems += "same English name and type ${key.first}/${key.second}: ${same.joinToString { it.id }}" }
        hooks.forEach { h ->
            h.about.filter { it !in entitiesById }.forEach { problems += "hook ${h.id}: unknown entity $it" }
            if (h.wrong.size < 3) problems += "hook ${h.id}: fewer than three wrong options"
            if (h.answer in h.wrong) problems += "hook ${h.id}: the answer is also a wrong option"
        }
        if (hooks.map { it.id }.distinct().size != hooks.size) problems += "hooks: duplicate ids"
        definitions.filter { it.id !in entitiesById }.forEach { problems += "definition of unknown entity ${it.id}" }
        riddles.filter { it.id !in entitiesById }.forEach { problems += "riddle of unknown entity ${it.id}" }
        val questionIds = questions.map { it.id }.toSet()
        riddles.flatMap { it.covers }.filter { it !in questionIds }.forEach { problems += "riddle covers unknown question $it" }
        circles.forEach { c -> c.members.filter { it !in entitiesById }.forEach { problems += "circle ${c.id}: unknown $it" } }
        terms.flatMap { listOf(it.leader, it.country) }.distinct().filter { it !in entitiesById }.forEach { problems += "term: unknown $it" }
        puzzles.filter { id -> questions.none { it.id == id && puzzlePresentation(it) != null } }.forEach { problems += "puzzle: no picture for $it" }
        titleGroups.forEach { g -> (g.members + g.intruders).filter { it !in entitiesById }.forEach { problems += "title group ${g.id}: unknown $it" } }
        return problems
    }

    companion object {
        /** The generated ids of answers that are no thing ("a-question-anchor-1"). */
        private val PLACEHOLDER_ID = Regex("-question-anchor-\\d+$")

        /** The id an English name gives: lower case, no accents, no apostrophes, words joined by hyphens. */
        fun slugOf(name: String): String =
            java.text.Normalizer.normalize(name.replace("’", "").replace("'", "").lowercase(), java.text.Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "").replace("&", " and ").replace(Regex("[^a-z0-9]+"), "-").trim('-')

        private val json = Json { ignoreUnknownKeys = true }
        /** A trailing "(Botticelli)" on a stored name. */
        private val NAME_SUFFIX = Regex("""\s*\([^)]*\)\s*$""")

        /** Parses the five seed files; [read] returns a file's text by name (e.g. from assets/kb-seed). */
        fun fromSeed(read: (String) -> String): KnowledgeBase {
            val names = nameOverrides(read)
            val dropped = droppedIds(read)
            val mediaSubjects = mediaSubjects(read)
            val merged = merges(read)
            val removed = removedFacts(read).map(::factKey).toSet()
            fun target(id: String) = merged[id] ?: id

            val all = (json.decodeFromString(ListSerializer(KbEntity.serializer()), read("entities.json")) + extraEntities(read))
                .filter { it.id !in dropped }
            val duplicates = all.filter { it.id in merged }.groupBy { target(it.id) }
            val entities = all.filter { it.id !in merged }.map { entity ->
                // A merged duplicate hands its names and categories to the entity that stays.
                val same = duplicates[entity.id].orEmpty()
                val e = if (same.isEmpty()) entity else entity.copy(
                    aliases = (entity.aliases + same.flatMap { it.acceptedTitles + it.aliases }).distinct(),
                    categoryIds = (entity.categoryIds + same.flatMap { it.categoryIds }).distinct()
                )
                // Reviewed names (names.json, optional) overlay the seed without editing it.
                val n = names[e.id] ?: return@map e
                e.copy(
                    type = n.type?.takeIf { it.isNotBlank() } ?: e.type,
                    // "-" in names.json means "no article" (a blank value means "unchanged").
                    article = n.article?.takeIf { it.isNotBlank() }?.let { if (it == "-") "" else it } ?: e.article,
                    kind = n.kind ?: e.kind,
                    labelFr = n.labelFr?.takeIf { it.isNotBlank() } ?: e.labelFr,
                    originalTitle = n.originalTitle?.takeIf { it.isNotBlank() } ?: e.originalTitle,
                    originalLanguage = n.originalLanguage?.takeIf { it.isNotBlank() } ?: e.originalLanguage,
                    revealName = n.revealName?.takeIf { it.isNotBlank() } ?: e.revealName,
                    aliases = (e.aliases.filter { it !in n.removeAliases } + n.aliases.flatMap { NamePattern.expand(it) }).distinct()
                )
            }
            val facts = (json.decodeFromString(ListSerializer(KbFact.serializer()), read("facts.json")) + extraFacts(read))
                .filter { factKey(it) !in removed && it.subjectId !in dropped && it.targetId !in dropped }
                .map { it.copy(subjectId = target(it.subjectId), targetId = it.targetId?.let(::target)) }
                // One row per statement; when two rows say the same thing, the one naming a role wins.
                .groupBy { if (it.isRelation) factKey(it) else it }
                .values.map { same -> same.firstOrNull { !it.role.isNullOrBlank() } ?: same.first() }

            val questions = json.decodeFromString(ListSerializer(KbQuestion.serializer()), read("questions.json"))
                .map { q -> q.copy(subjectIds = q.subjectIds.filter { it !in dropped }.map(::target).distinct()) }
            val loadProblems = mutableListOf<String>()
            val puzzles = puzzles(read, loadProblems)
            // A rebus drawn for "Arc-en-ciel" is not a picture of any rainbow, or of the character of that name.
            val puzzleImages = questions.filter { it.id in puzzles }.mapNotNull { puzzlePresentation(it)?.imageUrl }.toSet()

            val excluded = mediaOverlay(read).filter { it.excluded != null }.map { it.path }.toSet()

            return KnowledgeBase(
                categories = json.decodeFromString(ListSerializer(KbCategory.serializer()), read("categories.json")),
                entities = entities,
                facts = facts,
                questions = questions,
                media = json.decodeFromString(ListSerializer(KbMedia.serializer()), read("media.json"))
                    .map { m -> m.copy(subjectId = target(mediaSubjects[m.path] ?: m.subjectId)) }
                    .filter { it.subjectId !in dropped && it.path !in puzzleImages && it.path !in excluded },
                definitions = definitions(read).filter { it.id !in dropped }.map { it.copy(id = target(it.id)) },
                hooks = optionalList(read, "hooks.json", KbHook.serializer(), loadProblems).map { h ->
                    h.copy(about = h.about.filter { it !in dropped }.map(::target))
                },
                titleGroups = titleGroups(read).map { g ->
                    g.copy(members = g.members.filter { it !in dropped }.map(::target), intruders = g.intruders.filter { it !in dropped }.map(::target))
                },
                riddles = riddles(read).filter { it.id !in dropped }.map { it.copy(id = target(it.id), exclude = it.exclude.map(::target)) },
                circles = circles(read).map { c -> c.copy(members = c.members.filter { it !in dropped }.map(::target)) },
                terms = terms(read, loadProblems).filter { it.leader !in dropped && it.country !in dropped }
                    .map { it.copy(leader = target(it.leader), country = target(it.country)) },
                puzzles = puzzles,
                loadProblems = loadProblems,
                maps = maps(read, loadProblems),
                traits = traits(read, loadProblems).filter { it.id !in dropped }.map { it.copy(id = target(it.id)) }.distinctBy { it.id },
                difficulties = runCatching { json.decodeFromString(MapSerializer(String.serializer(), Int.serializer()), read("difficulty.json")) }
                    .getOrDefault(emptyMap())
            )
        }

        /** Traits of people, characters and places (traits.json and traits_geo.json, optional); a row of the second adds to the first. */
        private fun traits(read: (String) -> String, problems: MutableList<String>): List<KbTrait> =
            (optionalList(read, "traits.json", KbTrait.serializer(), problems) + optionalList(read, "traits_geo.json", KbTrait.serializer(), problems))
                .groupBy { it.id }.values.map { rows ->
                    rows.reduce { a, b -> KbTrait(a.id, a.gender ?: b.gender, a.year ?: b.year, a.role ?: b.role, a.country ?: b.country, a.region ?: b.region) }
                }

        /** Clues describing common things (definitions.json, optional). */
        private fun definitions(read: (String) -> String): List<KbDefinition> =
            runCatching { json.decodeFromString(ListSerializer(KbDefinition.serializer()), read("definitions.json")) }
                .getOrDefault(emptyList())


        /** The presentation of a puzzle question that carries its picture. */
        fun puzzlePresentation(question: KbQuestion): KbPresentation? =
            question.presentations.firstOrNull { it.kind == "textAnswer" && !it.imageUrl.isNullOrBlank() }

        /** Picture puzzles kept from the original questions (puzzles.json, optional). */
        /** Maps of countries, states and provinces (maps.json, optional). */
        private fun maps(read: (String) -> String, problems: MutableList<String>): List<KbMap> {
            val text = runCatching { read("maps.json") }.getOrNull() ?: return emptyList()
            return runCatching { json.decodeFromString(KbMaps.serializer(), text).maps }
                .getOrElse { problems += "maps.json does not parse: ${it.message?.lineSequence()?.firstOrNull()}"; emptyList() }
        }

        private fun puzzles(read: (String) -> String, problems: MutableList<String>): List<String> =
            optionalList(read, "puzzles.json", String.serializer(), problems)

        /** A missing optional file is empty; one that exists but does not parse is a problem, not silence. */
        private fun <T> optionalList(read: (String) -> String, name: String, item: kotlinx.serialization.KSerializer<T>, problems: MutableList<String>): List<T> {
            val text = runCatching { read(name) }.getOrNull() ?: return emptyList()
            return runCatching { json.decodeFromString(ListSerializer(item), text) }
                .getOrElse { problems += "$name does not parse: ${it.message?.lineSequence()?.firstOrNull()}"; emptyList() }
        }

        /** Years in office and period questions (terms.json, optional). */
        private fun terms(read: (String) -> String, problems: MutableList<String>): List<KbTerm> =
            optionalList(read, "terms.json", KbTerm.serializer(), problems)

        /** Finer groups of people and characters (circles.json, optional). */
        private fun circles(read: (String) -> String): List<KbCircle> =
            runCatching { json.decodeFromString(ListSerializer(KbCircle.serializer()), read("circles.json")) }
                .getOrDefault(emptyList())

        /** "Qui suis-je ?" clues (riddles.json, optional). */
        private fun riddles(read: (String) -> String): List<KbRiddle> =
            runCatching { json.decodeFromString(ListSerializer(KbRiddle.serializer()), read("riddles.json")) }
                .getOrDefault(emptyList())

        /** Titles sharing something (title_groups.json, optional). */
        private fun titleGroups(read: (String) -> String): List<KbTitleGroup> =
            runCatching { json.decodeFromString(ListSerializer(KbTitleGroup.serializer()), read("title_groups.json")) }
                .getOrDefault(emptyList())

        /** What makes two fact rows the same statement (role and source aside). */
        private fun factKey(f: KbFact) = listOf(f.subjectId, f.predicate, f.targetId, f.value, f.year)

        /** Duplicate entities (merged.json, optional): id that disappears -> id that stays. */
        private fun merges(read: (String) -> String): Map<String, String> =
            runCatching { json.decodeFromString(ListSerializer(KbMerge.serializer()), read("merged.json")) }
                .getOrDefault(emptyList()).associate { it.from to it.into }

        /** Wrong seed facts (facts_removed.json, optional); the seed file is never edited. */
        private fun removedFacts(read: (String) -> String): List<KbFact> =
            runCatching { json.decodeFromString(ListSerializer(KbFact.serializer()), read("facts_removed.json")) }
                .getOrDefault(emptyList())

        /**
         * Images that were attached to the answer of a question instead of the thing photographed
         * (media_subjects.json, optional): path -> the entity the image actually shows.
         */
        private fun mediaOverlay(read: (String) -> String): List<KbMediaSubject> =
            runCatching { json.decodeFromString(ListSerializer(KbMediaSubject.serializer()), read("media_subjects.json")) }
                .getOrDefault(emptyList())

        private fun mediaSubjects(read: (String) -> String): Map<String, String> =
            mediaOverlay(read).associate { it.path to it.subjectId }

        /** Entities added on top of the seed (entities_extra.json, optional), e.g. creators the facts refer to. */
        private fun extraEntities(read: (String) -> String): List<KbEntity> =
            listOf("entities_extra.json", "entities_geo.json").flatMap { name ->
                runCatching { json.decodeFromString(ListSerializer(KbEntity.serializer()), read(name)) }.getOrDefault(emptyList())
            }

        /** Facts added on top of the seed (facts_extra.json, optional); the seed file is never edited. */
        private fun extraFacts(read: (String) -> String): List<KbFact> =
            listOf("facts_extra.json", "facts_geo.json").flatMap { name ->
                runCatching { json.decodeFromString(ListSerializer(KbFact.serializer()), read(name)) }.getOrDefault(emptyList())
            }

        /** Entities removed from the lab (dropped.json, optional): answers that are sentences, not things. */
        private fun droppedIds(read: (String) -> String): Set<String> =
            runCatching { json.decodeFromString(ListSerializer(String.serializer()), read("dropped.json")) }
                .getOrDefault(emptyList()).toSet()

        private fun nameOverrides(read: (String) -> String): Map<String, KbNameOverride> =
            listOf("names.json", "names_geo.json").flatMap { name ->
                runCatching { json.decodeFromString(ListSerializer(KbNameOverride.serializer()), read(name)) }.getOrDefault(emptyList())
            }.groupBy { it.id }.mapValues { (_, rows) -> rows.reduce { a, b ->
                // A row of names_geo.json adds to the reviewed row of the same entity; it never replaces a reviewed name.
                a.copy(type = a.type ?: b.type, aliases = (a.aliases + b.aliases).distinct(), labelFr = a.labelFr ?: b.labelFr,
                    article = a.article ?: b.article)
            } }

        /** Loads the seed bundled with the app. */
        fun fromAssets(context: android.content.Context): KnowledgeBase =
            fromSeed { name ->
                context.assets.open("kb-seed/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
    }
}
