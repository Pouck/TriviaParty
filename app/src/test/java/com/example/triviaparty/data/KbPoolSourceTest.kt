package com.example.triviaparty.data

import com.example.triviaparty.model.Question
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class KbPoolSourceTest {
    private fun item(id: String, shape: String, answer: String, options: List<String> = emptyList(),
                     clues: List<String> = emptyList(), topic: String = "Arts", difficulty: Int = 1) =
        """{"id":"$id","shape":"$shape","topics":["$topic"],"prompt":"Question $id ?","clues":${clues.json()},"options":${options.json()},
        "answer":"$answer","accept":["$answer"],"reveal":"","entities":[],"factKeys":["f|$id"],"difficulty":$difficulty}"""

    private fun List<String>.json() = joinToString(",", "[", "]") { "\"$it\"" }

    @Test fun everyShapeBecomesAQuestionWithItsAnswerAndDifficultyShifted() {
        val pool = KbPoolSource.parse("""{"items":[
            ${item("a", "qcm", "Rouge", listOf("Bleu", "Vert", "Rouge", "Jaune"), difficulty = 3)},
            ${item("b", "vrai-faux", "Faux", listOf("Vrai", "Faux"))},
            ${item("c", "classement", "Un → Deux → Trois", listOf("Deux → Un → Trois"))},
            ${item("d", "qui-suis-je", "Thor", listOf("Loki", "Thor"), clues = listOf("Marteau.", "Dieu."))},
            ${item("e", "definition", "Paella")},
            ${item("f", "qui-suis-je", "Zeus", clues = listOf("Un seul indice."))}
        ]}""")
        val byId = pool.files.flatMap { it.questions }.associateBy { it.id }
        val a = byId.getValue("a") as Question.MultipleChoice
        assertEquals("Rouge", a.options[a.correctOptionIndex])
        val b = byId.getValue("b") as Question.MultipleChoice
        assertEquals("Faux", b.options[b.correctOptionIndex])
        val c = byId.getValue("c") as Question.Ordering
        assertEquals(listOf("Un", "Deux", "Trois"), c.correctOrderIds.map { id -> c.items.first { it.id == id }.text })
        assertTrue(byId.getValue("d") is Question.GuessWho)
        assertTrue("e" !in byId)
        assertEquals("Question b ?", byId.getValue("b").prompt)
        assertEquals(2, pool.skipped)
        assertEquals(4, pool.difficulties["a"])
        assertEquals(2, pool.difficulties["b"])
    }

    @Test fun aPictureItemBecomesARevealQuestionUnderItsPrimaryTopic() {
        val pool = KbPoolSource.parse("""{"items":[
            {"id":"p1","shape":"image","topic":"Arts","topics":["Arts","Histoire"],"prompt":"Quel est ce lieu ?","clues":["Peinture"],"options":[],
             "answer":"Le Cri","accept":["Le Cri"],"entities":[],"difficulty":1,"imagePath":"local-media://kb-seed/media/abc.jpg"},
            {"id":"p2","shape":"image","topics":["Arts"],"prompt":"Quel est ce lieu ?","clues":[],"answer":"X","accept":[],"entities":[],"difficulty":1},
            {"id":"p3","shape":"image","topics":["Arts"],"prompt":"Quel est ce lieu ?","clues":[],"answer":"Y","accept":[],"entities":[],"difficulty":1,
             "imagePath":"local-media://kb-seed/media/def.jpg"}
        ]}""")
        val byId = pool.files.flatMap { it.questions }.associateBy { it.id }
        val p1 = byId.getValue("p1") as Question.GuessWho
        assertEquals("local-media://canonical-bank/images/abc.jpg", p1.imageUrl)
        assertEquals(listOf("Le Cri"), p1.acceptableAnswers)
        assertTrue(p1.imageRevealMode != com.example.triviaparty.model.ImageRevealMode.NONE)
        assertEquals(setOf("Arts"), pool.topics)          // primary topic only, not a copy under Histoire
        assertTrue("p2" !in byId)                          // no picture file: skipped
        assertTrue(byId.getValue("p3") is Question.GuessWho)   // a picture with no clue is fine
        assertEquals(1, pool.skipped)
    }

    @Test fun questionsWithTheSameAnswerShareAConcept() {
        val pool = KbPoolSource.parse("""{"items":[
            ${item("x1", "qcm", "Le Cri", listOf("Guernica", "Le Cri", "Les Nymphéas", "La Joconde"))},
            ${item("x2", "qcm-inverse", "le cri", listOf("Guernica", "le cri", "Les Nymphéas", "La Joconde"))}
        ]}""")
        val concepts = pool.files.flatMap { it.questions }.map { (it as Question.MultipleChoice).conceptId }
        assertEquals(2, concepts.size); assertEquals(1, concepts.distinct().size)
        assertEquals(1, planDynamicPackages(pool.files, listOf("Arts"), 1, 6, Random(1)).totalQuestions)
    }

    @Test fun trueFalseNeverBecomesAnOpenQuestion() {
        val items = (1..12).joinToString(",") { item("t$it", "vrai-faux", "Vrai", listOf("Vrai", "Faux")) }
        val pool = KbPoolSource.parse("""{"items":[$items]}""")
        val plan = planDynamicPackages(pool.files, listOf("Arts"), 2, 6, Random(3))
        assertEquals(2, plan.packages.size)
        assertTrue(plan.packages.all { it.answerMode == com.example.triviaparty.model.CategoryAnswerMode.SIMULTANEOUS })
        assertTrue(plan.packages.flatMap { it.questions }.all { it is Question.MultipleChoice })
    }

    @Test fun thePlannerBuildsPackagesFromAPool() {
        val items = (1..30).joinToString(",") { item("q$it", "qcm", "R$it", listOf("A$it", "B$it", "R$it", "C$it")) }
        val pool = KbPoolSource.parse("""{"items":[$items]}""")
        val plan = planDynamicPackages(pool.files, listOf("Arts"), 2, 6, Random(1))
        assertEquals(2, plan.packages.size)
        assertTrue(plan.packages.all { it.questions.size == 6 })
    }

    private fun withEntities(id: String, topic: String, entities: List<String>) =
        item(id, "qcm", "R$id", listOf("A$id", "B$id", "R$id", "C$id"), topic = topic).replace("\"entities\":[]", "\"entities\":${entities.json()}")

    @Test fun aFranchiseTopicFillsOnlyOnePackagePerGame() {
        val items = (1..60).joinToString(",") { withEntities("m$it", "Marvel", listOf("marvel", "hero$it")) } + "," +
            (1..12).joinToString(",") { withEntities("a$it", "Arts", listOf("art$it")) }
        val pool = KbPoolSource.parse("""{"items":[$items]}""")
        assertTrue("marvel" in pool.hubs)
        val plan = planDynamicPackages(pool.files, listOf("Marvel", "Arts"), 2, 6, Random(2),
            entitiesForQuestionId = { pool.entities[it].orEmpty() }, hubEntities = pool.hubs)
        assertEquals(1, plan.packages.count { it.subject == "Marvel" })
        assertEquals(2, plan.packages.count { it.subject == "Arts" })
    }

    @Test fun consecutiveQuestionsAvoidTheSameFranchiseAndSharedEntities() {
        val hub = (1..30).map { withEntities("h$it", "Arts", listOf("disney", "film$it")) }
        val others = (1..30).map { withEntities("o$it", "Arts", listOf("other$it")) }
        val pool = KbPoolSource.parse("""{"items":[${(hub + others).joinToString(",")}]}""")
        val plan = planDynamicPackages(pool.files, listOf("Arts"), 1, 8, Random(5),
            entitiesForQuestionId = { pool.entities[it].orEmpty() }, hubEntities = setOf("disney"))
        val ids = plan.packages.single().questions.map { it.id }
        assertEquals(8, ids.size)
        assertTrue(ids.zipWithNext().none { (a, b) -> a.startsWith("h") && b.startsWith("h") })
    }

    @Test fun theRealPoolLoadsWhenPresent() {
        val file = File("build/k5/pool.json").takeIf { it.isFile } ?: File("../build/k5/pool.json")
        assumeTrue(file.isFile)
        val pool = KbPoolSource.parse(file.readText(Charsets.UTF_8))
        assertTrue(pool.files.sumOf { it.questions.size } > 4000)
        assertTrue(pool.skipped < 200)
    }
}
