package com.example.triviaparty.model

import kotlinx.serialization.Serializable

/**
 * One scoring rule for every question: a flat reward that never depends on speed. Only "Qui suis-je ?"
 * pays less as clues (or picture steps) go by. Refused buzzer answers cost a flat penalty that goes
 * into a pot, which the next correct answer collects.
 */
object Scoring {
    const val REWARD = 20
    const val CLUE_STEP = 5
    const val MAX_CLUES = 4
    const val BUZZER_PENALTY = 5
    /** Every question lines up with the 32 s Anitra track; a picture reveals in [MAX_CLUES] steps of this track. */
    const val QUESTION_SECONDS = 32
    /** One text clue: about 14 s of music (Anitra intro and cat theme) and a short answering gap. */
    const val CLUE_SECONDS = 16
    /** Fixed category wager stakes. Any of them may be chosen whatever the team's score. */
    val STAKES = listOf(10, 20, 30, 40)
    val MAX_STAKE = STAKES.max()

    /** A stake is one of the fixed amounts, or 0 for no wager. */
    fun isValidStake(amount: Int) = amount == 0 || amount in STAKES
}

/** What a correct answer pays, before any pot: 20, or 20, 15, 10, 5 over the clues or picture steps. */
fun Question.reward(flipNumber: Int, elapsedSecondsInFlip: Int = 0): Int {
    val step = when {
        this is Question.GuessWho && imageRevealMode != ImageRevealMode.NONE ->
            elapsedSecondsInFlip.coerceAtLeast(0) / (Scoring.QUESTION_SECONDS / Scoring.MAX_CLUES)
        this is Question.GuessWho -> flipNumber
        else -> 0
    }
    return Scoring.REWARD - Scoring.CLUE_STEP * step.coerceIn(0, Scoring.MAX_CLUES - 1)
}

/** Points taken from teams that were collected for the next correct answer, and who got how much of them. */
@Serializable
data class PotClaim(val questionId: String, val potBefore: Int, val shares: Map<String, Int>)

/**
 * The pot goes to the correct teams in equal whole shares; what does not divide stays in the pot.
 * A pot smaller than the number of winners just keeps growing.
 */
fun GameSession.claimPot(winnerIds: Collection<String>): GameSession {
    val question = currentQuestion ?: return this
    val winners = winnerIds.distinct().filter { id -> teams.any { it.id == id } }
    // Points lost on this very question only become available from the next one, so a team never wins back its own penalties.
    val available = claimablePot()
    if (winners.isEmpty() || available <= 0) return this
    val share = available / winners.size
    if (share == 0) return this
    return copy(
        teams = teams.map { if (it.id in winners) it.copy(score = it.score + share) else it },
        pot = pot - share * winners.size,
        potClaim = PotClaim(question.id, pot, winners.associateWith { share }))
}

/** What the pot held before this question's first penalty went in. */
@Serializable
data class PotMark(val questionId: String, val amount: Int)

/** Adds a penalty to the pot, remembering what the pot held before this question so the penalty can wait. */
fun GameSession.withPenaltyInPot(penalty: Int): GameSession {
    if (penalty <= 0) return this
    val id = currentQuestion?.id
    val mark = if (id != null && potBeforeQuestion?.questionId != id) PotMark(id, pot) else potBeforeQuestion
    return copy(pot = pot + penalty, potBeforeQuestion = mark)
}

/** The part of the pot a correct answer to this question can take: penalties paid on this question wait for the next one. */
fun GameSession.claimablePot(): Int {
    val mark = potBeforeQuestion?.takeIf { it.questionId == currentQuestion?.id } ?: return pot
    return minOf(pot, mark.amount)
}

/** Puts a claim made on this question back, so the answer can be judged the other way. */
fun GameSession.unclaimPot(): GameSession {
    val claim = potClaim?.takeIf { it.questionId == currentQuestion?.id } ?: return this
    return copy(teams = teams.map { it.copy(score = it.score - (claim.shares[it.id] ?: 0)) },
        pot = claim.potBefore, potClaim = null)
}

/** Teams whose answer to the current question has been accepted. */
fun GameSession.correctTeamIds(): List<String> {
    val id = currentQuestion?.id ?: return emptyList()
    return submissions.values.filter { it.questionId == id && it.isLocked && it.isCorrect == true }.map { it.teamId }
}
