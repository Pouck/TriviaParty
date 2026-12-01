package com.example.triviaparty.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * Wording checks over every question the data can produce. They are meant to fail when new data
 * brings a case the wording does not handle yet: run them after each expansion.
 */
class QuestionWordingTest {
    private val assets = File("src/main/assets/kb-seed")
    private val kb by lazy { KnowledgeBase.fromSeed { File(assets, it).readText(Charsets.UTF_8) } }
    private val rules by lazy { PhrasingRules.parse(File(assets, "phrasing.json").readText(Charsets.UTF_8)) }
    private val phraser by lazy { Phraser(rules, kb::sharesName, kb.entitiesById::get) }
    private val all by lazy { QuestionGenerator(kb, phraser).generateAll(Random(1)) }

    private fun report(problems: List<String>) =
        "${problems.size} problem(s):\n" + problems.take(40).joinToString("\n")

    /** Fix: give one of them a "kind" in names.json, or add its type to sharedKinds in phrasing.json. */
    @Test
    fun thingsSharingANameAreNamedDifferently() {
        val problems = kb.entities.filter { it.type != "question-anchor" && kb.sharesName(it) }
            .groupBy { phraser.named(it).lowercase() }.filterValues { it.size > 1 }
            .map { (name, same) -> "$name: ${same.joinToString { "${it.id} (${it.type})" }}" }
        assertTrue(report(problems), problems.isEmpty())
    }

    /** One wording about two different things leaves the player guessing which is meant. */
    @Test
    fun theSameWordsNeverAskAboutTwoDifferentThings() {
        val problems = all.filter { it.fact != null && it.imagePath == null && it.answersNeeded == 1 }
            .groupBy { it.prompt }
            .mapNotNull { (prompt, questions) ->
                val asked = questions.map {
                    if (it.direction == PhrasedQuestion.DIRECTION_SUBJECT) it.fact!!.targetId!! else it.fact!!.subjectId
                }.distinct()
                if (asked.size > 1) "$prompt <- $asked" else null
            }
        assertTrue(report(problems), problems.isEmpty())
    }

    /** "Dans quel musée" must be answered by a museum, "Quel pays" by a country, and so on. */
    @Test
    fun theWordAskedForMatchesTheAnswer() {
        val expected = listOf(
            "musée" to setOf("museum"), "pays" to setOf("country"), "ville" to setOf("city", "city-state"),
            "fleuve" to setOf("river"), "civilisation" to setOf("civilization"),
            "personnage" to setOf("fictional-character", "fictional-character-pair", "fictional-group", "animal"),
            "tableau" to setOf("painting"), "sculpture" to setOf("sculpture"),
            "édifice" to setOf("building-or-site", "museum", "landscape", "place"),
            "duo" to setOf("fictional-character-pair")
        )
        val opening = Regex("""^(?:Dans |Sur |De |À )?(?:[Qq]uel|[Qq]uelle) (\p{L}+)""")
        val problems = all.filter { it.fact != null }.mapNotNull { q ->
            val noun = opening.find(q.prompt)?.groupValues?.get(1) ?: return@mapNotNull null
            if ("pays ou peuple" in q.prompt) return@mapNotNull null
            val allowed = expected.firstOrNull { it.first == noun }?.second ?: return@mapNotNull null
            val answerId = if (q.direction == PhrasedQuestion.DIRECTION_SUBJECT) q.fact!!.subjectId else q.fact!!.targetId!!
            val type = phraser.effectiveType(kb.entitiesById.getValue(answerId))
            if (q.answersNeeded == 1 && type !in allowed) "${q.prompt} -> ${q.answer} ($type)" else null
        }
        assertTrue(report(problems), problems.isEmpty())
    }

    @Test
    fun worksSayWhatTheyAreAndUseTheirOwnWord() {
        fun prompts(id: String) = all.filter { it.fact?.subjectId == id }.map { it.prompt }
        assertTrue("Dans quel musée peut-on voir le tableau « La Tour de Babel » ?" in prompts("the-tower-of-babel"))
        val supper = prompts("the-last-supper")
        assertTrue(supper.toString(), "Qui est l’auteur de la peinture murale « La Cène » ?" in supper)
        assertTrue(supper.toString(), "Où peut-on voir la peinture murale « La Cène » ?" in supper)
        assertTrue(supper.toString(), supper.none { "tableau" in it })
    }

    @Test
    fun coCreatorsCanBeAskedForOneOrForBoth() {
        val asked = all.filter { it.fact?.subjectId == "parthenon" && it.fact?.predicate == "created_by" }
            .filter { it.direction == PhrasedQuestion.DIRECTION_TARGET }
        val one = asked.filter { it.answersNeeded == 1 }
        assertEquals(asked.map { it.prompt }.toString(), 2, one.size)
        one.forEach { q ->
            assertTrue(q.prompt, q.prompt.endsWith("(une réponse suffit)"))
            assertTrue(q.acceptableAnswers.containsAll(listOf("Ictinos", "Callicratès")))
        }
        val both = asked.single { it.answersNeeded == 2 }
        assertEquals(2, both.requiredAnswers.size)
        assertTrue(both.prompt, both.prompt.endsWith("(2 réponses)"))
        assertTrue(both.options.isEmpty())
    }
}
