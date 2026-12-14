package com.example.triviaparty.model

import kotlinx.serialization.Serializable

/** The host's most recent accept/refuse decision, kept so it can be reversed without typing scores. */
@Serializable
data class LastJudgement(
    val teamId: String,
    val questionId: String,
    val correct: Boolean,
    /** Signed score change that decision applied to the team, not counting any share of the pot. */
    val points: Int,
    /** What that decision added to the pot: the buzzer penalty of a refused oral answer. */
    val potDelta: Int = 0,
    val written: Boolean
)

/** What reversing the last judgement would do: [oldPoints] are taken back, [newPoints] applied instead. */
data class JudgementReversal(val teamId: String, val teamName: String, val nowCorrect: Boolean,
    val oldPoints: Int, val newPoints: Int)

/** A refused oral answer costs the flat buzzer penalty, which goes to the pot. Written answers cost nothing. */
fun judgedWrongPenalty(written: Boolean): Int = if (written) 0 else Scoring.BUZZER_PENALTY

/** Null when there is nothing to reverse: no judgement, another question, or the answer was reset since. */
fun GameSession.pendingReversal(): JudgementReversal? {
    val last = lastJudgement ?: return null
    val question = currentQuestion?.takeIf { it.id == last.questionId } ?: return null
    if (state != GameState.QUESTION_ACTIVE && state != GameState.ANSWER_REVIEW && state != GameState.REVEAL_ANSWER) return null
    val submission = submissions[last.teamId]?.takeIf { it.questionId == question.id && it.isCorrect == last.correct } ?: return null
    val team = teams.find { it.id == last.teamId } ?: return null
    val nowCorrect = !last.correct
    val newPoints = if (nowCorrect) question.reward(submission.flipNumberWhenLocked, submission.elapsedSecondsInFlipWhenLocked)
        else -question.refusedAnswerPenalty(last.written)
    return JudgementReversal(team.id, team.name, nowCorrect, last.points, newPoints)
}

/**
 * Takes back the points (or penalty) of the last judgement and applies the opposite decision.
 * Anything settled afterwards for the question (pot share, wagers) is put back and settled again.
 */
fun GameSession.reverseLastJudgement(): GameSession? {
    val reversal = pendingReversal() ?: return null
    val last = lastJudgement ?: return null
    var result = unsettleCategoryWagers().unclaimPot()
    val potDelta = if (reversal.nowCorrect) 0 else -reversal.newPoints
    result = result.copy(
        wagerForfeitTeamIds = if (reversal.nowCorrect) result.wagerForfeitTeamIds - reversal.teamId
            else (result.wagerForfeitTeamIds + reversal.teamId).distinct(),
        teams = result.teams.map { if (it.id == reversal.teamId) it.copy(score = it.score - reversal.oldPoints + reversal.newPoints) else it },
        pot = result.pot - last.potDelta + potDelta,
        submissions = result.submissions + (reversal.teamId to submissions.getValue(reversal.teamId).copy(isCorrect = reversal.nowCorrect)),
        lastJudgement = last.copy(correct = reversal.nowCorrect, points = reversal.newPoints, potDelta = potDelta))
    // An answer accepted while the question was still open ends it, as accepting it would have.
    if (reversal.nowCorrect && state == GameState.QUESTION_ACTIVE) {
        result = result.copy(state = GameState.REVEAL_ANSWER, answerTimerTeamId = null,
            answerTimerRemainingSeconds = null, answerTimerRunning = false)
    }
    // Nothing is paid out until a written review has finished; an oral question pays out when it is revealed.
    return if (result.state == GameState.REVEAL_ANSWER) result.claimPot(result.correctTeamIds()).settleCategoryWagers() else result
}
