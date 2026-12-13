package com.example.triviaparty.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** True or false, putting four things in order, and the difficulty every question carries. */
class QuestionShapesTest {
    private val assets = File("src/main/assets/kb-seed")
    private val kb by lazy { KnowledgeBase.fromSeed { File(assets, it).readText(Charsets.UTF_8) } }
    private val phraser by lazy {
        Phraser(PhrasingRules.parse(File(assets, "phrasing.json").readText(Charsets.UTF_8)), kb::sharesName, kb.entitiesById::get)
    }
    private val generator by lazy { QuestionGenerator(kb, phraser) }
    private val all by lazy { generator.generateWithShapes(Random(3)) }

    @Test
    fun trueOrFalseIsAStatementTrueOrMadeFalseByOneSwappedName() {
        val tf = all.filter { it.direction == PhrasedQuestion.DIRECTION_TRUE_FALSE }
        assertTrue("${tf.size} true/false questions", tf.size > 300)
        var trues = 0
        tf.forEach { q ->
            assertEquals(listOf("Vrai", "Faux"), q.options)
            assertEquals(q.answer, q.options[q.correctIndex!!])
            // a statement, not a question; no placeholder left
            assertTrue(q.prompt, q.prompt.endsWith(".") && !q.prompt.endsWith(" ?") && !q.prompt.contains("{"))
            assertEquals(q.prompt, 1, all.count { it.id == q.id })
            val trueText = phraser.statement(q.fact!!)!!
            if (q.answer == "Vrai") {
                trues++
                // the fact's own statement, its verb at most made plural
                assertTrue("${q.prompt} / $trueText", q.prompt == trueText || q.prompt.split(" ").size == trueText.split(" ").size)
            } else {
                // the reveal is the true statement
                val reveal = q.reveal!!
                assertTrue("${q.prompt} / $reveal", q.prompt != reveal && (reveal == trueText || reveal.split(" ").size == trueText.split(" ").size))
            }
        }
        // about half are true
        assertTrue("$trues of ${tf.size}", trues * 10 in tf.size * 3..tf.size * 7)
    }

    @Test
    fun fourThingsAreToBePutInOrderFarEnoughApart() {
        val orders = all.filter { it.direction == PhrasedQuestion.DIRECTION_ORDER }
        assertTrue("${orders.size} ordering questions", orders.size >= 10)
        orders.forEach { q ->
            assertEquals(q.prompt, 4, q.options.distinct().size)
            assertEquals(q.answer, q.options[q.correctIndex!!])
            val names = q.answer.split(" → ")
            assertEquals(4, names.size)
            names.forEach { assertTrue(q.prompt, q.prompt.contains(it)) }
            val years = q.subjectIds.map { id ->
                kb.facts.first { it.subjectId == id && it.isDated && !it.approximate && it.predicate == q.fact?.predicate.orEmpty().ifEmpty { q.angle.substringBefore(" ") } }.year!!
            }
            assertTrue("${q.answer} $years", years.zipWithNext().all { (a, b) -> a < b })
            assertTrue(q.prompt, names.none { Regex("""\d{3,4}""").containsMatchIn(it) })
        }
    }

    @Test
    fun everyQuestionHasADifficultyFromOneToThree() {
        assertTrue(all.none { it.difficulty !in 1..3 })
        val byLevel = all.groupingBy { it.difficulty }.eachCount()
        assertTrue(byLevel.toString(), (1..3).all { (byLevel[it] ?: 0) > 200 })
        assertTrue(all.filter { it.id.endsWith(":century") && it.id !in kb.difficulties }.all { it.difficulty == 1 })
        assertTrue(all.filter { it.revealOnly && it.id !in kb.difficulties }.all { it.difficulty == 1 })
    }

    @Test
    fun hooksBecomeFourOptionQuestionsWithTheTwistInTheReveal() {
        assertTrue(kb.hooks.size >= 20)
        val qs = all.filter { it.id.startsWith("gen:hook:") }
        assertEquals(kb.hooks.size, qs.size)
        qs.forEach { q ->
            assertEquals(4, q.options.size)
            assertEquals(q.answer, q.options[q.correctIndex!!])
            assertEquals(4, q.options.distinct().size)
            assertTrue(q.reveal!!.startsWith(q.answer))
            assertEquals(kb.hooks.first { "gen:hook:${it.id}" == q.id }.difficulty, q.difficulty)
        }
    }
}
