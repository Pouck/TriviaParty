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
    val kind: String? = null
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

/** Overlay row (media_subjects.json): the image at [path] actually shows [subjectId]. */
@Serializable
data class KbMediaSubject(val path: String, val subjectId: String)
