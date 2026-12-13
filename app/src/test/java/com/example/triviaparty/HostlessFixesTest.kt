package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.network.GameEvent
import com.example.triviaparty.network.GameServer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class HostlessFixesTest {
    @Suppress("UNCHECKED_CAST") private fun state(s: GameServer) =
        GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(s) as MutableStateFlow<GameSession>
    private fun call(s: GameServer, name: String, event: GameEvent) =
        GameServer::class.java.getDeclaredMethod(name, event.javaClass).apply { isAccessible = true }.invoke(s, event)

    @Test fun aTeamRefusedOnceLosesItsStakeEvenIfALaterClueLetsItAnswerRight() {
        val q = Question.GuessWho("g", "Test", clues = listOf("1", "2", "3", "4"), acceptableAnswers = listOf("Yes"))
        val teams = listOf(Team("a", "A", sessionToken = "ta"), Team("b", "B", sessionToken = "tb"))
        val wrong = GameSession("r", state = GameState.QUESTION_ACTIVE, currentQuestion = q, teams = teams,
            submissions = mapOf("a" to AnswerSubmission("a", "g", AnswerValue.TextSelection("BUZZ"), true, 0L, 0)),
            categoryWagerQuestionId = "g", categoryWagers = mapOf("a" to 20), categoryWagerLimits = mapOf("a" to 40, "b" to 40))
            .rejectOralAnswer("a")
        assertEquals(listOf("a"), wrong.wagerForfeitTeamIds)
        // a later clue clears the submissions, and the team now answers correctly
        val later = wrong.copy(submissions = mapOf("a" to AnswerSubmission("a", "g", AnswerValue.TextSelection("BUZZ"), true, 0L, 1, isCorrect = true)))
        val settled = later.settleCategoryWagers()
        assertEquals(false, settled.categoryWagerResults.single { it.teamId == "a" }.correct)
        assertEquals(-20, settled.categoryWagerResults.single { it.teamId == "a" }.delta)
    }

    @Test fun aReadyTapOnANewScreenIsNotWipedByTheNextTick() {
        val s = GameServer()
        try {
            val q = Question.MultipleChoice("m", "Test", "Q", options = listOf("A", "B"), correctOptionIndex = 0)
            state(s).value = s.gameSession.value.copy(state = GameState.REVEAL_ANSWER, currentQuestion = q, hostless = HostlessSetup(2),
                teams = listOf("a", "b").map { Team(it, "T$it", sessionToken = "t$it") }, phaseId = "an earlier screen", readyTeamIds = emptyList())
            call(s, "handleSetLobbyReady", GameEvent.SetLobbyReady("a", true))
            GameServer::class.java.getDeclaredMethod("hostlessTick").apply { isAccessible = true }.invoke(s)
            assertEquals(listOf("a"), s.gameSession.value.readyTeamIds)
        } finally { s.stop() }
    }
}
