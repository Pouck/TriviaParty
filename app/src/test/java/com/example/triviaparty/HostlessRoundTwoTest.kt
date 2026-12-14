package com.example.triviaparty

import com.example.triviaparty.cast.TvState
import com.example.triviaparty.data.pickRandomCategories
import com.example.triviaparty.model.*
import com.example.triviaparty.network.GameEvent
import com.example.triviaparty.network.GameServer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class HostlessRoundTwoTest {
    @Suppress("UNCHECKED_CAST") private fun state(s: GameServer) =
        GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(s) as MutableStateFlow<GameSession>
    private fun call(s: GameServer, name: String, event: GameEvent) =
        GameServer::class.java.getDeclaredMethod(name, event.javaClass).apply { isAccessible = true }.invoke(s, event)

    private val teams = listOf("a", "b").map { Team(it, "T$it", sessionToken = "t$it") }

    @Test fun theFirstCategoryGoesStraightToItsQuestion() {
        val intro = GameSession("r", state = GameState.CATEGORY_INTRO, hostless = HostlessSetup(2), teams = teams,
            phaseDeadlineMs = 0L, playedQuestionIds = emptyList())
        assertEquals(DriverStep.START_QUESTION, intro.driverStep(1L))
        assertEquals(DriverStep.OFFER_WAGER, intro.copy(playedQuestionIds = listOf("x")).driverStep(1L))
    }

    @Test fun aWagerResultNeverStopsAHostlessGameOnItsOwnScreen() {
        val q = Question.MultipleChoice("m", "Test", "Q", options = listOf("A", "B"), correctOptionIndex = 0)
        val s = GameSession("r", state = GameState.REVEAL_ANSWER, currentQuestion = q, teams = teams, hostless = HostlessSetup(2),
            categoryWagerQuestionId = "m", categoryWagers = mapOf("a" to 20), categoryWagerLimits = mapOf("a" to 40, "b" to 40)).settleCategoryWagers()
        assertTrue(s.categoryWagerResultsShown)
        assertFalse(s.copy(hostless = null, categoryWagerResultsShown = false).settleCategoryWagers().categoryWagerResultsShown)
    }

    @Test fun aRefusedWrittenWhoAmIAnswerCostsThePenaltyAndTheStake() {
        val s = GameServer()
        try {
            val q = Question.GuessWho("g", "Test", clues = listOf("1", "2"), acceptableAnswers = listOf("Yes"))
            val sub = AnswerSubmission("a", "g", AnswerValue.TextSelection("No"), true, 0L, 0)
            state(s).value = s.gameSession.value.copy(state = GameState.ANSWER_REVIEW, currentQuestion = q, teams = teams,
                currentCategoryAnswerMode = CategoryAnswerMode.WRITTEN, submissions = mapOf("a" to sub))
            call(s, "handleWrittenJudgement", GameEvent.HostJudgeWrittenAnswer("a", "g", false))
            val after = s.gameSession.value
            assertEquals(-Scoring.BUZZER_PENALTY, after.teams.first { it.id == "a" }.score)
            assertEquals(Scoring.BUZZER_PENALTY, after.pot)
            assertEquals(listOf("a"), after.wagerForfeitTeamIds)
            assertEquals(listOf(AnswerAttempt("a", "No", false)), after.answerLog)
        } finally { s.stop() }
    }

    @Test fun aRefusedWrittenAnswerToAnOrdinaryQuestionStillCostsNothing() {
        val s = GameServer()
        try {
            val q = Question.TextAnswer("t", "Test", "Q?", acceptableAnswers = listOf("Yes"))
            val sub = AnswerSubmission("a", "t", AnswerValue.TextSelection("No"), true, 0L, 0)
            state(s).value = s.gameSession.value.copy(state = GameState.ANSWER_REVIEW, currentQuestion = q, teams = teams,
                currentCategoryAnswerMode = CategoryAnswerMode.WRITTEN, submissions = mapOf("a" to sub))
            call(s, "handleWrittenJudgement", GameEvent.HostJudgeWrittenAnswer("a", "t", false))
            assertEquals(0, s.gameSession.value.pot)
            assertEquals(0, s.gameSession.value.teams.first { it.id == "a" }.score)
        } finally { s.stop() }
    }

    @Test fun theTvShowsTheStakeItsOutcomeThePotShareAndEveryTypedAnswer() {
        val q = Question.TextAnswer("t", "Test", "Q?", acceptableAnswers = listOf("Yes"))
        val sub = AnswerSubmission("a", "t", AnswerValue.TextSelection("No"), true, 0L, 0, isCorrect = false)
        val s = GameSession("r", state = GameState.QUESTION_ACTIVE, currentQuestion = q, teams = teams, hostless = HostlessSetup(2),
            categoryWagerQuestionId = "t", categoryWagers = mapOf("a" to 20, "b" to 10), categoryWagerLimits = mapOf("a" to 40, "b" to 40),
            submissions = mapOf("a" to sub), answerLog = listOf(AnswerAttempt("a", "Maybe", false), AnswerAttempt("a", "No", false)),
            potClaim = PotClaim("t", 10, mapOf("b" to 5)))
        val tv = TvState.from(s).teams
        val a = tv.first { it.name == "Ta" }
        assertEquals(20, a.wager); assertEquals(-20, a.wagerDelta); assertEquals(0, a.wagerApplied)
        assertEquals(listOf("Maybe", "No"), a.attempts.map { it.text })
        val b = tv.first { it.name == "Tb" }
        assertEquals(10, b.wager); assertNull(b.wagerDelta); assertEquals(5, b.potShare)
    }

    @Test fun aRandomDrawPrefersLeastPlayedCategoriesAndOneOfEachSubject() {
        val all = listOf("A1", "A2", "B1", "C1", "D1")
        val subject = { c: String -> c.take(1) }
        val played = mapOf("A1" to 2, "A2" to 2, "B1" to 1)
        repeat(20) { seed ->
            val picked = pickRandomCategories(all, 3, subject, { played[it] ?: 0 }, Random(seed))
            assertEquals(3, picked.size)
            assertEquals(3, picked.map(subject).distinct().size)   // one of each subject first
            assertTrue("C1" in picked && "D1" in picked)             // the never-played ones come first
        }
        assertEquals(5, pickRandomCategories(all, 9, subject, { 0 }, Random(1)).size)
    }
}
