package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.network.GameEvent
import com.example.triviaparty.network.GameServer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class CategoryWagerTest {
    private fun team(id: String, score: Int) = Team(id, id, score, sessionToken = "token-$id")
    private val question = Question.MultipleChoice("first", "Test", "Question", basePoints = 15,
        options = listOf("A", "B", "C", "D"), correctOptionIndex = 1)
    private fun submission(id: String, correct: Boolean) = AnswerSubmission(id, "first",
        AnswerValue.MultipleChoiceSelection(if (correct) 1 else 0), true, 0, 0, isCorrect = correct)

    @Test
    fun stakesAreFixedAndAnyOfThemIsAllowedWhateverTheScore() {
        assertEquals(listOf(10, 20, 30, 40), Scoring.STAKES)
        assertEquals(40, categoryWagerLimit())
        assertTrue(listOf(0, 10, 20, 30, 40).all { Scoring.isValidStake(it) })
        assertFalse(listOf(-10, 5, 15, 41, 100).any { Scoring.isValidStake(it) })
    }

    @Test
    fun settlementHandlesCorrectWrongMissingAndZeroStakesAndPutsLostStakesInThePot() {
        val session = GameSession("test", currentQuestion = question,
            teams = listOf(team("a", 115), team("b", 0), team("c", 10), team("d", -5)),
            categoryWagerQuestionId = "first",
            categoryWagerLimits = mapOf("a" to 40, "b" to 40, "c" to 40, "d" to 40),
            categoryWagers = mapOf("a" to 40, "b" to 30, "c" to 10, "d" to 0),
            submissions = mapOf("a" to submission("a", true), "b" to submission("b", false)))
        val settled = session.settleCategoryWagers()
        assertEquals(listOf(155, -30, 0, -5), settled.teams.map { it.score })
        assertEquals(listOf(40, -30, -10, 0), settled.categoryWagerResults.map { it.delta })
        assertEquals(40, settled.pot)   // b's 30 and c's 10 wait for the next correct answer
        assertSame(settled, settled.settleCategoryWagers())
        val second = session.copy(currentQuestion = question.copy(id = "second"))
        assertSame(second, second.settleCategoryWagers())
        // Taking the settlement back restores scores and pot exactly.
        val restored = settled.unsettleCategoryWagers()
        assertEquals(session.teams, restored.teams)
        assertEquals(0, restored.pot)
        assertFalse(restored.categoryWagerSettled)
    }

    @Test
    fun leaderboardIncludesAllTiesAtThirdTeamCutoff() {
        val teams = listOf(team("a", 40), team("b", 30), team("c", 20), team("d", 20), team("e", 10))
        assertEquals(listOf("a", "b", "c", "d"), teams.reversed().leadersWithTies().map { it.id })
        assertEquals(5, teams.map { it.copy(score = 0) }.leadersWithTies().size)
        assertTrue(emptyList<Team>().leadersWithTies().isEmpty())
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun serverClosesWagersScoresFirstQuestionAndShowsResultsBeforeAdvancing() {
        val server = GameServer()
        val state = GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }
            .get(server) as MutableStateFlow<GameSession>
        fun invoke(name: String, arg: Any? = null) {
            val method = if (arg == null) GameServer::class.java.getDeclaredMethod(name)
                else GameServer::class.java.getDeclaredMethod(name, arg.javaClass)
            method.isAccessible = true
            if (arg == null) method.invoke(server) else method.invoke(server, arg)
        }
        state.value = GameSession("test", state = GameState.CATEGORY_INTRO, currentCategory = "Test",
            currentQuestion = question, teams = listOf(team("a", 100), team("b", 5)), totalRounds = 2,
            playedQuestionIds = listOf("earlier"))
        try {
            invoke("offerCategoryWager")
            assertEquals(GameState.WAGER_OPEN, state.value.state)
            assertEquals(mapOf("a" to 40, "b" to 40), state.value.categoryWagerLimits)
            invoke("handleCategoryWager", GameEvent.SubmitCategoryWager("a", "first", 41))
            invoke("handleCategoryWager", GameEvent.SubmitCategoryWager("b", "stale", 20))
            assertTrue(state.value.categoryWagers.isEmpty())
            invoke("handleCategoryWager", GameEvent.SubmitCategoryWager("b", "first", 25))
            assertTrue(state.value.categoryWagers.isEmpty())
            invoke("handleCategoryWager", GameEvent.SubmitCategoryWager("a", "first", 30))
            invoke("handleCategoryWager", GameEvent.SubmitCategoryWager("a", "first", 10))
            assertEquals(30,state.value.categoryWagers["a"])
            invoke("handleCategoryWager", GameEvent.SubmitCategoryWager("b", "first", 40))   // above b's 5 points: borrowing is allowed
            invoke("handleHostNextQuestion", GameEvent.HostNextQuestion())
            assertEquals(GameState.QUESTION_ACTIVE, state.value.state)
            invoke("handleCategoryWager", GameEvent.SubmitCategoryWager("a", "first", 40))
            assertEquals(30, state.value.categoryWagers["a"])
            state.value = state.value.copy(submissions = mapOf("a" to submission("a", true), "b" to submission("b", false)))
            invoke("evaluateQuestionScoresAndReveal")
            assertEquals(GameState.REVEAL_ANSWER, state.value.state)
            // a: 100 + 20 reward + 30 stake. b: 5 - 40 stake, which goes into the pot for the next correct answer.
            assertEquals(listOf(150, -35), state.value.teams.map { it.score })
            assertEquals(40, state.value.pot)
            invoke("handleHostNextQuestion", GameEvent.HostNextQuestion())
            assertEquals(GameState.WAGER_RESULTS, state.value.state)
            invoke("handleHostNextQuestion", GameEvent.HostNextQuestion())
            assertEquals(GameState.GAME_ENDED, state.value.state)
            assertEquals(listOf(150, -35), state.value.teams.map { it.score })
        } finally { server.stop() }
    }
}
