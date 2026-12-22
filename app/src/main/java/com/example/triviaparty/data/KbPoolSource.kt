package com.example.triviaparty.data

import com.example.triviaparty.model.CategoryAnswerMode
import com.example.triviaparty.model.CategoryQuestionFile
import com.example.triviaparty.model.ImageRevealMode
import com.example.triviaparty.kb.AnswerMatcher
import com.example.triviaparty.model.Question
import java.io.File
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * TEST ONLY. Questions from a generated pool (`kb-pool-test.json`, pushed to the app's files folder with adb),
 * converted to the same [Question] classes the classic bank uses so the game and the planner need no changes.
 */
class KbPool(
    val files: List<CategoryQuestionFile>,
    /** Difficulty by question id on the 1-5 scale the planner uses (generator 1-3 mapped to 2-4). */
    val difficulties: Map<String, Int>,
    val skipped: Int,
    /** Entities each question is about, by question id. */
    val entities: Map<String, Set<String>> = emptyMap()
) {
    /** Franchise-sized entities (Marvel, Pixar...): in so many questions that sharing one says nothing. */
    val hubs: Set<String> by lazy {
        val limit = maxOf(KbPoolSource.HUB_MIN_QUESTIONS, entities.size / 100)
        entities.values.flatten().groupingBy { it }.eachCount().filterValues { it >= limit }.keys
    }

    val topics: Set<String> get() = files.mapNotNull { it.subject }.toSet()
}

object KbPoolSource {
    const val FILE_NAME = "kb-pool-test.json"
    const val HUB_MIN_QUESTIONS = 25

    /** The pool in [directory], or null when there is none or it cannot be read. */
    fun loadFrom(directory: File?): KbPool? {
        val file = directory?.let { File(it, FILE_NAME) }?.takeIf { it.isFile } ?: return null
        return runCatching { parse(file.readText(Charsets.UTF_8)) }.getOrNull()?.takeIf { it.files.isNotEmpty() }
    }

    fun parse(text: String): KbPool {
        val items = Json.parseToJsonElement(text).jsonObject["items"]?.jsonArray ?: JsonArray(emptyList())
        val difficulties = mutableMapOf<String, Int>()
        val byGroup = linkedMapOf<Triple<String, String, CategoryAnswerMode>, MutableList<Question>>()
        val entities = mutableMapOf<String, Set<String>>()
        var skipped = 0
        items.forEach { element ->
            val item = element.jsonObject
            val question = runCatching { toQuestion(item) }.getOrNull()
            // One primary topic when the item has one; otherwise a copy in every topic it lists.
            val topics = item["topic"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: item.strings("topics")
            if (question == null || topics.isEmpty()) { skipped++; return@forEach }
            entities[question.id] = item.strings("entities").toSet()
            difficulties[question.id] = ((item["difficulty"]?.jsonPrimitive?.intOrNull ?: 2) + 1).coerceIn(2, 4)
            val (label, mode) = when (question) {
                is Question.GuessWho -> "Qui suis-je ?" to CategoryAnswerMode.BUZZER
                is Question.Ordering -> "Classement" to CategoryAnswerMode.SIMULTANEOUS
                is Question.TextAnswer -> "Buzzer" to CategoryAnswerMode.BUZZER
                else -> "Choix multiples" to CategoryAnswerMode.SIMULTANEOUS
            }
            // One copy per topic: the planner draws per topic, and the same id never repeats inside a game.
            topics.forEach { topic ->
                val copy = question.withCategory("$topic — $label")
                byGroup.getOrPut(Triple(topic, label, mode)) { mutableListOf() } += copy
            }
        }
        val files = byGroup.map { (key, questions) ->
            val (topic, label, mode) = key
            CategoryQuestionFile(category = "$topic — $label", answerMode = mode, questionTypes = listOf(label),
                questions = questions, subject = topic)
        }
        return KbPool(files, difficulties, skipped, entities)
    }

    /**
     * The generator names its pictures `local-media://kb-seed/media/<file>`; on the phone the same files (full size,
     * same names) sit in the classic bank's package, `canonical-bank/images/<file>`.
     */
    fun phoneMediaPath(path: String) =
        if (path.startsWith("local-media://kb-seed/media/")) "local-media://canonical-bank/images/" + path.substringAfterLast('/') else path

    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }

    private fun toQuestion(item: JsonObject): Question? {
        val id = item["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val shape = item["shape"]?.jsonPrimitive?.contentOrNull ?: return null
        val prompt = item["prompt"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val answer = item["answer"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val options = item.strings("options")
        val accept = (item.strings("accept") + answer).distinct()
        val clues = item.strings("clues")
        val reveal = item["reveal"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        // Two questions with the same answer share a concept, so one game never asks about "Le Cri" three times.
        // A vrai-faux statement has no answer of its own: it takes its first entity instead.
        val concept = if (shape == "vrai-faux") item.strings("entities").firstOrNull()?.let { "ent:$it" } ?: "kb:$id"
            else "ans:" + AnswerMatcher.key(answer).ifEmpty { id }
        val random = Random(id.hashCode())
        return when (shape) {
            "qui-suis-je" -> if (clues.size < 2) null else
                Question.GuessWho(id, "", prompt, clues = clues, acceptableAnswers = accept, conceptId = concept, explanation = reveal)
            // A picture the TV reveals step by step. The game gives it the session's effect when it starts the question
            // (PIXELATE here only marks it as a picture); the category hint stays as its text clue.
            "image" -> {
                val path = item["imagePath"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                Question.GuessWho(id, "", prompt, imageUrl = phoneMediaPath(path), clues = clues, acceptableAnswers = accept, conceptId = concept,
                    imageRevealMode = ImageRevealMode.PIXELATE, explanation = reveal)
            }
            "classement" -> {
                val ordered = answer.split("→").map { it.trim() }.filter { it.isNotEmpty() }
                if (ordered.size < 2 || ordered.distinct().size != ordered.size) null else {
                    val items = ordered.mapIndexed { index, text -> Question.OrderItem("o${index + 1}", text) }
                    // The cards already list the events: the question only gives the direction to sort in.
                    Question.Ordering(id, "", prompt.substringBefore(" : ").trim(), items = items.shuffled(random), correctOrderIds = items.map { it.id })
                }
            }
            "vrai-faux" -> {
                val index = if (answer.equals("Vrai", true)) 0 else if (answer.equals("Faux", true)) 1 else return null
                Question.MultipleChoice(id, "", prompt, options = listOf("Vrai", "Faux"), correctOptionIndex = index,
                    conceptId = concept, explanation = reveal)
            }
            // A choice question without choices is a broken item, never free text: it is skipped and counted.
            else -> if (options.isEmpty()) null else {
                val shuffled = (options + answer).distinct().shuffled(random)
                Question.MultipleChoice(id, "", prompt, options = shuffled, correctOptionIndex = shuffled.indexOf(answer),
                    conceptId = concept, explanation = reveal)
            }
        }
    }
}
