package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.model.LobbyDecision.*
import com.example.triviaparty.network.GameEvent
import com.example.triviaparty.network.GameServer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class HostlessLobbyTest {
    private fun team(id: String) = Team(id, "Team $id", sessionToken = "token-$id")
    private fun lobby(slots: Int, joined: List<String>, ready: List<String> = emptyList(), deadline: Long? = 1_000L) =
        GameSession("r", hostless = HostlessSetup(slots), teams = joined.map { team(it) }, readyTeamIds = ready, lobbyDeadlineMs = deadline)

    @Test fun startsWhenEverySlotIsFilledAndEveryTeamIsReady() {
        assertEquals(START, lobby(3, listOf("a", "b", "c"), listOf("a", "b", "c")).lobbyDecision(0))
        assertEquals(WAIT, lobby(3, listOf("a", "b", "c"), listOf("a", "b")).lobbyDecision(0))
        assertEquals(WAIT, lobby(3, listOf("a", "b"), listOf("a", "b")).lobbyDecision(0))   // a slot is still empty
    }

    @Test fun startsAtTheTimeoutWithAtLeastTwoTeams() {
        assertEquals(WAIT, lobby(4, listOf("a", "b")).lobbyDecision(999))
        assertEquals(START, lobby(4, listOf("a", "b")).lobbyDecision(1_000))
        assertEquals(EXTEND, lobby(4, listOf("a")).lobbyDecision(1_000))
        assertEquals(EXTEND, lobby(4, emptyList()).lobbyDecision(5_000))
    }

    @Test fun aHostedGameOrALaterPhaseNeverStartsByItself() {
        assertEquals(WAIT, GameSession("r", teams = listOf(team("a"), team("b")), readyTeamIds = listOf("a", "b")).lobbyDecision(9_999))
        assertEquals(WAIT, lobby(2, listOf("a", "b"), listOf("a", "b")).copy(state = GameState.CATEGORY_INTRO).lobbyDecision(9_999))
    }

    @Test fun aFullOrStartedGameRefusesNewTeams() {
        val full = lobby(2, listOf("a", "b"))
        assertEquals("La partie est complète.", full.hostlessJoinRefusal("Team c", "token-c"))
        assertNull(lobby(3, listOf("a", "b")).hostlessJoinRefusal("Team c", "token-c"))
        assertEquals("La partie a déjà commencé.", lobby(3, listOf("a")).copy(state = GameState.CATEGORY_INTRO).hostlessJoinRefusal("Team c", "token-c"))
    }

    @Test fun aTeamRejoinsWithItsOwnTokenOnly() {
        val full = lobby(2, listOf("a", "b")).copy(state = GameState.QUESTION_ACTIVE)
        assertNull(full.hostlessJoinRefusal("team a", "token-a"))
        assertEquals("Nom d’équipe déjà utilisé.", full.hostlessJoinRefusal("Team a", "someone-else"))
    }

    @Test fun teamModeLetsEveryTeammateJoinTheSameTeam() {
        val full = lobby(2, listOf("a", "b")).copy(teamMode = true)
        assertNull(full.hostlessJoinRefusal("Team a", "another-phone"))
        assertNull(full.copy(state = GameState.QUESTION_ACTIVE).hostlessJoinRefusal("Team a", "another-phone"))
        // A new team still needs a free slot, and a team that quit stays out.
        assertEquals("La partie est complète.", full.hostlessJoinRefusal("Team c", "token-c"))
        assertEquals("Vous avez quitté la partie.", full.copy(quitTeamIds = listOf("a")).hostlessJoinRefusal("Team a", "another-phone"))
    }

    @Test fun aHostedGameAcceptsEveryone() {
        assertNull(GameSession("r", teams = listOf(team("a"))).hostlessJoinRefusal("Team z", "t"))
    }

    // ---- through the server ----

    private fun state(s: GameServer): MutableStateFlow<GameSession> {
        @Suppress("UNCHECKED_CAST")
        return GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(s) as MutableStateFlow<GameSession>
    }
    private fun startGame(s: GameServer, slots: Int, teamMode: Boolean = false, teams: List<String> = emptyList()) {
        GameServer::class.java.getDeclaredMethod("handleHostStartGame", GameEvent.HostStartGame::class.java)
            .apply { isAccessible = true }.invoke(s, GameEvent.HostStartGame(emptyList(), teamMode = teamMode, hostless = HostlessSetup(slots)))
        state(s).value = s.gameSession.value.copy(teams = teams.map { team(it) })
    }
    private fun ready(s: GameServer, id: String, ready: Boolean = true) =
        GameServer::class.java.getDeclaredMethod("handleSetLobbyReady", GameEvent.SetLobbyReady::class.java)
            .apply { isAccessible = true }.invoke(s, GameEvent.SetLobbyReady(id, ready))
    private fun tick(s: GameServer) =
        GameServer::class.java.getDeclaredMethod("hostlessLobbyTick").apply { isAccessible = true }.invoke(s)

    @Test fun gameStartsWhenTheLastTeamIsReady() {
        val s = GameServer()
        try {
            startGame(s, 2, teams = listOf("a", "b"))
            ready(s, "a")
            assertEquals(GameState.LOBBY, s.gameSession.value.state)
            ready(s, "b")
            assertNotEquals(GameState.LOBBY, s.gameSession.value.state)
            assertEquals(emptyList<String>(), s.gameSession.value.readyTeamIds)
            assertNull(s.gameSession.value.lobbyDeadlineMs)
        } finally { s.stop() }
    }

    @Test fun aTeamCanTakeBackItsReadyBeforeTheLastOneIsIn() {
        val s = GameServer()
        try {
            startGame(s, 2, teams = listOf("a", "b"))
            ready(s, "a"); ready(s, "a", false); ready(s, "b")
            assertEquals(GameState.LOBBY, s.gameSession.value.state)
            assertEquals(listOf("b"), s.gameSession.value.readyTeamIds)
        } finally { s.stop() }
    }

    @Test fun timeoutStartsWithTheTeamsPresentAndDropsEmptySlots() {
        val s = GameServer()
        try {
            var now = 1_000_000L
            s.clock = { now }
            startGame(s, 5, teams = listOf("a", "b", "c"))
            // startGame ran before the clock was set up for this check, so set the deadline explicitly.
            state(s).value = s.gameSession.value.copy(lobbyDeadlineMs = now + HostlessTiming.LOBBY_TIMEOUT_MS)
            now += HostlessTiming.LOBBY_TIMEOUT_MS - 1
            tick(s)
            assertEquals(GameState.LOBBY, s.gameSession.value.state)
            now += 1
            tick(s)
            assertNotEquals(GameState.LOBBY, s.gameSession.value.state)
            assertEquals(3, s.gameSession.value.hostless?.teamSlots)
        } finally { s.stop() }
    }

    @Test fun timeoutWithOneTeamKeepsWaiting() {
        val s = GameServer()
        try {
            var now = 5_000L
            s.clock = { now }
            startGame(s, 4, teams = listOf("a"))
            state(s).value = s.gameSession.value.copy(lobbyDeadlineMs = now)
            tick(s)
            assertEquals(GameState.LOBBY, s.gameSession.value.state)
            assertEquals(now + HostlessTiming.LOBBY_TIMEOUT_MS, s.gameSession.value.lobbyDeadlineMs)
        } finally { s.stop() }
    }

    @Test fun hostlessGamesFollowTheTeamModeSetting() {
        val s = GameServer()
        try {
            startGame(s, 3, teamMode = true)
            assertTrue(s.gameSession.value.teamMode)
            startGame(s, 3, teamMode = false)
            assertFalse(s.gameSession.value.teamMode)
        } finally { s.stop() }
    }
}

class HostlessTestModeTest {
    private fun solo(testMode: Boolean) = GameSession("r", state = GameState.LOBBY, hostless = HostlessSetup(if (testMode) 1 else 2, testMode),
        teams = listOf(Team("a", "Solo", sessionToken = "t")), readyTeamIds = listOf("a"))

    @Test fun aSingleReadyTeamStartsAGameInTestMode() {
        assertEquals(LobbyDecision.START, solo(true).lobbyDecision(0))
    }

    @Test fun withoutTestModeOneTeamStillWaitsForAnother() {
        val s = solo(false).copy(lobbyDeadlineMs = 1_000L)
        assertEquals(LobbyDecision.EXTEND, s.lobbyDecision(2_000L))
    }

    @Test fun aLoneTeamVotesOnItsOwnDisputeInTestMode() {
        val q = Question.TextAnswer("w", "Test", "Question", acceptableAnswers = listOf("Yes"))
        val s = solo(true).copy(state = GameState.REVEAL_ANSWER, currentQuestion = q,
            submissions = mapOf("a" to AnswerSubmission("a", "w", AnswerValue.TextSelection("No"), true, 0L, 0, isCorrect = false, typedText = "No")))
        val opened = s.openContest("c", ContestKind.CONTEST, "a", "a", 0L)
        assertEquals(listOf("a"), opened.contests.single().voterIds)
        assertNull(solo(false).copy(state = GameState.REVEAL_ANSWER, currentQuestion = q, submissions = s.submissions)
            .openContest("c", ContestKind.CONTEST, "a", "a", 0L).contests.singleOrNull()?.voterIds?.firstOrNull())
    }
}
