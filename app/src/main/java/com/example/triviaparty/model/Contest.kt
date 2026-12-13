package com.example.triviaparty.model

import kotlinx.serialization.Serializable

@Serializable
enum class ContestKind {
    /** A team asked for the ruling on a typed answer to be changed. */
    CONTEST,
    /** The answer was close to an accepted one, so the teams decide without anyone asking. */
    NEAR_MISS
}

@Serializable
enum class ContestOutcome { APPLIED, KEPT }

/**
 * One dispute over a typed answer, settled by the other teams. [toCorrect] is the ruling the vote can
 * bring about for [targetTeamId]; [voterIds] are fixed when the dispute opens.
 */
@Serializable
data class Contest(
    val id: String,
    val questionId: String,
    val kind: ContestKind,
    val targetTeamId: String,
    /** The team that asked; null for a near miss. */
    val byTeamId: String?,
    val toCorrect: Boolean,
    val voterIds: List<String>,
    /** Voter team id to whether it approves the change. */
    val votes: Map<String, Boolean> = emptyMap(),
    val deadlineMs: Long,
    val outcome: ContestOutcome? = null
) {
    val open: Boolean get() = outcome == null
    /** Everyone who may vote has voted. */
    val decided: Boolean get() = votes.keys.containsAll(voterIds)
    /** A majority of all voters approves: no vote counts as "no change", and a tie keeps the ruling. */
    val passes: Boolean get() = votes.values.count { it } * 2 > voterIds.size
}

/** What the team typed for the current question, or null when it passed, only buzzed, or typed nothing. */
fun GameSession.typedAnswer(teamId: String): String? {
    val submission = submissions[teamId]?.takeIf { it.questionId == currentQuestion?.id && !it.declined } ?: return null
    return (submission.typedText ?: (submission.answer as? AnswerValue.TextSelection)?.text)
        ?.takeIf { it.isNotBlank() && it != "BUZZ" }
}

private fun Question.hasTypedAnswer() = this is Question.TextAnswer || this is Question.GuessWho

/**
 * A team may ask to refuse another team's accepted answer, or to accept its own refused one. Only
 * typed answers can be disputed, once per answer, during the contest window, and a team has a few
 * contests per game.
 */
fun GameSession.canContest(byTeamId: String, targetTeamId: String, nowMs: Long): Boolean {
    if (hostless == null || state != GameState.REVEAL_ANSWER) return false
    val question = currentQuestion?.takeIf { it.hasTypedAnswer() } ?: return false
    if (nowMs >= (contestWindowEndsMs ?: return false)) return false
    if (teams.none { it.id == byTeamId } || teams.none { it.id == targetTeamId }) return false
    if (typedAnswer(targetTeamId) == null) return false
    val ruling = submissions[targetTeamId]?.isCorrect ?: return false
    val allowed = if (byTeamId == targetTeamId) !ruling else ruling
    if (!allowed) return false
    if (contests.any { it.questionId == question.id && it.targetTeamId == targetTeamId }) return false
    val pending = contests.count { it.open && it.byTeamId == byTeamId }
    return (contestQuotaUsed[byTeamId] ?: 0) + pending < HostlessTiming.MAX_CONTESTS
}

fun GameSession.openContest(id: String, kind: ContestKind, byTeamId: String?, targetTeamId: String, nowMs: Long): GameSession {
    val question = currentQuestion ?: return this
    val ruling = submissions[targetTeamId]?.isCorrect ?: return this
    val excluded = byTeamId ?: targetTeamId
    val others = activeTeams(nowMs).filter { it.id != excluded }.map { it.id }
    // Alone in test mode there is nobody else to ask, so the lone team votes on its own dispute.
    val voters = if (others.isEmpty() && hostless?.testMode == true) listOf(excluded) else others
    val contest = Contest(id, question.id, kind, targetTeamId, byTeamId, toCorrect = !ruling, voterIds = voters,
        deadlineMs = nowMs + HostlessTiming.CONTEST_VOTE_MS)
    return copy(contests = contests + contest)
}

/** Null when the vote is not allowed: unknown or closed contest, someone who may not vote, or a second vote. */
fun GameSession.castContestVote(teamId: String, contestId: String, approve: Boolean): GameSession? {
    val contest = contests.firstOrNull { it.id == contestId && it.open } ?: return null
    if (teamId !in contest.voterIds || teamId in contest.votes) return null
    return copy(
        contests = contests.map { if (it.id == contestId) it.copy(votes = it.votes + (teamId to approve)) else it },
        voteBanners = voteBanners + (teamId to approve))
}

/** Settles every open dispute whose voters have all voted or whose time is up. */
fun GameSession.resolveDueContests(nowMs: Long): GameSession {
    var result = this
    for (contest in contests.filter { it.open && (it.decided || nowMs >= it.deadlineMs) }) {
        val applied = contest.passes
        if (applied) result = result.applyVerdict(contest.targetTeamId, contest.toCorrect) ?: result
        val failedAsk = !applied && contest.kind == ContestKind.CONTEST && contest.byTeamId != null
        result = result.copy(
            contests = result.contests.map { if (it.id == contest.id) it.copy(outcome = if (applied) ContestOutcome.APPLIED else ContestOutcome.KEPT) else it },
            contestQuotaUsed = if (failedAsk) result.contestQuotaUsed + (contest.byTeamId!! to ((result.contestQuotaUsed[contest.byTeamId] ?: 0) + 1)) else result.contestQuotaUsed)
    }
    return result
}

/**
 * Changes the ruling on one team's answer after the reveal: takes back what the old ruling gave or
 * cost, applies the new one, and settles the pot and wagers again. Null when nothing can change.
 */
fun GameSession.applyVerdict(teamId: String, nowCorrect: Boolean): GameSession? {
    if (state != GameState.REVEAL_ANSWER) return null
    val question = currentQuestion ?: return null
    val submission = submissions[teamId]?.takeIf { it.questionId == question.id && !it.declined } ?: return null
    val was = submission.isCorrect ?: return null
    if (was == nowCorrect) return null
    val oral = currentCategoryAnswerMode != CategoryAnswerMode.WRITTEN &&
        (question.isOralBuzzerQuestion() || currentCategoryAnswerMode == CategoryAnswerMode.BUZZER)
    val reward = question.reward(submission.flipNumberWhenLocked, submission.elapsedSecondsInFlipWhenLocked)
    fun points(correct: Boolean) = if (correct) reward else if (oral) -Scoring.BUZZER_PENALTY else 0
    fun potShare(correct: Boolean) = if (!correct && oral) Scoring.BUZZER_PENALTY else 0
    val reopened = unsettleCategoryWagers().unclaimPot()
    val changed = reopened.copy(
        teams = reopened.teams.map { if (it.id == teamId) it.copy(score = it.score - points(was) + points(nowCorrect)) else it },
        pot = reopened.pot - potShare(was) + potShare(nowCorrect),
        submissions = reopened.submissions + (teamId to submission.copy(isCorrect = nowCorrect)))
    return changed.claimPot(changed.correctTeamIds()).settleCategoryWagers()
}

/** One line of the contest log: what the teams argued about and how they ruled. */
@Serializable
data class ContestLogEntry(
    val questionId: String,
    val prompt: String,
    val acceptedAnswers: List<String>,
    val typedAnswer: String?,
    val kind: ContestKind,
    val toCorrect: Boolean,
    val outcome: ContestOutcome,
    val approvals: Int,
    val voters: Int
)

fun GameSession.logEntryFor(contest: Contest): ContestLogEntry? {
    val question = currentQuestion?.takeIf { it.id == contest.questionId } ?: return null
    val accepted = when (question) {
        is Question.TextAnswer -> question.acceptableAnswers
        is Question.GuessWho -> question.acceptableAnswers
        else -> emptyList()
    }
    return ContestLogEntry(question.id, question.prompt, accepted, typedAnswer(contest.targetTeamId), contest.kind, contest.toCorrect,
        contest.outcome ?: return null, contest.votes.values.count { it }, contest.voterIds.size)
}

/** The vote in progress, in words for the TV. */
fun GameSession.openContestText(): String? {
    val contest = contests.firstOrNull { it.open } ?: return null
    val target = teams.firstOrNull { it.id == contest.targetTeamId }?.name ?: return null
    val typed = typedAnswer(contest.targetTeamId) ?: "…"
    val ask = if (contest.toCorrect) "accepter" else "refuser"
    return "Vote : « $typed » de $target — $ask ? (${contest.votes.size}/${contest.voterIds.size})"
}
