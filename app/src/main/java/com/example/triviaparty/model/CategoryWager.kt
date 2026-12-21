package com.example.triviaparty.model

import kotlinx.serialization.Serializable

@Serializable
data class CategoryWagerResult(val teamId: String, val teamName: String, val amount: Int,
    val correct: Boolean, val delta: Int)

@Serializable enum class CategoryWagerStatus { PENDING, ACCEPTED, REJECTED }

@Serializable
data class CategoryWagerProposal(
    val id:String,
    val amount:Int,
    val proposerPlayerId:String,
    /** Connected teammates captured when this proposal was made. */
    val eligiblePlayerIds:List<String>,
    val approvedPlayerIds:List<String> = emptyList(),
    val rejectedPlayerIds:List<String> = emptyList(),
    val status:CategoryWagerStatus = CategoryWagerStatus.PENDING
) {
    val approvalThreshold:Int get()=eligiblePlayerIds.size/2+1
}

/** Stakes are fixed buttons and may exceed the score: a team can borrow against the points it hopes to win. */
fun categoryWagerLimit(): Int = Scoring.MAX_STAKE

/** Top three teams plus every team tied with the third team. */
fun List<Team>.leadersWithTies(): List<Team> {
    val sorted = sortedWith(compareByDescending<Team> { it.score }.thenBy { it.name })
    val cutoff = sorted.getOrNull(2)?.score ?: return sorted
    return sorted.takeWhile { it.score >= cutoff }
}

/**
 * Called after the question's reward and pot are settled. A correct answer wins the stake; a missing
 * or incorrect one loses it, and the lost stakes go into the pot for the next correct answer.
 */
fun GameSession.settleCategoryWagers(): GameSession {
    if (categoryWagerSettled || categoryWagerQuestionId == null || currentQuestion?.id != categoryWagerQuestionId) return this
    val results = teams.filter { it.id in categoryWagerLimits }.map { team ->
        val amount = (categoryWagers[team.id] ?: 0).coerceIn(0, categoryWagerLimits.getValue(team.id))
        val sub = submissions[team.id]
        val correct = sub?.questionId == categoryWagerQuestionId && sub.isLocked && sub.isCorrect == true && team.id !in wagerForfeitTeamIds
        CategoryWagerResult(team.id, team.name, amount, correct, if (correct) amount else -amount)
    }
    val deltas = results.associate { it.teamId to it.delta }
    // Lost stakes wait in the pot for the next question, like a penalty.
    return withPenaltyInPot(results.filter { !it.correct }.sumOf { it.amount }).copy(teams = teams.map { it.copy(score = it.score + (deltas[it.id] ?: 0)) },
        // A hostless game shows each stake's outcome above the team's tile instead of stopping on a results screen.
        categoryWagerResults = results, categoryWagerSettled = true,
        categoryWagerResultsShown = categoryWagerResultsShown || hostless != null)
}

/** Takes a settlement back, including the stakes it put in the pot, so the question can be judged again. */
fun GameSession.unsettleCategoryWagers(): GameSession {
    if (!categoryWagerSettled || currentQuestion?.id != categoryWagerQuestionId) return this
    val taken = categoryWagerResults.associate { it.teamId to it.delta }
    return copy(teams = teams.map { it.copy(score = it.score - (taken[it.id] ?: 0)) },
        pot = pot - categoryWagerResults.filter { !it.correct }.sumOf { it.amount },
        categoryWagerResults = emptyList(), categoryWagerSettled = false)
}
