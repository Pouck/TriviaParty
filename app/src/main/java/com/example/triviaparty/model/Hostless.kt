package com.example.triviaparty.model

import kotlinx.serialization.Serializable

/** Limits that apply to every game. */
object TeamLimits {
    const val MAX_NAME_LENGTH = 20
}

/**
 * A game that runs without a host. Set when the game is created; null means a normal hosted game.
 * [teamSlots] is how many teams the lobby waits for before the game can start.
 */
@Serializable
data class HostlessSetup(val teamSlots: Int = MIN_TEAMS) {
    companion object {
        const val MIN_TEAMS = 2
        /** As many team names as the TV layout shows. */
        const val MAX_TEAMS = 16
    }

    /** The same setup with the team count held inside the allowed range. */
    fun normalized() = copy(teamSlots = teamSlots.coerceIn(MIN_TEAMS, MAX_TEAMS))
}
