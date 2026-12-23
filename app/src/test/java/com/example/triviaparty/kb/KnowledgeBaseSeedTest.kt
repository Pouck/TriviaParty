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
    fun anOptionalFileThatDoesNotParseIsReportedNotIgnored() {
        val dir = File("src/main/assets/kb-seed")
        val broken = KnowledgeBase.fromSeed { name ->
            if (name == "terms.json") """[{"leader": 1,""" else File(dir, name).readText(Charsets.UTF_8)
        }
        assertTrue(broken.validate().any { it.startsWith("terms.json does not parse") })
        assertTrue(kb.validate().none { it.contains("does not parse") })
    }

    @Test
    fun everyPictureOverlayPathExistsInTheSeedMedia() {
        val dir = File("src/main/assets/kb-seed")
        val seedPaths = Regex(""""path": "([^"]+)"""").findAll(File(dir, "media.json").readText(Charsets.UTF_8)).map { it.groupValues[1] }.toSet()
        val overlay = Regex(""""path": "([^"]+)"""").findAll(File(dir, "media_subjects.json").readText(Charsets.UTF_8)).map { it.groupValues[1] }.toList()
        assertTrue("paths read: ${seedPaths.size} seed, ${overlay.size} overlay", seedPaths.size > 100 && overlay.isNotEmpty())
        assertTrue(overlay.filter { it !in seedPaths }.toString(), overlay.all { it in seedPaths })
    }

    @Test
    fun seedHasTheDocumentedSizes() {
        assertEquals(32, kb.categories.size)
        assertTrue("entities: ${kb.entities.size}", kb.entities.size >= 2811) // seed plus frameworks, less dropped and merged ones; only grows
        assertTrue("facts: ${kb.facts.size}", kb.facts.size >= 3900) // seed plus reviewed relations and frameworks; only grows
        assertEquals(1430, kb.questions.size)
        assertEquals(540, kb.media.size) // without picture puzzles and pictures waiting to be replaced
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

    @Test
    fun reviewOverlaysAreApplied() {
        assertFalse(kb.entities.any { it.id == "leonard-de-vinci" })
        assertEquals("Léonard de Vinci", kb.entitiesById.getValue("leonardo-da-vinci").displayName)
        assertTrue(kb.facts.any { it.subjectId == "the-calling-of-saint-matthew" && it.targetId == "caravaggio" })
        assertFalse(kb.facts.any { it.targetId == "gleb-simonov" })
        assertFalse("Michelangelo" in kb.entitiesById.getValue("david").aliases)
        assertEquals("captain-marvel", kb.media.first { it.path == "media/30509d5e975f19a09a5c2b87.webp" }.subjectId)
        assertTrue(kb.facts.any { it.subjectId == "puppy" && it.predicate == "created_by" && it.targetId == "jeff-koons" })
        assertEquals("alhambra", kb.media.first { it.path == "media/08580910839f9dfced02bcdf.jpg" }.subjectId)
        assertEquals("forbidden-city", kb.media.first { it.path == "media/4a4187890b0580c8b2ea862b.jpg" }.subjectId)
        val portrait = kb.entities.first { it.id == "self-portrait" }
        assertEquals("Autoportrait", portrait.displayName)
        assertEquals("Autoportrait (1889)", portrait.revealName)
        assertTrue("Le Sauveur du monde" in kb.entities.first { it.id == "salvator-mundi" }.aliases)
    }
}
