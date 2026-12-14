package com.example.triviaparty.data

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.random.Random

/**
 * How many times each question has been played across games, so new games prefer questions
 * that were seen least. Stored as a small JSON file next to the app's other host data; with
 * no file (unit tests) it is simply empty and ordering is purely random.
 */
class QuestionPlayHistory(private val file: File? = null) {
    private val counts = mutableMapOf<String, Int>()
    private val serializer = MapSerializer(String.serializer(), Int.serializer())

    init {
        runCatching {
            if (file?.isFile == true) counts.putAll(Json.decodeFromString(serializer, file.readText(Charsets.UTF_8)))
        }
    }

    @Synchronized fun count(questionId: String): Int = counts[questionId] ?: 0

    @Synchronized fun record(questionId: String) {
        counts[questionId] = (counts[questionId] ?: 0) + 1
        runCatching { file?.writeText(Json.encodeToString(serializer, counts), Charsets.UTF_8) }
    }
}

/**
 * Play order for one category in one game: shuffled with [seed] (stable for the whole game, so
 * repeated calls agree), then stably sorted so the least-played questions come first.
 */
/**
 * Categories for a random draw: the least-played first (ties shuffled), and every subject once before any
 * subject comes back, so a draw neither repeats last game's categories nor offers two of one subject.
 */
fun pickRandomCategories(all: List<String>, count: Int, subjectOf: (String) -> String,
    playCount: (String) -> Int, random: Random): List<String> {
    val ordered = all.shuffled(random).sortedBy(playCount)
    val picked = mutableListOf<String>()
    val subjects = mutableSetOf<String>()
    for (category in ordered) if (picked.size < count && subjects.add(subjectOf(category))) picked += category
    for (category in ordered) if (picked.size < count && category !in picked) picked += category
    return picked
}

fun <T> orderForPlay(items: List<T>, seed: Long, playCount: (T) -> Int): List<T> =
    items.shuffled(Random(seed)).sortedBy(playCount)
