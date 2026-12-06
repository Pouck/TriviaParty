package com.example.triviaparty.kb

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * How many of the original (hand-written) questions can the generator rebuild from relations?
 * A report, not a pass/fail gate: it writes build/reports/kb-coverage/ (summary and one row per
 * question).
 *
 * Levels, best first:
 *  - retired: marked "drop" in the review of the orphans, so not wanted any more;
 *  - image: the same picture gives an identification question with the same answer;
 *  - same clue: a generated question has the same answer and is about something the original names;
 *  - folded: the question's content became clues of a "Qui suis-je ?" (riddles.json "covers");
 *  - same answer: the answer can be asked, but through a different clue;
 *  - none: split by reason.
 * "Same clue" is a name match, so it is an upper bound: extra details of the original wording
 * (a year, a ship, a nickname) are not required to be present.
 */
class QuestionCoverageTest {
    private val seedDir = File("src/main/assets/kb-seed")
    private val out = File("build/reports/kb-coverage")

    private fun load() = KnowledgeBase.fromSeed { File(seedDir, it).readText(Charsets.UTF_8) }

    private val review = File("../game-library/kb-seed/review/revue_orphelines_reponses.csv")

    /** Original questions the review of the orphans marked "drop". */
    private fun retired(): Set<String> {
        assertTrue("review file missing: ${review.absolutePath}", review.exists())
        return csvRows(review.readText(Charsets.UTF_8)).filter { it.size >= 6 && it[5] == "drop" }.map { it[2] }.toSet()
    }

    /** Semicolon-separated rows with quoted fields, which may hold semicolons, doubled quotes and line breaks. */
    private fun csvRows(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == ';' -> { row += field.toString(); field.clear() }
                !quoted && c == '\n' -> { row += field.toString().trimEnd('\r'); field.clear(); rows += row; row = mutableListOf() }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row += field.toString(); rows += row }
        return rows
    }

    private fun words(text: String) = " " + AnswerMatcher.key(text.replace(Regex("""[^\p{L}\p{N}'’]+"""), " ")) + " "

    private fun measure(label: String, kb: KnowledgeBase): String {
        val phraser = Phraser(PhrasingRules.parse(File(seedDir, "phrasing.json").readText()), kb::sharesName, kb.entitiesById::get)
        val pool = QuestionGenerator(kb, phraser).generateAll(Random(1))
        val byAnswer = HashMap<String, MutableList<GeneratedQuestion>>()
        pool.forEach { g -> g.acceptableAnswers.map(AnswerMatcher::key).distinct().forEach { byAnswer.getOrPut(it) { mutableListOf() }.add(g) } }
        val entityByName = HashMap<String, MutableList<KbEntity>>()
        kb.entities.filter { it.type != "question-anchor" }.forEach { e ->
            (e.acceptedTitles + e.aliases).map(AnswerMatcher::key).distinct().forEach { entityByName.getOrPut(it) { mutableListOf() }.add(e) }
        }
        val imagesByQuestion = kb.media.flatMap { m -> m.questionIds.map { it to m.path } }.groupBy({ it.first }, { it.second })

        val dropped = retired()
        val riddled = pool.filter { it.direction == PhrasedQuestion.DIRECTION_RIDDLE }.flatMap { it.subjectIds }.toSet()
        val folded = kb.riddles.filter { it.id in riddled }.flatMap { it.covers }.toSet()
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
                q.id in dropped -> "0 retired in review"
                image != null -> "1 image"
                sameAnswer.any { it.direction == PhrasedQuestion.DIRECTION_DEFINITION && it.prompt == q.prompt } -> "2 written clue"
                sameAnswer.any { g -> g.direction == PhrasedQuestion.DIRECTION_RIDDLE && q.presentations.any { it.clues == g.clues } } -> "2 written clue"
                clue != null -> "2 same clue"
                q.id in folded -> "2 folded into a riddle"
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
        // Same words, different right answers, and no picture or "any of them" to settle it.
        val ambiguous = relationQuestions.filter { it.imagePath == null && it.answersNeeded == 1 }.groupBy { it.prompt }
            .filterValues { list -> list.any { q -> list.any { other -> other.answer !in q.acceptableAnswers } } }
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
        val report = measure("coverage", load())
        File(out, "summary.txt").writeText(report, Charsets.UTF_8)
        assertTrue(report.startsWith("== "))
        // A question must never contain its own answer.
        assertTrue(report, report.lines().any { it.startsWith("generated prompts containing their own answer: 0 ") })
    }
}
