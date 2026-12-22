package com.example.triviaparty.model

/** What a hostless game does next, in the place of the host's button press. */
enum class DriverStep { WAIT, CLOSE_VOTE, OFFER_WAGER, START_QUESTION, NEXT, GRADE_WRITTEN, RESOLVE_CONTESTS }

/** The waits where the next step is decided by the players' ready taps or a deadline. */
val READY_GATE_STATES = setOf(GameState.REVEAL_ANSWER, GameState.WAGER_RESULTS, GameState.ROUND_SUMMARY)

/** Names the wait the game is in; a different name means a new wait with a new deadline. */
fun GameSession.phaseKey(): String = "$state|$roundNumber|$currentCategory|${currentQuestion?.id}|${categoryWagerResultsShown}"

/** How long the current wait lasts, or null when the game is not waiting on a deadline. */
fun GameSession.phaseTimeoutMs(): Long? = when (state) {
    GameState.SUBJECT_VOTING -> HostlessTiming.CATEGORY_VOTE_MS
    GameState.CATEGORY_INTRO -> if (inSpecialRound) HostlessTiming.SPECIAL_INTRO_MS else HostlessTiming.CATEGORY_INTRO_MS
    GameState.WAGER_OPEN -> HostlessTiming.WAGER_MS
    in READY_GATE_STATES -> HostlessTiming.READY_MS
    else -> null
}

/**
 * The step the game takes now. A wait ends early when every connected team has acted (voted, placed
 * a wager, tapped ready), and otherwise at its deadline.
 */
fun GameSession.driverStep(nowMs: Long): DriverStep {
    if (hostless == null) return DriverStep.WAIT
    val due = phaseDeadlineMs?.let { nowMs >= it } ?: false
    val present = activeTeams(nowMs)
    return when (state) {
        GameState.SUBJECT_VOTING -> {
            val vote = subjectVoting
            if (vote != null && !vote.completed && (due || present.isNotEmpty() && present.all { it.id in vote.ballots }))
                DriverStep.CLOSE_VOTE else DriverStep.WAIT
        }
        // The first category has no wager: nobody has points to stake yet.
        GameState.CATEGORY_INTRO -> {
            val special = specialRound?.takeIf { inSpecialRound }
            val allAnswered = special != null && present.isNotEmpty() && present.all { it.id in special.volunteerIds || it.id in special.declinedIds }
            // The special round has no wager; it starts once every team has answered (took part or sat out) or the wait is over.
            if (special != null) (if (due || allAnswered) DriverStep.START_QUESTION else DriverStep.WAIT)
            else if (!due) DriverStep.WAIT else if (playedQuestionIds.isEmpty()) DriverStep.START_QUESTION else DriverStep.OFFER_WAGER
        }
        GameState.WAGER_OPEN ->
            if (due || present.isNotEmpty() && present.all { it.id in categoryWagers }) DriverStep.START_QUESTION else DriverStep.WAIT
        GameState.REVEAL_ANSWER -> {
            val open = contests.filter { it.open }
            // After the last question the final page follows: everyone gets a few seconds to read the answers first.
            val lastQuestion = playedQuestionIds.size >= totalRounds
            val startedMs = phaseDeadlineMs?.minus(HostlessTiming.READY_MS)
            val readOutcome = !lastQuestion || startedMs == null || nowMs >= startedMs + HostlessTiming.LAST_REVEAL_MIN_MS
            val windowOpen = contestWindowEndsMs?.let { nowMs < it } == true
            when {
                open.any { it.decided || nowMs >= it.deadlineMs } -> DriverStep.RESOLVE_CONTESTS
                open.isNotEmpty() || windowOpen -> DriverStep.WAIT
                due || readOutcome && present.isNotEmpty() && present.all { it.id in readyTeamIds } -> DriverStep.NEXT
                else -> DriverStep.WAIT
            }
        }
        in READY_GATE_STATES ->
            if (due || present.isNotEmpty() && present.all { it.id in readyTeamIds }) DriverStep.NEXT else DriverStep.WAIT
        GameState.ANSWER_REVIEW -> DriverStep.GRADE_WRITTEN
        else -> DriverStep.WAIT
    }
}
