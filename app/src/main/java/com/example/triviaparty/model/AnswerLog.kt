package com.example.triviaparty.model

import kotlinx.serialization.Serializable

/** One typed answer and the ruling it got. Wrong ones are kept: they are what the room wants to read. */
@Serializable
data class AnswerAttempt(val teamId: String, val text: String, val correct: Boolean)

/** Adds a typed answer to the current question's log; blank text (a pass, a bare buzz) is not an answer. */
fun GameSession.logAnswer(teamId: String, text: String?, correct: Boolean): GameSession {
    val clean = text?.trim().orEmpty()
    if (clean.isEmpty() || clean == "BUZZ") return this
    return copy(answerLog = answerLog + AnswerAttempt(teamId, clean, correct))
}

/** What a refused answer costs for this question: oral and "Qui suis-je ?" answers pay the buzzer penalty. */
fun Question.refusedAnswerPenalty(written: Boolean): Int =
    if (!written || this is Question.GuessWho) Scoring.BUZZER_PENALTY else 0
