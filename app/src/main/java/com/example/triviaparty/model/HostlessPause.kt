package com.example.triviaparty.model

/** Teams the game still waits for: not gone, and either connected or only just disconnected. */
fun GameSession.activeTeams(nowMs: Long): List<Team> = teams.filter { team ->
    team.id !in quitTeamIds && (team.isConnected || awaySince[team.id]?.let { nowMs - it < HostlessTiming.DISCONNECT_GRACE_MS } == true)
}

val GameSession.paused: Boolean get() = pausedByTeamId != null

/** Any team in the game can pause it once the lobby is over and until it ends. */
fun GameSession.canPause(teamId: String): Boolean = hostless != null && pausedByTeamId == null &&
    state != GameState.LOBBY && state != GameState.GAME_ENDED && teams.any { it.id == teamId } && teamId !in quitTeamIds

fun GameSession.pausedBy(teamId: String, nowMs: Long): GameSession =
    if (!canPause(teamId)) this else copy(pausedByTeamId = teamId, pausedAtMs = nowMs, resumeVotes = emptyList(), timerPaused = true)

/**
 * The team that paused resumes the game by itself. The other teams resume it only when all of them
 * ask, so one team cannot hold the game up.
 */
fun GameSession.resumeRequestedBy(teamId: String, nowMs: Long): GameSession {
    val pauser = pausedByTeamId ?: return this
    if (teams.none { it.id == teamId } || teamId in quitTeamIds) return this
    if (teamId == pauser) return resumed(nowMs)
    val votes = (resumeVotes + teamId).distinct()
    val others = teams.filter { it.id != pauser && it.id !in quitTeamIds }.map { it.id }
    return if (others.isNotEmpty() && votes.containsAll(others)) resumed(nowMs) else copy(resumeVotes = votes)
}

/** Resumes the game and pushes every running deadline back by the time it was paused. */
fun GameSession.resumed(nowMs: Long): GameSession {
    val paused = pausedAtMs?.let { (nowMs - it).coerceAtLeast(0) } ?: 0L
    return copy(
        pausedByTeamId = null, pausedAtMs = null, resumeVotes = emptyList(), timerPaused = false,
        phaseDeadlineMs = phaseDeadlineMs?.plus(paused),
        contestWindowEndsMs = contestWindowEndsMs?.plus(paused),
        contests = contests.map { if (it.open) it.copy(deadlineMs = it.deadlineMs + paused) else it },
        awaySince = awaySince.mapValues { it.value + paused })
}
