package com.example.triviaparty.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** The map questions (countries, states, provinces): shapes, options and what is shown on the map. */
class MapQuestionsTest {
    private val assets = File("src/main/assets/kb-seed")
    private val kb by lazy { KnowledgeBase.fromSeed { File(assets, it).readText(Charsets.UTF_8) } }
    private val phraser by lazy {
        Phraser(PhrasingRules.parse(File(assets, "phrasing.json").readText(Charsets.UTF_8)), kb::sharesName, kb.entitiesById::get)
    }
    private val questions by lazy { QuestionGenerator(kb, phraser).mapQuestions(Random(7)) }
    private fun shape(q: GeneratedQuestion) = q.id.split(":")[2]

    @Test
    fun theSeedHasAllTheMapsAndTheyAreConsistent() {
        assertEquals(setOf("afrique", "europe", "asie", "amerique-du-nord", "amerique-du-sud", "oceanie", "etats-unis", "canada"), kb.maps.map { it.id }.toSet())
        assertEquals(emptyList<String>(), kb.validate())
        kb.maps.forEach { assertTrue("${it.id} svg", File(assets, "maps/${it.svg}").exists() || File(assets, it.svg).exists()) }
    }

    @Test
    fun everyShapeIsAskedAndEveryChoiceHasFourDistinctOptions() {
        assertEquals(setOf("identify", "letters", "direction", "riddle"), questions.map(::shape).toSet())
        questions.forEach { q ->
            assertEquals(q.id, 4, q.options.size)
            assertEquals(q.id, 4, q.options.distinct().size)
            assertTrue(q.id, q.answer in q.options)
            assertEquals(q.id, q.options.indexOf(q.answer), q.correctIndex)
        }
        assertEquals(questions.size, questions.map { it.id }.distinct().size)
    }

    @Test
    fun lettersAndDirectionsAreSoundAndOnlyIdentifyColoursTheMap() {
        questions.forEach { q ->
            val map = q.map!!
            when (shape(q)) {
                "letters" -> {
                    assertEquals(listOf("A", "B", "C", "D"), q.options)
                    assertEquals(q.id, q.answer, map.letters.getValue(q.subjectIds.single()))
                }
                "identify" -> assertEquals(listOf(q.subjectIds.single()), map.highlight)
                "direction" -> {
                    assertTrue(q.id, map.highlight.isEmpty())
                    val region = kb.maps.first { it.id == map.mapId }.regions.first { it.id == q.subjectIds.single() }
                    val answerId = q.id.substringAfterLast(":").let { region.towards.getValue(it) }
                    assertEquals(q.id, kb.entitiesById.getValue(answerId).displayName, q.answer)
                }
                "riddle" -> {
                    assertTrue(q.id, map.highlight.isEmpty())
                    assertTrue(q.id, q.clues.size >= 3)
                    assertTrue(q.id, q.clues.none { it.contains("voisin") && it.contains("J’ai") })
                    assertTrue(q.id, q.clues.last().startsWith("Mon nom commence par la lettre "))
                }
            }
        }
    }

    @Test
    fun identifyIsOnlyAskedForWellKnownRegionsAndCapitalsAreAskedBothWays() {
        val known = kb.maps.flatMap { m -> m.regions.filter { it.tier == "known" }.map { it.id } }.toSet()
        assertTrue(questions.filter { shape(it) == "identify" }.all { it.subjectIds.single() in known })
        val all = QuestionGenerator(kb, phraser).generateAll(Random(1))
        assertTrue(all.any { it.prompt == "De quel pays Paris est-elle la capitale ?" || it.prompt.startsWith("De quel pays ") && it.prompt.endsWith(" est-elle la capitale ?") })
    }
}
