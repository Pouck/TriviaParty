package com.example.triviaparty.kb

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * How many of the original (hand-written) questions can the generator rebuild from relations?
 * A report, not a pass/fail gate: it writes build/reports/kb-coverage/ (summary and one row per
 * question). The unmerged relation proposals are added in memory only, to measure what they bring.
 *
 * Levels, best first:
 *  - image: the same picture gives an identification question with the same answer;
 *  - same clue: a generated question has the same answer and is about something the original names;
 *  - same answer: the answer can be asked, but through a different clue;
 *  - none: split by reason.
 * "Same clue" is a name match, so it is an upper bound: extra details of the original wording
 * (a year, a ship, a nickname) are not required to be present.
 */
class QuestionCoverageTest {
    private val seedDir = File("src/main/assets/kb-seed")
    private val proposals = File("../game-library/kb-seed/extracted/extracted_relations.json")
    private val verdicts = File("../game-library/kb-seed/review/relations_verification.csv")
    private val out = File("build/reports/kb-coverage")

    /** Positions (in the proposals file) of the relations the verification rejected. */
    private fun rejected(): Set<Int> = verdicts.readLines(Charsets.UTF_8)
        .filter { "\";\"rejeter\";\"" in it }
        .map { it.substringBefore(';').trim('"', '﻿').removePrefix("r").toInt() }.toSet()

    private fun load(withProposals: Boolean): KnowledgeBase {
        val extra: JsonObject? = if (withProposals) Json.parseToJsonElement(proposals.readText()).jsonObject else null
        return KnowledgeBase.fromSeed { name ->
            val file = File(seedDir, name)
            val base = file.readText(Charsets.UTF_8)
            val key = when (name) { "entities_extra.json" -> "newEntities"; "facts_extra.json" -> "relations"; else -> null }
            if (extra == null || key == null) base else {
                val have = Json.parseToJsonElement(base).jsonArray
                val ids = have.map { it.jsonObject["id"]?.toString() }.toSet()
                val skip = rejected()
                val added = extra.getValue(key).jsonArray.filterIndexed { index, row ->
                    if (key == "newEntities") row.jsonObject["id"]?.toString() !in ids else index !in skip
                }
                JsonArray(have + added).toString()
            }
        }
    }

    private fun words(text: String) = " " + AnswerMatcher.key(text.replace(Regex("""[^\p{L}\p{N}'’]+"""), " ")) + " "

    private fun measure(label: String, kb: KnowledgeBase): String {
        val phraser = Phraser(PhrasingRules.parse(File(seedDir, "phrasing.json").readText()), kb.entitiesById::get)
        val pool = QuestionGenerator(kb, phraser).generateAll(Random(1))
        val byAnswer = HashMap<String, MutableList<GeneratedQuestion>>()
        pool.forEach { g -> g.acceptableAnswers.map(AnswerMatcher::key).distinct().forEach { byAnswer.getOrPut(it) { mutableListOf() }.add(g) } }
        val entityByName = HashMap<String, MutableList<KbEntity>>()
        kb.entities.filter { it.type != "question-anchor" }.forEach { e ->
            (e.acceptedTitles + e.aliases).map(AnswerMatcher::key).distinct().forEach { entityByName.getOrPut(it) { mutableListOf() }.add(e) }
        }
        val imagesByQuestion = kb.media.flatMap { m -> m.questionIds.map { it to m.path } }.groupBy({ it.first }, { it.second })

        val rows = kb.questions.map { q ->
            val keys = q.answers.map(AnswerMatcher::key).filter { it.isNotEmpty() }.distinct()
            val sameAnswer = keys.flatMap { byAnswer[it].orEmpty() }.distinct()
            val text = words((listOf(q.prompt) + q.presentations.flatMap { listOfNotNull(it.prompt) + it.clues }).joinToString(" "))
            val images = (imagesByQuestion[q.id].orEmpty() + q.presentations.mapNotNull { it.imageUrl }).toSet()
            val image = sameAnswer.firstOrNull { it.fact == null && it.imagePath in images }
            val clue = sameAnswer.firstOrNull { g ->
                g.fact != null && g.subjectIds.mapNotNull { kb.entitiesById[it] }
                    .filter { e -> (e.acceptedTitles + e.aliases).none { AnswerMatcher.key(it) in keys } }
                    .any { e -> (e.acceptedTitles + e.aliases).any { it.length >= 3 && words(it) in text } }
            }
            val entities = keys.flatMap { entityByName[it].orEmpty() }.distinct()
            val level = when {
                image != null -> "1 image"
                clue != null -> "2 same clue"
                sameAnswer.isNotEmpty() -> "3 same answer, other clue"
                q.answers.any { a -> a.trim().matches(Regex("""(en )?-?\d[\d  .,]*( av\. J\.-C\.)?""")) } -> "4 none: answer is a date or number"
                entities.isEmpty() -> "5 none: answer is not a typed entity"
                entities.none { kb.factsBySubject[it.id].orEmpty().any { f -> f.isRelation } || kb.relationsByTarget[it.id].orEmpty().isNotEmpty() } ->
                    "6 none: answer entity has no relation"
                else -> "7 none: its relations give no question"
            }
            level to listOf(level, q.id, q.prompt, q.answers.joinToString(" | "), (image ?: clue ?: sameAnswer.firstOrNull())?.prompt.orEmpty())
        }
        val csv = rows.sortedBy { it.first }.joinToString("\r\n") { r -> r.second.joinToString(";") { "\"" + it.replace("\"", "\"\"") + "\"" } }
        File(out, "$label.csv").writeText("﻿niveau;id;question originale;réponses;question générée\r\n$csv", Charsets.UTF_8)

        val relationQuestions = pool.filter { it.fact != null }
        val leaks = relationQuestions.filter { g -> words(g.answer).let { it.isNotBlank() && it in words(g.prompt) } }
        val ambiguous = relationQuestions.groupBy { it.prompt }.filterValues { list -> list.map { it.answer }.distinct().size > 1 }
        val silent = kb.facts.filter { it.isRelation || it.year != null }.groupBy { it.predicate }
            .filterValues { list -> list.none { f -> relationQuestions.any { it.fact == f } } }
            .mapValues { it.value.size }
        return buildString {
            appendLine("== $label: ${kb.questions.size} original questions, ${pool.size} generated")
            rows.groupingBy { it.first }.eachCount().toSortedMap().forEach { appendLine("${it.key}: ${it.value}") }
            appendLine("generated prompts containing their own answer: ${leaks.size} ${leaks.take(8).map { it.prompt }}")
            appendLine("prompts with several different right answers: ${ambiguous.size} ${ambiguous.keys.take(8)}")
            appendLine("facts whose predicate never gives a question: $silent")
        }
    }

    @Test
    fun reportCoverageOfTheOriginalQuestions() {
        out.mkdirs()
        val report = measure("seed", load(false)) + measure("seed-and-proposals", load(true))
        File(out, "summary.txt").writeText(report, Charsets.UTF_8)
        assertEquals(2, report.lines().count { it.startsWith("==") })
        // A question must never contain its own answer.
        assertEquals(2, report.lines().count { it.startsWith("generated prompts containing their own answer: 0 ") })
    }
}
