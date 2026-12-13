package com.example.triviaparty.kb

import kotlinx.serialization.Serializable

/**
 * Experimental knowledge base ("lab"). Independent of the classic question bank:
 * nothing here is read by the classic game, and the classic files are never modified.
 * Shapes mirror game-library/kb-seed (see HANDOFF.md there).
 */

@Serializable
data class KbCategory(val id: String, val label: String, val parentId: String? = null)

@Serializable
data class KbEntity(
    val id: String,
    val type: String,
    val label: String,
    val labelFr: String? = null,
    val article: String? = null,
    val aliases: List<String> = emptyList(),
    val categoryIds: List<String> = emptyList(),
    val verified: Boolean = false,
    val qualifier: String? = null,
    val ambiguousTitle: Boolean = false,
    /** Title in the work's original language when that is not French (e.g. an English film). */
    val originalTitle: String? = null,
    val originalLanguage: String? = null,
    /** Full name shown when the answer is revealed (e.g. "Autruche d'Afrique"); [displayName] is the core a player must give. */
    val revealName: String? = null,
    /**
     * What this thing is when the default word for its type is wrong, with its indefinite article
     * ("une fresque", "une estampe"); empty for no word at all.
     */
    val kind: String? = null,
    /**
     * English name, the one the id is made from (see [slugOf]): the keys of the knowledge base are English so the same
     * thing cannot be stored twice under two languages. Null only for the placeholders of questions whose answer is no thing.
     */
    val labelEn: String? = null
) {
    /**
     * Every title a player may type for this entity: French, original and the stored label.
     * Aliases are separate (see [aliases]).
     */
    val acceptedTitles: List<String>
        get() = listOfNotNull(displayName, revealName, originalTitle, label, labelFr).filter { it.isNotBlank() }.distinct()

    /** French display name; falls back to the stored label. */
    val displayName: String get() = labelFr?.takeIf { it.isNotEmpty() } ?: label
}

/**
 * One fact row: a relation (targetId), a value fact (value) or a dated fact (year).
 * A fact is identified by subject + predicate + target/value, so it has no id of its own.
 */
/**
 * A reviewed name for an entity (assets/kb-seed/names.json, optional). Filled from the review
 * sheet noms_a_completer.csv; blank fields leave the seed value unchanged.
 */
@Serializable
data class KbNameOverride(
    val id: String,
    val labelFr: String? = null,
    val originalTitle: String? = null,
    val originalLanguage: String? = null,
    /** Extra accepted answers; patterns like "Tortue [verte] [de mer/marine]" are expanded (see NamePattern). */
    val aliases: List<String> = emptyList(),
    val revealName: String? = null,
    /** Corrected type, for an answer stored as a placeholder (e.g. "country"). */
    val type: String? = null,
    /** French article used in questions when the name is stored without it. */
    val article: String? = null,
    /** See [KbEntity.kind]. */
    val kind: String? = null,
    /** Seed aliases that accept a wrong answer, matched exactly. */
    val removeAliases: List<String> = emptyList()
)

/** Overlay row (merged.json): [from] is the same thing as [into]; everything about it moves there. */
@Serializable
data class KbMerge(val from: String, val into: String)

/**
 * Written clues that identify a thing ("Quel dessert italien ... ?"), for answers that are common
 * things and concepts, which no relation describes. [group] narrows the wrong options (insects for
 * an insect); [exclude] lists entities that would also fit a clue.
 */
@Serializable
data class KbDefinition(
    val id: String,
    val clues: List<String> = emptyList(),
    val group: String? = null,
    val exclude: List<String> = emptyList(),
    /** Wrong options written by hand (three or more), for a clue whose answer no other entity resembles. */
    val wrong: List<String> = emptyList()
)

/**
 * A question built on a "hook" (hooks.json): two things that share a name, a title that lies about a number, a
 * city named after someone. Hooks are found by the review (see game-library/kb-seed/review) and written down
 * once; [pattern] says which template of the generator they belong to. [wrong] are three or more options of
 * the same kind as the [answer]; [note] is the twist, shown with the answer; [about] are the entities involved.
 */
@Serializable
data class KbHook(
    val id: String,
    val pattern: String,
    val prompt: String,
    val answer: String,
    val wrong: List<String>,
    val accept: List<String> = emptyList(),
    val about: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
    val note: String? = null,
    /** 1 easy, 2 medium, 3 hard. */
    val difficulty: Int = 2
)

/**
 * People or characters a player would hesitate between (circles.json): composers, comic heroes,
 * Roman gods. Wrong options come from the answer's circle first.
 */
@Serializable
data class KbCircle(val id: String, val members: List<String>)

/**
 * When someone led a country (terms.json), with one question about a period that picks them out.
 * A country with several known leaders cannot be asked "who led it": every other leader is right
 * too. [spans] are the years in office (9999 while still there), [asked] the years the [prompt]
 * covers; only leaders absent during those years can be wrong options.
 */
@Serializable
data class KbTerm(
    val leader: String,
    val country: String,
    val office: String,
    val spans: List<List<Int>>,
    val asked: List<Int>,
    val prompt: String
) {
    fun overlaps(years: List<Int>): Boolean = spans.any { it[0] <= years[1] && it[1] >= years[0] }
}

/**
 * Clues for "Qui suis-je ?" (riddles.json), in the first person. [hard], [medium] and [easy] join
 * the thing's pool, from which a question draws a few, hardest first. [fixed] is instead a complete
 * list in its own order (copied from the original questions). [group] and [exclude] steer the wrong
 * options, as in [KbDefinition].
 */
@Serializable
data class KbRiddle(
    val id: String,
    val hard: List<String> = emptyList(),
    val medium: List<String> = emptyList(),
    val easy: List<String> = emptyList(),
    val fixed: List<String> = emptyList(),
    val group: String? = null,
    val exclude: List<String> = emptyList(),
    /** True for a thing too obscure to be drawn from relations alone; only its written clues are asked. */
    val noDraw: Boolean = false,
    /** Original question ids whose content these clues take over, though the answer or angle differs. */
    val covers: List<String> = emptyList()
)

/**
 * Works whose titles share something ("an animal"), asked as "which of these titles does not":
 * three [members] and one of [intruders], works known not to share it.
 */
@Serializable
data class KbTitleGroup(val id: String, val prompt: String, val members: List<String>, val intruders: List<String>)

@Serializable
data class KbFact(
    val subjectId: String,
    val predicate: String,
    val targetId: String? = null,
    val role: String? = null,
    val value: String? = null,
    val year: Int? = null,
    val yearEnd: Int? = null,
    val approximate: Boolean = false,
    val sourceUrl: String? = null
) {
    val isRelation: Boolean get() = targetId != null
    val isDated: Boolean get() = year != null
}

/**
 * One region of a map (maps.json): a country, a state or a province, linked to its entity by [id].
 * The forms ([det] "le Kenya", [a] "au Kenya", [de] "du Kenya") are ready for a sentence; [tier] is
 * "known" for regions asked on their own ("Quel est ce pays ?"). Neighbours and directions are
 * computed from the borders when the map is built: [towards] gives the one neighbour clearly to
 * the north, east, south or west, when there is exactly one. [centre] and [label] are points on the
 * map; [tiny] regions are circled when shown.
 */
@Serializable
data class KbMapRegion(
    val id: String, val name: String, val det: String, val a: String, val de: String,
    val tier: String = "other", val landlocked: Boolean = false, val island: Boolean = false,
    val subregion: String = "", val neighbours: List<String> = emptyList(),
    val towards: Map<String, String> = emptyMap(), val centre: List<Int> = emptyList(),
    val label: List<Int> = emptyList(), val tiny: Boolean = false
)

/** A map (an SVG in assets/kb-seed/maps) whose [regions] are paths with the region's entity id as id. [kind]: pays, etat or province. */
@Serializable
data class KbMap(val id: String, val label: String, val kind: String, val svg: String, val width: Int, val height: Int, val regions: List<KbMapRegion>)

/**
 * What a wrong answer must share with the right one (traits.json, traits_geo.json): a queen is not
 * offered among kings, a river among rivers of the same continent. Any field may be missing.
 */
@Serializable
data class KbTrait(
    val id: String,
    /** "f" or "m". */
    val gender: String? = null,
    /** Approximate birth year, negative before our era. */
    val year: Int? = null,
    /** "heros", "monstre" or "bete" for mythological figures. */
    val role: String? = null,
    /** Entity id of the country. */
    val country: String? = null,
    /** Entity id of the continent. */
    val region: String? = null
)

@Serializable
data class KbMaps(val maps: List<KbMap> = emptyList())

/** What a map question shows: the map, the regions to colour, and letters standing on regions. */
data class MapPrompt(val mapId: String, val highlight: List<String> = emptyList(), val letters: Map<String, String> = emptyMap())

/** The ways the game can uncover a picture. */
object RevealEffect {
    /** The ways the game can uncover a picture; one is drawn per round, never per picture. */
    val ALL = listOf("PIXELATE", "BLUR", "UNCOVER", "SHUFFLE")
    const val STEPS = 6
}

/** Pictures sharing one visible [hint] (a category) and the single effect they share in a game. */
data class PictureRound(val hint: String, val effect: String, val steps: Int, val questions: List<GeneratedQuestion>)

@Serializable
data class KbPresentation(
    val kind: String,
    val answerMode: String,
    val prompt: String? = null,
    val clues: List<String> = emptyList(),
    val options: List<String> = emptyList(),
    val correctOptionIndex: Int? = null,
    val imageUrl: String? = null,
    val imageRevealMode: String? = null,
    val imageRevealSteps: Int? = null,
    val acceptableAnswers: List<String> = emptyList(),
    val allowFuzzyMatch: Boolean = false
)

@Serializable
data class KbQuestion(
    val id: String,
    val topics: List<String> = emptyList(),
    val subjectIds: List<String> = emptyList(),
    val categoryIds: List<String> = emptyList(),
    val prompt: String,
    val answers: List<String> = emptyList(),
    /** Pierre's own 0-5 rating; null = never rated. */
    val difficulty: Int? = null,
    val explanation: String? = null,
    val presentations: List<KbPresentation> = emptyList()
)

@Serializable
data class KbMedia(val path: String, val subjectId: String, val questionIds: List<String> = emptyList())

/** Overlay row (media_subjects.json): the image at [path] actually shows [subjectId]. [excluded] (with the reason) keeps a picture out of every question until it is replaced or cropped. */
@Serializable
data class KbMediaSubject(val path: String, val subjectId: String, val excluded: String? = null)
