package com.example.triviaparty.model

/** Fixed waits of a hostless game. */
object HostlessTiming {
    /** How long the lobby waits for the missing teams once it is open. */
    const val LOBBY_TIMEOUT_MS = 180_000L
    /** The category vote closes by itself after this, or as soon as every team has voted. */
    const val CATEGORY_VOTE_MS = 30_000L
    /** The category is shown before wagers open. */
    const val CATEGORY_INTRO_MS = 8_000L
    /** The special round's introduction also holds the volunteering. */
    const val SPECIAL_INTRO_MS = 15_000L
    const val WAGER_MS = 15_000L
    /** The ready gate between questions. */
    const val READY_MS = 20_000L
    /** After the reveal, teams may contest typed answers for this long. */
    const val CONTEST_WINDOW_MS = 8_000L
    const val CONTEST_VOTE_MS = 15_000L
    /** Time to read the outcome of a vote before the game moves on. */
    const val RESULT_PAUSE_MS = 5_000L
    /** The last answers stay on screen at least this long before the final page, whatever the ready taps. */
    const val LAST_REVEAL_MIN_MS = 10_000L
    /** Typing an answer takes longer than saying it. */
    const val MIN_TYPED_ANSWER_SECONDS = 20
    const val MAX_CONTESTS = 3
    /** A team that drops keeps its place in every wait for this long. */
    const val DISCONNECT_GRACE_MS = 45_000L
}

/** What the lobby should do next. */
enum class LobbyDecision {
    WAIT,
    /** Every slot is filled and every team is ready, or time is up with at least two teams. */
    START,
    /** Time is up but fewer than two teams joined: keep waiting for another period. */
    EXTEND
}

/**
 * The lobby of a hostless game starts by itself: as soon as every slot is filled and every team is
 * ready, or when the timeout ends with at least two teams (the empty slots are then dropped).
 */
fun GameSession.lobbyDecision(nowMs: Long): LobbyDecision {
    val setup = hostless ?: return LobbyDecision.WAIT
    if (state != GameState.LOBBY) return LobbyDecision.WAIT
    val allReady = teams.isNotEmpty() && teams.all { it.id in readyTeamIds }
    if (teams.size >= setup.teamSlots && allReady) return LobbyDecision.START
    val deadline = lobbyDeadlineMs ?: return LobbyDecision.WAIT
    if (nowMs < deadline) return LobbyDecision.WAIT
    return if (teams.size >= setup.minTeams) LobbyDecision.START else LobbyDecision.EXTEND
}

/**
 * Why a team cannot join a hostless game, or null when it can. A team already in the game rejoins
 * with its own token; there is no host to approve anyone.
 */
fun GameSession.hostlessJoinRefusal(teamName: String, sessionToken: String): String? {
    val setup = hostless ?: return null
    val existing = teams.firstOrNull { it.name.equals(teamName.trim(), ignoreCase = true) }
    if (existing != null) {
        if (existing.id in quitTeamIds) return "Vous avez quitté la partie."
        // In team mode a team name is shared on purpose: every teammate joins it with their own phone.
        if (teamMode) return null
        return if (existing.sessionToken == sessionToken) null else "Nom d’équipe déjà utilisé."
    }
    if (state != GameState.LOBBY) return "La partie a déjà commencé."
    if (teams.size >= setup.teamSlots) return "La partie est complète."
    return null
}
