package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.network.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

/** The Ronde Délégation through the server: buzz, choice, answer, scoring and reveal. */
class DelegationServerTest {
    private val question = Question.MultipleChoice("q", "x", "?", options = listOf("A", "B", "C", "D"), correctOptionIndex = 1)
    private fun session(cagnotte: Int = 0) = GameSession("room", state = GameState.QUESTION_ACTIVE, currentQuestion = question,
        currentCategory = DelegationRules.NAME, currentCategoryAnswerMode = CategoryAnswerMode.BUZZER,
        teams = listOf("a", "b", "c", "d").map { Team(it, it, 100, sessionToken = it) },
        specialRound = SpecialRound(DelegationRules.NAME, kind = SpecialKind.DELEGATION, participantIds = listOf("a", "b", "c"), cagnotte = cagnotte))

    @Suppress("UNCHECKED_CAST")
    private fun server(start: GameSession): Pair<GameServer, MutableStateFlow<GameSession>> {
        val server = GameServer()
        val state = GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(server) as MutableStateFlow<GameSession>
        state.value = start
        return server to state
    }
    private fun GameServer.call(name: String, event: GameEvent) =
        GameServer::class.java.getDeclaredMethod(name, event.javaClass).apply { isAccessible = true }.invoke(this, event)
    private fun GameServer.buzz(team: String) = call("handleLockAnswer", GameEvent.LockAnswer(team, question.id, AnswerValue.TextSelection("BUZZ")))
    private fun GameServer.answer(team: String, option: Int) = call("handleLockAnswer", GameEvent.LockAnswer(team, question.id, AnswerValue.MultipleChoiceSelection(option)))

    @Test fun theFirstBuzzTakesTheFloorAndOnlyParticipantsCanBuzz() {
        val (server, state) = server(session())
        server.buzz("d")   // sits out
        assertNull(state.value.specialRound!!.delegation)
        server.buzz("a"); server.buzz("b")
        assertEquals("a", state.value.specialRound!!.delegation!!.buzzerId)
        assertEquals("a", state.value.answerTimerTeamId)
        assertEquals(DelegationRules.CHOOSE_SECONDS, state.value.answerTimerRemainingSeconds)
        assertEquals(1, state.value.buzzerSoundId)
    }

    @Test fun aDelegatedRightAnswerPaysBothTeamsAndShowsTheAnswer() {
        val (server, state) = server(session(cagnotte = 30))
        server.buzz("a")
        server.call("handleChooseDelegate", GameEvent.ChooseDelegate("a", "c"))
        assertEquals("c", state.value.answerTimerTeamId)
        assertEquals(DelegationRules.ANSWER_SECONDS, state.value.answerTimerRemainingSeconds)
        server.answer("a", 1)   // the buzzer may not answer for the delegate
        assertEquals(GameState.QUESTION_ACTIVE, state.value.state)
        server.answer("c", 1)
        assertEquals(GameState.REVEAL_ANSWER, state.value.state)
        assertEquals(listOf(140, 100, 120, 100), state.value.teams.map { it.score })
        assertEquals(0, state.value.specialRound!!.cagnotte)
        assertEquals(true, state.value.submissions["a"]!!.isCorrect)
    }

    @Test fun aWrongAnswerFillsTheCagnotteFromBothTeams() {
        val (server, state) = server(session())
        server.buzz("b")
        server.call("handleChooseDelegate", GameEvent.ChooseDelegate("b", "a"))
        server.answer("a", 0)
        assertEquals(GameState.REVEAL_ANSWER, state.value.state)
        assertEquals(listOf(80, 90, 100, 100), state.value.teams.map { it.score })
        assertEquals(30, state.value.specialRound!!.cagnotte)
    }

    @Test fun aTeamThatKeepsTheAnswerPlaysForTheWholePot() {
        val (server, state) = server(session())
        server.buzz("a")
        server.call("handleChooseDelegate", GameEvent.ChooseDelegate("a", null))
        assertEquals("a", state.value.answerTimerTeamId)
        server.answer("a", 1)
        assertEquals(130, state.value.teams[0].score)
    }

    @Test fun onlyTheBuzzerChoosesAndOnlyOnce() {
        val (server, state) = server(session())
        server.buzz("a")
        server.call("handleChooseDelegate", GameEvent.ChooseDelegate("b", "c"))
        assertEquals(DelegationPhase.CHOOSING, state.value.specialRound!!.delegation!!.phase)
        server.call("handleChooseDelegate", GameEvent.ChooseDelegate("a", "d"))   // d sits out
        assertEquals(DelegationPhase.CHOOSING, state.value.specialRound!!.delegation!!.phase)
        server.call("handleChooseDelegate", GameEvent.ChooseDelegate("a", "b"))
        server.call("handleChooseDelegate", GameEvent.ChooseDelegate("a", "c"))
        assertEquals("b", state.value.specialRound!!.delegation!!.delegateId)
    }
}
