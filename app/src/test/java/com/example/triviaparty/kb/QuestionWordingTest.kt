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
            "personnage" to setOf("fictional-character", "fictional-character-pair", "fictional-group", "animal", "film-role"),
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
    fun coCreatorsAreAskedForBothNeverForJustOne() {
        val asked = all.filter { it.fact?.subjectId == "parthenon" && it.fact?.predicate == "created_by" }
            .filter { it.direction == PhrasedQuestion.DIRECTION_TARGET }
        // Naming one of two builders is too easy: only the "both" form remains.
        val both = asked.single()
        assertEquals(2, both.answersNeeded)
        assertEquals(2, both.requiredAnswers.size)
        // With whole sets to choose from, the number of answers is not spelled out.
        assertTrue(both.prompt, "réponses" !in both.prompt)
        // Whole sets are offered: both builders against other pairs of builders.
        assertEquals(4, both.options.distinct().size)
        assertEquals(both.answer, both.options[both.correctIndex!!])
    }

    @Test
    fun severalKnownAnswersGiveAWhichOfTheseIsNotQuestion() {
        val odd = all.filter { it.angle.endsWith("(intrus)") }
        assertTrue("no odd-one-out question was generated", odd.isNotEmpty())
        val problems = odd.mapNotNull { q ->
            val fact = q.fact!!
            val asked = if (q.direction == PhrasedQuestion.DIRECTION_SUBJECT) fact.targetId!! else fact.subjectId
            val linked = kb.linkedEntityIds(asked)
            val options = q.options.map { name -> kb.entities.filter { it.displayName.contains(name, ignoreCase = true) || name.contains(it.displayName, ignoreCase = true) } }
            val intruders = q.options.indices.filter { i -> q.options[i] == q.answer }
            when {
                q.options.size != 4 -> "${q.prompt}: ${q.options.size} options"
                intruders.size != 1 || q.correctIndex != intruders.single() -> "${q.prompt}: answer not unique ${q.options}"
                options.count { candidates -> candidates.any { it.id in linked } } != 3 -> "${q.prompt}: not three linked options ${q.options}"
                else -> null
            }
        }
        assertTrue(report(problems), problems.isEmpty())
        val continent = all.filter { it.angle.endsWith("(intrus)") && it.fact?.targetId == "asie" }
        assertTrue(continent.map { it.prompt }.toString(), continent.any { it.prompt == "Lequel de ces pays ne se trouve pas en Asie ?" })
    }
}
