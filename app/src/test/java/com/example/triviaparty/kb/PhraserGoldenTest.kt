package com.example.triviaparty.kb

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Compares the Kotlin phraser with the output of the reference Python (tools/phrase.py) for
 * every relation in the seed plus the proposed relations (src/test/resources/kb/phrasing-golden.json).
 * The Python output was checked against Pierre's exemples_formulation.xlsx (374/374 rows).
 */
class PhraserGoldenTest {
    @Serializable
    private data class GoldenCase(val r: KbFact, val out: List<List<String>>)

    @Serializable
    private data class Golden(val extraEntities: List<KbEntity>, val cases: List<GoldenCase>)

    private val json = Json { ignoreUnknownKeys = true }
    private val assets = File("src/main/assets/kb-seed")
    private val golden: Golden by lazy {
        json.decodeFromString(Golden.serializer(), File("src/test/resources/kb/phrasing-golden.json").readText(Charsets.UTF_8))
    }
    private val entities: Map<String, KbEntity> by lazy {
        // The reference Python knows the raw seed only, so the review overlays are left out here.
        val overlays = setOf("names.json", "merged.json", "facts_removed.json", "dropped.json", "entities_extra.json", "facts_extra.json",
            "entities_geo.json", "names_geo.json", "facts_geo.json")
        val kb = KnowledgeBase.fromSeed { if (it in overlays) "[]" else File(assets, it).readText(Charsets.UTF_8) }
        kb.entitiesById + golden.extraEntities.associateBy { it.id }
    }
    private val phraser: Phraser by lazy {
        Phraser(PhrasingRules.parse(File(assets, "phrasing.json").readText(Charsets.UTF_8))) { entities[it] }
    }

    @Test
    fun everyGoldenCaseMatchesThePythonReference() {
        val mismatches = mutableListOf<String>()
        golden.cases.forEach { case ->
            val actual = phraser.questions(case.r).map { listOf(it.direction, it.question, it.answer) }
            if (actual != case.out) mismatches += "${case.r}\n  expected ${case.out}\n  actual   $actual"
        }
        assertEquals("mismatches:\n" + mismatches.take(8).joinToString("\n"), 0, mismatches.size)
        assertTrue(golden.cases.sumOf { it.out.size } > 1800)
    }

    @Test
    fun spotChecksOfFrenchWording() {
        val fact = KbFact(subjectId = "the-scream", predicate = "created_by", targetId = "edvard-munch", role = "painter")
        val asked = phraser.questions(fact)
        // "Le Cri" is flagged ambiguousTitle, so only the subject-asking direction is produced.
        assertEquals(listOf(PhrasedQuestion.DIRECTION_SUBJECT), asked.map { it.direction })
        assertEquals("Quel tableau a été peint par Edvard Munch ?", asked.single().question)
    }
}
