package com.example.triviaparty.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Wrong answers resemble the right one: same gender, same role, same continent (traits.json, traits_geo.json). */
class DistractorTraitsTest {
    private val assets = File("src/main/assets/kb-seed")
    private val kb by lazy { KnowledgeBase.fromSeed { File(assets, it).readText(Charsets.UTF_8) } }
    private val phraser by lazy {
        Phraser(PhrasingRules.parse(File(assets, "phrasing.json").readText(Charsets.UTF_8)), kb::sharesName, kb.entitiesById::get)
    }
    private val generator by lazy { QuestionGenerator(kb, phraser) }

    private fun entitiesNamed(name: String) = kb.entities.filter { it.displayName == name || generator.plainName(it) == name }

    /** Every multiple-choice question whose answer has a trait offers only things of its type that share it. */
    private fun sameTrait(trait: (KbTrait) -> String?): List<String> {
        val bad = mutableListOf<String>()
        generator.generateAll(Random(3)).filter { it.fact != null && it.correctIndex != null && it.imagePath == null && it.answersNeeded == 1 && listOf("Lequel", "Laquelle", "Dans lequel").none { w -> it.prompt.startsWith(w) } }.forEach { q ->
            val id = if (q.direction == PhrasedQuestion.DIRECTION_SUBJECT) q.fact!!.subjectId else q.fact!!.targetId ?: return@forEach
            val answer = kb.entitiesById[id] ?: return@forEach
            val wanted = kb.traitsById[id]?.let(trait) ?: return@forEach
            val type = phraser.effectiveType(answer)
            if (trait(KbTrait("", region = "x")) != null && type !in setOf("city", "river", "landscape", "country", "island", "sea", "lake", "mountain-range", "region", "province", "desert", "valley", "museum")) return@forEach
            // With too few of its kind on that continent the generator rightly looks further.
            if (kb.entities.count { phraser.effectiveType(it) == type && kb.traitsById[it.id]?.let(trait) == wanted } < 8) return@forEach
            q.options.forEach { option ->
                val same = kb.entities.filter { phraser.effectiveType(it) == type && (it.displayName == option || generator.plainName(it) == option) }
                if (same.isNotEmpty() && same.none { kb.traitsById[it.id]?.let(trait) == wanted }) bad += "${q.prompt} -> $option (${q.answer})"
            }
        }
        return bad
    }

    @Test
    fun theTraitsLoadAndPointAtRealEntities() {
        assertTrue(kb.traits.size > 1000)
        assertEquals(emptyList<String>(), kb.traits.map { it.id }.filter { it !in kb.entitiesById })
        assertEquals("f", kb.traitsById.getValue("marie-antoinette").gender)
        assertEquals("monstre", kb.traitsById.getValue("minotaure").role)
        assertEquals("europe", kb.traitsById.getValue("liffey").region)
    }

    @Test
    fun aQueenIsNeverOfferedAmongKingsNorAGoddessAmongGods() {
        val bad = sameTrait { it.gender }
        assertTrue("${bad.size} wrong-gender options:\n" + bad.take(15).joinToString("\n"), bad.isEmpty())
    }

    @Test
    fun aMonsterIsOfferedAmongMonstersAndARiverAmongRiversOfItsContinent() {
        val role = sameTrait { it.role }
        assertTrue("${role.size} wrong-role options:\n" + role.take(15).joinToString("\n"), role.isEmpty())
        val region = sameTrait { it.region }
        assertTrue("${region.size} other-continent options:\n" + region.take(15).joinToString("\n"), region.isEmpty())
    }

    @Test
    fun aQuestionNeedingSeveralAnswersOffersWholeSetsAsChoices() {
        val several = generator.generateAll(Random(3)).filter { it.answersNeeded > 1 }
        assertTrue(several.size > 10)
        val withChoices = several.filter { it.options.isNotEmpty() }
        assertTrue("${withChoices.size} of ${several.size} have choices", withChoices.size * 10 >= several.size * 7)
        withChoices.forEach { q ->
            assertEquals(q.prompt, 4, q.options.distinct().size)
            assertEquals(q.prompt, q.answer, q.options[q.correctIndex!!])
            // each choice has as many parts as the answer: "Danemark et Suède" is never offered next to "Norvège"
            assertTrue(q.prompt, q.options.all { it.split(" et ").size >= q.answersNeeded })
        }
    }

    @Test
    fun aRiddleAboutAWomanOffersWomenAndAYearInAClueRulesOutYearsInTheChoices() {
        val all = generator.generateAll(Random(3))
        val campbell = all.single { it.id == "gen:riddle:kim-campbell:drawn" }
        val women = kb.traitsById.filterValues { it.gender == "f" }.keys.mapNotNull { kb.entitiesById[it] }.map { generator.plainName(it) }.toSet()
        assertTrue(campbell.options.toString(), campbell.options.all { it in women })
        val withYear = Regex("""\b(1\d{3}|20\d{2})\b""")
        all.filter { it.direction == PhrasedQuestion.DIRECTION_RIDDLE && it.options.size == 4 && it.clues.any { c -> withYear.containsMatchIn(c) } }
            .filter { q -> q.options.count { withYear.containsMatchIn(it) } > 0 && q.options.count { !withYear.containsMatchIn(it) } >= 3 }
            .forEach { q -> assertTrue("${q.id} ${q.options}", withYear.containsMatchIn(q.answer) || q.options.none { withYear.containsMatchIn(it) }) }
    }

    @Test
    fun anOddOneOutAmongCountriesComesFromANeighbouringContinent() {
        val odd = generator.generateAll(Random(3)).first { it.prompt == "Lequel de ces pays ne se trouve pas en Amérique du Nord ?" }
        val intruder = kb.entities.first { generator.plainName(it) == odd.answer && kb.traitsById[it.id]?.region != null }
        assertEquals("lamerique-du-sud", kb.traitsById.getValue(intruder.id).region)
    }

    @Test
    fun aCharacterQuestionSaysWhichWorkTheCharacterComesFrom() {
        val all = generator.generateAll(Random(3))
        val asked = all.single { it.id == "gen:born_in:bachir-lazhar:lalgerie::→ cible" }
        assertEquals("Bachir Lazhar est un personnage de « Monsieur Lazhar ».", asked.reveal)
        // ... and nobody is asked which character appears in the work whose title is in the answer.
        assertTrue(all.none { it.fact?.predicate == "appears_in" && it.fact?.subjectId == "bachir-lazhar" })
    }

    @Test
    fun aPersonIsAlsoAcceptedByFamilyNameWhenNobodyElseHasIt() {
        val all = generator.generateAll(Random(3))
        val accepted = all.filter { it.answer == "Honoré de Balzac" }.flatMap { it.acceptableAnswers }.toSet()
        assertTrue(accepted.toString(), "Balzac" in accepted)
        // "Trudeau" names two people of the bank, "Jeanne d’Arc" has no family name to give.
        assertTrue(all.filter { it.answer == "Justin Trudeau" }.all { "Trudeau" !in it.acceptableAnswers })
        assertTrue(all.filter { it.answer.startsWith("Jeanne d") }.all { "Arc" !in it.acceptableAnswers })
    }
}
