package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.model.DriverStep.*
import com.example.triviaparty.network.GameEvent
import com.example.triviaparty.network.GameServer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class HostlessDriverTest {
    private fun team(id: String, connected: Boolean = true) = Team(id, "Team $id", sessionToken = "token-$id", isConnected = connected)
    private fun game(state: GameState, teams: List<Team> = listOf(team("a"), team("b")), deadline: Long? = 1_000L, f: GameSession.() -> GameSession = { this }) =
        GameSession("r", state = state, hostless = HostlessSetup(teams.size), teams = teams, phaseDeadlineMs = deadline).f()

    // ---- pure rules ----

    @Test fun aHostedGameNeverMovesByItself() {
        assertEquals(WAIT, GameSession("r", state = GameState.CATEGORY_INTRO, phaseDeadlineMs = 0).driverStep(99))
    }

    @Test fun categoryIntroLastsUntilItsDeadline() {
        assertEquals(WAIT, game(GameState.CATEGORY_INTRO).driverStep(999))
        assertEquals(OFFER_WAGER, game(GameState.CATEGORY_INTRO) { copy(playedQuestionIds = listOf("earlier")) }.driverStep(1_000))
        assertEquals(START_QUESTION, game(GameState.CATEGORY_INTRO).driverStep(1_000))   // the very first category has no wager
    }

    @Test fun theSpecialRoundStartsOnceEveryTeamHasAnsweredItsInvitation() {
        fun special(volunteers: List<String>, declined: List<String>) = game(GameState.CATEGORY_INTRO, deadline = 60_000L) {
            copy(currentCategory = SpecialRoundRules.NAME,
                specialRound = SpecialRound(SpecialRoundRules.NAME, volunteerIds = volunteers, declinedIds = declined))
        }
        assertEquals(WAIT, special(listOf("a"), emptyList()).driverStep(0))
        assertEquals(START_QUESTION, special(listOf("a", "b"), emptyList()).driverStep(0))
        assertEquals(START_QUESTION, special(listOf("a"), listOf("b")).driverStep(0))      // sitting out is an answer too
        assertEquals(START_QUESTION, special(emptyList(), emptyList()).driverStep(60_000))
    }

    @Test fun wagersEndWhenEveryConnectedTeamHasChosenOrAtTheDeadline() {
        assertEquals(WAIT, game(GameState.WAGER_OPEN) { copy(categoryWagers = mapOf("a" to 10)) }.driverStep(0))
        assertEquals(START_QUESTION, game(GameState.WAGER_OPEN) { copy(categoryWagers = mapOf("a" to 10, "b" to 0)) }.driverStep(0))
        assertEquals(START_QUESTION, game(GameState.WAGER_OPEN) { copy(categoryWagers = mapOf("a" to 10)) }.driverStep(1_000))
        // a team that is away is not waited for
        assertEquals(START_QUESTION, game(GameState.WAGER_OPEN, listOf(team("a"), team("b", connected = false))) { copy(categoryWagers = mapOf("a" to 10)) }.driverStep(0))
    }

    @Test fun theReadyGateOpensWhenEveryConnectedTeamIsReadyOrAtTheDeadline() {
        for (state in listOf(GameState.REVEAL_ANSWER, GameState.WAGER_RESULTS, GameState.ROUND_SUMMARY)) {
            assertEquals(WAIT, game(state) { copy(readyTeamIds = listOf("a")) }.driverStep(0))
            assertEquals(NEXT, game(state) { copy(readyTeamIds = listOf("a", "b")) }.driverStep(0))
            assertEquals(NEXT, game(state).driverStep(1_000))
        }
    }

    @Test fun nobodyPresentMeansWaitingForTheDeadline() {
        val away = listOf(team("a", connected = false), team("b", connected = false))
        assertEquals(WAIT, game(GameState.REVEAL_ANSWER, away).driverStep(0))
        assertEquals(NEXT, game(GameState.REVEAL_ANSWER, away).driverStep(1_000))
    }

    @Test fun theVoteClosesWhenEveryTeamHasVotedOrAtTheDeadline() {
        val vote = SubjectVoting(VoteSettings(1), listOf("x", "y"))
        assertEquals(WAIT, game(GameState.SUBJECT_VOTING) { copy(subjectVoting = vote.copy(ballots = mapOf("a" to listOf("x")))) }.driverStep(0))
        assertEquals(CLOSE_VOTE, game(GameState.SUBJECT_VOTING) { copy(subjectVoting = vote.copy(ballots = mapOf("a" to listOf("x"), "b" to listOf("y")))) }.driverStep(0))
        assertEquals(CLOSE_VOTE, game(GameState.SUBJECT_VOTING) { copy(subjectVoting = vote) }.driverStep(1_000))
    }

    @Test fun questionsAndEndedGamesAreNotTheDriversBusiness() {
        for (state in listOf(GameState.QUESTION_ACTIVE, GameState.GAME_ENDED))
            assertEquals(WAIT, game(state).driverStep(99_999))
    }

    @Test fun writtenAnswersAreGradedAtOnce() {
        assertEquals(GRADE_WRITTEN, game(GameState.ANSWER_REVIEW).driverStep(0))
    }

    @Test fun oneVoteRoundElectsTheMostVotedAndDrawsAmongTiesAtTheCutoff() {
        val vote = SubjectVoting(VoteSettings(2), listOf("a", "b", "c", "d"),
            ballots = mapOf("t1" to listOf("a", "b"), "t2" to listOf("a", "c"), "t3" to listOf("a", "d")))
        // a has 3 votes, b, c and d one each: a is in, and one of the three tied subjects joins it
        val draws = (0 until 40).map { vote.closeSingleRound(Random(it)) }
        assertTrue(draws.all { it.completed && it.selected.size == 2 && it.selected.first() == "a" })
        assertEquals(setOf("b", "c", "d"), draws.map { it.selected[1] }.toSet())
    }

    @Test fun aClearWinnerNeedsNoDraw() {
        val vote = SubjectVoting(VoteSettings(2), listOf("a", "b", "c"), ballots = mapOf("t1" to listOf("a", "b"), "t2" to listOf("a", "b")))
        assertEquals(listOf("a", "b"), vote.closeSingleRound().selected)
    }

    // ---- through the server ----

    private fun state(s: GameServer): MutableStateFlow<GameSession> {
        @Suppress("UNCHECKED_CAST")
        return GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(s) as MutableStateFlow<GameSession>
    }
    private fun call(s: GameServer, name: String, vararg args: Any): Any? {
        val m = GameServer::class.java.declaredMethods.first { it.name == name && it.parameterCount == args.size }
        return m.apply { isAccessible = true }.invoke(s, *args)
    }
    private fun tick(s: GameServer) = call(s, "hostlessTick")
    private fun ready(s: GameServer, id: String) = call(s, "handleSetLobbyReady", GameEvent.SetLobbyReady(id, true))

    @Test fun aGameWalksFromTheLobbyToItsFirstQuestionWithoutAHost() {
        val s = GameServer()
        try {
            var now = 1_000_000L
            s.clock = { now }
            call(s, "handleHostStartGame", GameEvent.HostStartGame(emptyList(), hostless = HostlessSetup(2)))
            state(s).value = s.gameSession.value.copy(teams = listOf(team("a"), team("b")))
            ready(s, "a"); ready(s, "b")
            assertEquals(GameState.CATEGORY_INTRO, s.gameSession.value.state)
            tick(s)                                              // the wait begins and gets its deadline
            assertEquals(now + HostlessTiming.CATEGORY_INTRO_MS, s.gameSession.value.phaseDeadlineMs)
            now += HostlessTiming.CATEGORY_INTRO_MS - 1; tick(s)
            assertEquals(GameState.CATEGORY_INTRO, s.gameSession.value.state)
            now += 1; tick(s)                                    // no wager before the very first question
            assertEquals(GameState.QUESTION_ACTIVE, s.gameSession.value.state)
            assertEquals(1, s.gameSession.value.roundNumber)
        } finally { s.stop() }
    }

    @Test fun afterAQuestionTheReadyGateMovesOnWhenEveryoneIsReady() {
        val s = GameServer()
        try {
            var now = 1_000_000L
            s.clock = { now }
            call(s, "handleHostStartGame", GameEvent.HostStartGame(emptyList(), hostless = HostlessSetup(2)))
            state(s).value = s.gameSession.value.copy(teams = listOf(team("a"), team("b")))
            ready(s, "a"); ready(s, "b")
            tick(s); now += HostlessTiming.CATEGORY_INTRO_MS; tick(s); tick(s)
            tick(s); state(s).value = s.gameSession.value.copy(categoryWagers = mapOf("a" to 0, "b" to 0)); tick(s)
            assertEquals(GameState.QUESTION_ACTIVE, s.gameSession.value.state)
            val played = s.gameSession.value.playedQuestionIds.size
            state(s).value = s.gameSession.value.copy(state = GameState.REVEAL_ANSWER)
            tick(s)                                              // gate begins and the contest window opens
            now += HostlessTiming.CONTEST_WINDOW_MS
            ready(s, "a")
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
            ready(s, "b")
            assertNotEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
            assertTrue(s.gameSession.value.playedQuestionIds.size > played || s.gameSession.value.state == GameState.CATEGORY_INTRO)
        } finally { s.stop() }
    }

    @Test fun theReadyGateAlsoClosesAtItsDeadline() {
        val s = GameServer()
        try {
            var now = 1_000_000L
            s.clock = { now }
            call(s, "handleHostStartGame", GameEvent.HostStartGame(emptyList(), hostless = HostlessSetup(2)))
            state(s).value = s.gameSession.value.copy(teams = listOf(team("a"), team("b")))
            ready(s, "a"); ready(s, "b")
            tick(s); now += HostlessTiming.CATEGORY_INTRO_MS; tick(s); tick(s)
            tick(s); state(s).value = s.gameSession.value.copy(categoryWagers = mapOf("a" to 0, "b" to 0)); tick(s)
            state(s).value = s.gameSession.value.copy(state = GameState.REVEAL_ANSWER)
            tick(s)
            now += HostlessTiming.READY_MS - 1; tick(s)
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
            now += 1; tick(s)
            assertNotEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
        } finally { s.stop() }
    }
}
