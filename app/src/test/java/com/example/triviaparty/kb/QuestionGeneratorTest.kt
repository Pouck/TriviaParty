package com.example.triviaparty.kb

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.random.Random

class QuestionGeneratorTest {
    private val assets = File("src/main/assets/kb-seed")
    private val rules by lazy { PhrasingRules.parse(File(assets, "phrasing.json").readText(Charsets.UTF_8)) }
    private val kb by lazy { KnowledgeBase.fromSeed { File(assets, it).readText(Charsets.UTF_8) } }
    private val generator by lazy { QuestionGenerator(kb, Phraser(rules) { kb.entitiesById[it] }) }

    private fun small(entities: List<KbEntity>, facts: List<KbFact>): Pair<KnowledgeBase, QuestionGenerator> {
        val base = KnowledgeBase(emptyList(), entities, facts, emptyList(), emptyList())
        return base to QuestionGenerator(base, Phraser(rules) { base.entitiesById[it] })
    }

    @Test
    fun seedGeneratesQuestionsInBothDirectionsWithoutDuplicatesInOptions() {
        val all = generator.generateAll(Random(1))
        assertTrue("generated ${all.size}", all.size > 300)
        assertEquals(all.size, all.map { it.id }.distinct().size)
        assertTrue(all.any { it.direction == PhrasedQuestion.DIRECTION_TARGET })
        assertTrue(all.any { it.direction == PhrasedQuestion.DIRECTION_SUBJECT })
        all.filter { it.isMultipleChoice }.forEach { q ->
            assertEquals(q.id, 4, q.options.size)
            assertEquals(q.id, 4, q.options.map { it.lowercase() }.distinct().size)
            assertEquals(q.id, q.answer, q.options[q.correctIndex!!])
        }
    }

    @Test
    fun noWrongOptionIsLinkedToTheAnswerOrTheAskedEntity() {
        val offenders = mutableListOf<String>()
        generator.generateAll(Random(2)).filter { it.isMultipleChoice }.forEach { q ->
            val asked = if (q.direction == PhrasedQuestion.DIRECTION_TARGET) q.fact.subjectId else q.fact.targetId!!
            val answerId = if (q.direction == PhrasedQuestion.DIRECTION_TARGET) q.fact.targetId!! else q.fact.subjectId
            val linked = kb.linkedEntityIds(asked) + kb.linkedEntityIds(answerId) + asked + answerId
            q.options.forEachIndexed { i, text ->
                if (i != q.correctIndex && kb.entities.any { it.displayName == text && it.id in linked }) offenders += "${q.id}: $text"
            }
        }
        assertTrue(offenders.take(5).toString(), offenders.isEmpty())
    }

    @Test
    fun disambiguationSuffixesNeverAppearInAnswersOrOptions() {
        val all = generator.generateAll(Random(4))
        val leaks = all.flatMap { q -> (q.options + q.answer).filter { Regex("""\([^)]*\)$""").containsMatchIn(it) && !it.contains("attribué") }.map { "${q.id}: $it" } }
        assertTrue(leaks.take(5).toString(), leaks.isEmpty())
        val venus = all.first { it.fact.subjectId == "the-birth-of-venus-by-sandro-botticelli" || it.fact.targetId == "the-birth-of-venus-by-sandro-botticelli" }
        assertTrue(venus.acceptableAnswers.any { it == "La Naissance de Vénus" } || venus.answer != "La Naissance de Vénus (Botticelli)")
    }

    @Test
    fun ambiguousTitleIsAskedOnlyWithTheImageShown() {
        val all = generator.generateAll(Random(6))
        val venusAsks = all.filter { it.fact.subjectId == "the-birth-of-venus-by-sandro-botticelli" && it.fact.predicate == "created_by" }
        // No question puts the ambiguous title in the prompt...
        assertTrue(venusAsks.none { it.direction == PhrasedQuestion.DIRECTION_TARGET })
        // ...but the image variant exists, names no title, and carries the image to show.
        val image = venusAsks.single { it.direction == PhrasedQuestion.DIRECTION_TARGET_IMAGE }
        assertEquals("Qui a peint ce tableau ?", image.prompt)
        assertNotNull(image.imagePath)
        assertFalse(image.prompt.contains("Vénus"))
        assertEquals("Sandro Botticelli", image.answer)
        // Questions that show their title never carry an image requirement.
        assertTrue(all.filter { it.direction != PhrasedQuestion.DIRECTION_TARGET_IMAGE }.all { it.imagePath == null })
    }

    @Test
    fun imageQuestionsNeverNameTheWorkAndTitleQuestionsAreFlagged() {
        val all = generator.generateAll(Random(8))
        val images = all.filter { it.imagePath != null }
        assertTrue(images.isNotEmpty())
        images.forEach { assertFalse(it.id, it.showsSubjectTitle) }
        // Asking with the title shown is flagged so the game never pairs it with that work's image.
        val titled = all.filter { it.direction == PhrasedQuestion.DIRECTION_TARGET && it.fact.predicate == "created_by" }
        assertTrue(titled.isNotEmpty())
        titled.forEach { assertTrue(it.id, it.showsSubjectTitle) }
    }

    @Test
    fun imageQuestionIsDroppedWhenItsAnswerWouldSpoilTheTitle() {
        val base = KnowledgeBase(
            emptyList(),
            listOf(
                KbEntity("work", "painting", "Rembrandt", ambiguousTitle = true),
                KbEntity("painter", "person", "Rembrandt")
            ),
            listOf(KbFact("work", "created_by", "painter", role = "painter")),
            emptyList(),
            listOf(KbMedia("media/x.jpg", "work"))
        )
        val gen = QuestionGenerator(base, Phraser(rules) { base.entitiesById[it] })
        assertTrue(gen.generate(base.facts.first(), Random(1)).none { it.imagePath != null })
    }

    @Test
    fun fallsBackToWrittenAnswerWhenTooFewCandidates() {
        val (base, gen) = small(
            listOf(KbEntity("a", "person", "Alice"), KbEntity("b", "person", "Bob"), KbEntity("w", "painting", "Work")),
            listOf(KbFact("w", "created_by", "a", role = "painter"))
        )
        val questions = gen.generate(base.facts.first(), Random(3))
        assertTrue(questions.isNotEmpty())
        questions.forEach { assertFalse(it.isMultipleChoice); assertNull(it.correctIndex) }
    }

    @Test
    fun distractorsPreferTheSameFranchise() {
        fun character(id: String) = KbEntity(id, "fictional-character", id)
        val ids = listOf("hero", "same1", "same2", "same3", "far1", "far2", "far3")
        val franchiseOf = mapOf("hero" to "fr1", "same1" to "fr1", "same2" to "fr1", "same3" to "fr1",
            "far1" to "fr2", "far2" to "fr2", "far3" to "fr2")
        val (base, gen) = small(
            ids.map(::character) + listOf(KbEntity("fr1", "franchise", "F1"), KbEntity("fr2", "franchise", "F2")),
            franchiseOf.map { (c, f) -> KbFact(c, "part_of_franchise", f) }
        )
        repeat(10) { seed ->
            // Asked about an unrelated anchor so only franchise closeness decides.
            val picked = gen.distractors(base.entitiesById.getValue("hero"), KbEntity("x", "person", "X"), Random(seed))
            assertEquals(3, picked.size)
            assertTrue(picked.map { it.id }.toString(), picked.all { it.id.startsWith("same") })
        }
    }
}
