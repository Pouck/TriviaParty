package com.example.triviaparty.model

import kotlinx.serialization.Serializable
import java.io.File

/** What a player can tell us about a question once its answer is shown. */
object FeedbackTags {
    val ALL = setOf(
        "good", "bad", "diff1", "diff2", "diff3",
        "wrong_answer", "unclear", "image_problem", "seen", "boring", "inappropriate", "comment"
    )
    const val MAX_TEXT = 300
    /** Taps and comments one phone may log for one question; the same buttons can be toggled a few times. */
    const val MAX_PER_PLAYER_QUESTION = 40
}

/** One line of feedback-log.jsonl: one tap, or one comment, from one phone. */
@Serializable
data class FeedbackLogEntry(
    val at: Long,
    val questionId: String,
    val category: String? = null,
    val prompt: String? = null,
    val teamId: String,
    val teamName: String,
    val playerId: String,
    val playerName: String? = null,
    val tag: String,
    /** False when the player took the tap back. */
    val on: Boolean = true,
    val text: String? = null,
    /** What the team typed, kept with "wrong answer" flags and comments so the ruling can be checked. */
    val answerText: String? = null
)

/**
 * Builds the log line for a feedback tap, or null when it should be ignored: unknown button, a
 * question that was never played, a team that is not in the game, or a comment with no text.
 */
fun GameSession.feedbackEntry(
    teamId: String, playerId: String, questionId: String,
    tag: String, on: Boolean, text: String, nowMs: Long
): FeedbackLogEntry? {
    if (tag !in FeedbackTags.ALL) return null
    val team = teams.firstOrNull { it.id == teamId } ?: return null
    val current = currentQuestion?.takeIf { it.id == questionId }
    if (current == null && questionId !in playedQuestionIds) return null
    val comment = text.trim().take(FeedbackTags.MAX_TEXT).ifBlank { null }
    if (tag == "comment" && comment == null) return null
    val answer = if (current != null && (tag == "wrong_answer" || tag == "comment")) typedAnswer(teamId) else null
    return FeedbackLogEntry(
        at = nowMs, questionId = questionId, category = current?.category, prompt = current?.prompt?.take(300),
        teamId = teamId, teamName = team.name, playerId = playerId,
        playerName = players.firstOrNull { it.id == playerId }?.name,
        tag = tag, on = on || tag == "comment", text = comment, answerText = answer
    )
}

/** Appends feedback lines to a file on the host phone. Failing to write must never disturb the game. */
class FeedbackLog(private val file: File) {
    @Synchronized fun append(line: String) { runCatching { file.appendText(line + "\n") } }
    @Synchronized fun readText(): String = runCatching { if (file.exists()) file.readText() else "" }.getOrDefault("")
}
