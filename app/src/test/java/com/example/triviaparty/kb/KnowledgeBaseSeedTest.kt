package com.example.triviaparty.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Loads the bundled seed straight from app/src/main/assets/kb-seed (unit-test working dir is app/). */
class KnowledgeBaseSeedTest {
    private val kb: KnowledgeBase by lazy {
        val dir = File("src/main/assets/kb-seed")
        KnowledgeBase.fromSeed { name -> File(dir, name).readText(Charsets.UTF_8) }
    }

    @Test
    fun seedHasTheDocumentedSizes() {
        assertEquals(32, kb.categories.size)
        assertEquals(1508 - 5, kb.entities.size) // 5 sentence-like answers dropped via dropped.json
        assertEquals(1760, kb.facts.size)
        assertEquals(1430, kb.questions.size)
        assertEquals(660 - 2, kb.media.size) // 2 images belonged to dropped entities
    }

    @Test
    fun seedIsInternallyConsistent() {
        assertEquals(emptyList<String>(), kb.validate())
    }

    @Test
    fun presentationKindsAndDifficultiesMatchTheHandoff() {
        val kinds = kb.questions.flatMap { it.presentations }.groupingBy { it.kind }.eachCount()
        assertEquals(807, kinds["guessWho"])
        assertEquals(514, kinds["multipleChoice"])
        assertEquals(434, kinds["textAnswer"])
        assertEquals(422, kb.questions.count { it.difficulty == null })
    }

    @Test
    fun relationIndexesWorkInBothDirections() {
        val relation = kb.facts.first { it.isRelation }
        val target = checkNotNull(relation.targetId)
        assertTrue(target in kb.linkedEntityIds(relation.subjectId))
        assertTrue(relation.subjectId in kb.linkedEntityIds(target))
    }

    @Test
    fun datedFactsCarryYearsAndFrenchNamesFallBackToLabels() {
        assertTrue(kb.facts.count { it.isDated } >= 35)
        val plain = kb.entities.first { it.labelFr == null }
        assertEquals(plain.label, plain.displayName)
    }

    @Test
    fun experimentalModeIsOffByDefault() {
        assertFalse(KbFeature.DEFAULT_ENABLED)
    }
}
