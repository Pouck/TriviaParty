package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.model.DriverStep.*
import com.example.triviaparty.network.GameEvent
import com.example.triviaparty.network.GameServer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class HostlessPauseTest {
    private fun team(id: String, connected: Boolean = true) = Team(id, "Team $id", sessionToken = "t$id", isConnected = connected)
    private fun game(vararg teams: Team, state: GameState = GameState.QUESTION_ACTIVE) =
        GameSession("r", state = state, hostless = HostlessSetup(teams.size), teams = teams.toList(),
            phaseDeadlineMs = 10_000L, contestWindowEndsMs = 8_000L)

    // ---- a team that dropped is waited for, but not for ever ----

    @Test fun aDisconnectedTeamKeepsItsPlaceDuringTheGracePeriod() {
        val s = game(team("a"), team("b", connected = false), state = GameState.REVEAL_ANSWER).copy(awaySince = mapOf("b" to 1_000L), readyTeamIds = listOf("a"), contestWindowEndsMs = 0)
        assertEquals(listOf("a", "b"), s.activeTeams(1_000L + HostlessTiming.DISCONNECT_GRACE_MS - 1).map { it.id })
        assertEquals(listOf("a"), s.activeTeams(1_000L + HostlessTiming.DISCONNECT_GRACE_MS).map { it.id })
        assertEquals(WAIT, s.driverStep(5_000L))                                            // b may still come back
        assertEquals(NEXT, s.driverStep(1_000L + HostlessTiming.DISCONNECT_GRACE_MS))       // then the game moves on without it
    }

    @Test fun aTeamThatQuitIsNeverWaitedFor() {
        val s = game(team("a"), team("b"), state = GameState.REVEAL_ANSWER).copy(quitTeamIds = listOf("b"), readyTeamIds = listOf("a"), contestWindowEndsMs = 0)
        assertEquals(NEXT, s.driverStep(0))
    }

    // ---- pause ----

    @Test fun anyTeamMayPauseOnceTheGameIsRunning() {
        assertTrue(game(team("a"), team("b")).canPause("a"))
        assertFalse(game(team("a"), team("b"), state = GameState.LOBBY).canPause("a"))
        assertFalse(game(team("a"), team("b"), state = GameState.GAME_ENDED).canPause("a"))
        assertFalse(game(team("a"), team("b")).copy(hostless = null).canPause("a"))
        assertFalse(game(team("a"), team("b")).pausedBy("a", 0).canPause("b"))               // already paused
    }

    @Test fun thePausingTeamResumesAtOnceAndDeadlinesMoveByThePauseLength() {
        val open = Contest("c", "q", ContestKind.CONTEST, "a", "a", true, listOf("b"), deadlineMs = 20_000L)
        val s = game(team("a"), team("b")).copy(contests = listOf(open)).pausedBy("a", 1_000L)
        assertTrue(s.paused); assertTrue(s.timerPaused)
        val back = s.resumeRequestedBy("a", 61_000L)
        assertFalse(back.paused); assertFalse(back.timerPaused)
        assertEquals(70_000L, back.phaseDeadlineMs); assertEquals(68_000L, back.contestWindowEndsMs)
        assertEquals(80_000L, back.contests.single().deadlineMs)
    }

    @Test fun otherTeamsResumeOnlyWhenAllOfThemAsk() {
        val s = game(team("a"), team("b"), team("c")).pausedBy("a", 0)
        val one = s.resumeRequestedBy("b", 5_000L)
        assertTrue(one.paused); assertEquals(listOf("b"), one.resumeVotes)
        assertTrue(one.resumeRequestedBy("b", 6_000L).paused)                                // asking twice is not asking more
        assertFalse(one.resumeRequestedBy("c", 7_000L).paused)
    }

    @Test fun aTeamThatQuitIsNotNeededToOverrideAPause() {
        val s = game(team("a"), team("b"), team("c")).copy(quitTeamIds = listOf("c")).pausedBy("a", 0)
        assertFalse(s.resumeRequestedBy("b", 1_000L).paused)
    }

    // ---- through the server ----

    @Suppress("UNCHECKED_CAST") private fun state(s: GameServer) =
        GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(s) as MutableStateFlow<GameSession>
    private fun call(s: GameServer, name: String, event: GameEvent) =
        GameServer::class.java.getDeclaredMethod(name, event.javaClass).apply { isAccessible = true }.invoke(s, event)
    private fun tick(s: GameServer) = GameServer::class.java.getDeclaredMethod("hostlessTick").apply { isAccessible = true }.invoke(s)
    private fun running(teams: Int = 3): GameServer {
        val s = GameServer()
        s.clock = { 1_000_000L }
        state(s).value = s.gameSession.value.copy(hostless = HostlessSetup(teams), state = GameState.CATEGORY_INTRO,
            currentQuestion = Question.MultipleChoice("q", "Test", "Q", options = listOf("A", "B"), correctOptionIndex = 0),
            teams = (0 until teams).map { team(('a' + it).toString()) })
        return s
    }

    @Test fun nothingAdvancesWhilePaused() {
        val s = running(2)
        try {
            var t = 1_000_000L
            s.clock = { t }
            tick(s)                                                   // the category intro begins
            call(s, "handlePauseGame", GameEvent.PauseGame("a"))
            t += HostlessTiming.CATEGORY_INTRO_MS * 3; tick(s)
            assertEquals(GameState.CATEGORY_INTRO, s.gameSession.value.state)
            call(s, "handleResumeGame", GameEvent.ResumeGame("a"))   // the intro still has all its time
            tick(s)
            assertEquals(GameState.CATEGORY_INTRO, s.gameSession.value.state)
            t += HostlessTiming.CATEGORY_INTRO_MS; tick(s)
            assertEquals(GameState.QUESTION_ACTIVE, s.gameSession.value.state)
        } finally { s.stop() }
    }

    @Test fun aTeamThatDropsIsAwayFromThatMomentAndNotWhenItIsBack() {
        val s = running(2)
        try {
            GameServer::class.java.getDeclaredMethod("markTeamDisconnected", String::class.java).apply { isAccessible = true }.invoke(s, "b")
            assertEquals(1_000_000L, s.gameSession.value.awaySince["b"])
            assertFalse(s.gameSession.value.teams.first { it.id == "b" }.isConnected)
            state(s).value = s.gameSession.value.copy(teams = s.gameSession.value.teams.map { it.copy(isConnected = true) })
            tick(s)
            assertTrue(s.gameSession.value.awaySince.isEmpty())
        } finally { s.stop() }
    }

    @Test fun quittingKeepsTheScoreAndOneTeamLeftEndsTheGame() {
        val s = running(2)
        try {
            state(s).value = s.gameSession.value.copy(teams = listOf(team("a").copy(score = 40), team("b").copy(score = 10)))
            call(s, "handleQuitGame", GameEvent.QuitGame("b"))
            assertEquals(GameState.GAME_ENDED, s.gameSession.value.state)
            assertEquals(10, s.gameSession.value.teams.first { it.id == "b" }.score)
            assertEquals("Vous avez quitté la partie.", s.gameSession.value.hostlessJoinRefusal("Team b", "tb"))
        } finally { s.stop() }
    }

    @Test fun leavingTheLobbyFreesTheSlot() {
        val s = running(3)
        try {
            state(s).value = s.gameSession.value.copy(state = GameState.LOBBY, readyTeamIds = listOf("b"))
            call(s, "handleQuitGame", GameEvent.QuitGame("b"))
            assertEquals(listOf("a", "c"), s.gameSession.value.teams.map { it.id })
            assertTrue(s.gameSession.value.quitTeamIds.isEmpty()); assertTrue(s.gameSession.value.readyTeamIds.isEmpty())
            assertNull(s.gameSession.value.hostlessJoinRefusal("Team b", "tb"))           // it may come back
        } finally { s.stop() }
    }

    @Test fun theGameGoesOnWhenTwoTeamsRemain() {
        val s = running(3)
        try {
            call(s, "handleQuitGame", GameEvent.QuitGame("c"))
            assertEquals(GameState.CATEGORY_INTRO, s.gameSession.value.state)
            assertEquals(listOf("c"), s.gameSession.value.quitTeamIds)
        } finally { s.stop() }
    }

    @Test fun thePausingTeamLeavingResumesTheGame() {
        val s = running(3)
        try {
            call(s, "handlePauseGame", GameEvent.PauseGame("a"))
            call(s, "handleQuitGame", GameEvent.QuitGame("a"))
            assertFalse(s.gameSession.value.paused)
        } finally { s.stop() }
    }
}
