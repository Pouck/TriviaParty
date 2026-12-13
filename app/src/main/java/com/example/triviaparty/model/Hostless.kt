package com.example.triviaparty.model

import kotlinx.serialization.Serializable

/** Limits that apply to every game. */
object TeamLimits {
    const val MAX_NAME_LENGTH = 20
}

/**
 * A game that runs without a host. Set when the game is created; null means a normal hosted game.
 * [teamSlots] is how many teams the lobby waits for before the game can start. In [testMode] one
 * team is enough, so a single person can play through every screen alone.
 */
@Serializable
data class HostlessSetup(val teamSlots: Int = MIN_TEAMS, val testMode: Boolean = false) {
    companion object {
        const val MIN_TEAMS = 2
        /** As many team names as the TV layout shows. */
        const val MAX_TEAMS = 16
    }

    /** Fewest teams a game needs: two, or one in test mode. */
    val minTeams: Int get() = if (testMode) 1 else MIN_TEAMS

    /** The same setup with the team count held inside the allowed range. */
    fun normalized() = copy(teamSlots = teamSlots.coerceIn(minTeams, MAX_TEAMS))
}
