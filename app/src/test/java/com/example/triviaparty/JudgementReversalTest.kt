package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.network.GameEvent
import com.example.triviaparty.network.GameServer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class JudgementReversalTest {
    @Suppress("UNCHECKED_CAST") private fun state(s: GameServer) =
        GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(s) as MutableStateFlow<GameSession>
    private fun call(s: GameServer, name: String, event: GameEvent) =
        GameServer::class.java.getDeclaredMethod(name, event.javaClass).apply { isAccessible = true }.invoke(s, event)
    private fun start(s: GameServer, q: Question) =
        GameServer::class.java.getDeclaredMethod("startQuestion", Question::class.java, String::class.java).apply { isAccessible = true }.invoke(s, q, q.category)
    private fun reverse(s: GameServer) =
        GameServer::class.java.getDeclaredMethod("handleHostReverseLastJudgement").apply { isAccessible = true }.invoke(s)
    private fun tick(s: GameServer) = GameServer::class.java.getDeclaredMethod("advanceQuestionTimer", HourglassConfig::class.java)
        .apply { isAccessible = true }.invoke(s, s.gameSession.value.timingConfig)
    private fun seed(s: GameServer, mode: CategoryAnswerMode, teams: Int = 2, pot: Int = 0) {
        state(s).value = s.gameSession.value.copy(currentCategoryAnswerMode = mode, pot = pot,
            teams = (0 until teams).map { Team(('a' + it).toString(), "Team $it", sessionToken = "token$it") })
    }
    private fun lock(s: GameServer, id: String, text: String) =
        call(s, "handleLockAnswer", GameEvent.LockAnswer(id, s.gameSession.value.currentQuestion!!.id, AnswerValue.TextSelection(text)))
    private fun judgeWritten(s: GameServer, id: String, correct: Boolean) =
        call(s, "handleWrittenJudgement", GameEvent.HostJudgeWrittenAnswer(id, s.gameSession.value.currentQuestion!!.id, correct))
    private fun continueReview(s: GameServer) =
        call(s, "handleContinueWrittenReview", GameEvent.HostContinueWrittenReview(s.gameSession.value.currentQuestion!!.id))
    private fun score(s: GameServer, index: Int) = s.gameSession.value.teams[index].score
    private fun pot(s: GameServer) = s.gameSession.value.pot
    private fun buzz(s: GameServer, q: Question) {
        if (s.gameSession.value.questionReading && q is Question.GuessWho)
            GameServer::class.java.getDeclaredMethod("handleHostStartQuestionTimer").apply { isAccessible = true }.invoke(s)
        call(s, "handleLockAnswer", GameEvent.LockAnswer("a", q.id, AnswerValue.TextSelection("BUZZ")))
    }
    private fun judgeOral(s: GameServer, correct: Boolean) {
        val host = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(io.ktor.websocket.WebSocketSession::class.java)) { proxy, method, args ->
            when (method.name) { "hashCode" -> System.identityHashCode(proxy); "equals" -> proxy === args[0]; "toString" -> "host"; else -> null }
        } as io.ktor.websocket.WebSocketSession
        GameServer::class.java.getDeclaredMethod("handleHostJudgeTextBuzz", io.ktor.websocket.WebSocketSession::class.java, GameEvent.HostJudgeTextBuzz::class.java)
            .apply { isAccessible = true }.invoke(s, host, GameEvent.HostJudgeTextBuzz("a", correct))
    }
    private fun guessWho(id: String) = Question.GuessWho(id, "Test", clues = listOf("1", "2", "3", "4"), acceptableAnswers = listOf("Yes"))

    @Test fun acceptedWrittenAnswerBecomesRefusedForFreeAndBack() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.WRITTEN)
            val q = Question.TextAnswer("w", "Test", "Question", acceptableAnswers = listOf("Yes"))
            start(s, q); lock(s, "a", "Yes"); lock(s, "b", "No")
            judgeWritten(s, "a", true)
            assertEquals(20, score(s, 0))
            reverse(s)
            assertEquals(0, score(s, 0))   // a refused written answer costs nothing
            assertEquals(false, s.gameSession.value.submissions.getValue("a").isCorrect)
            assertEquals(0, pot(s))
            reverse(s)
            assertEquals(20, score(s, 0))
            assertEquals(0, score(s, 1))
        } finally { s.stop() }
    }

    @Test fun refusedWrittenAnswerBecomesAccepted() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.WRITTEN)
            val q = Question.TextAnswer("w2", "Test", "Question", acceptableAnswers = listOf("Yes"))
            start(s, q); lock(s, "a", "Nope"); lock(s, "b", "No")
            judgeWritten(s, "a", false)
            assertEquals(0, score(s, 0))
            val preview = s.gameSession.value.pendingReversal()!!
            assertEquals(0, preview.oldPoints); assertEquals(20, preview.newPoints); assertTrue(preview.nowCorrect)
            reverse(s)
            assertEquals(20, score(s, 0))
        } finally { s.stop() }
    }

    @Test fun nothingToReverseAfterTheQuestionChanges() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.WRITTEN)
            val q = Question.TextAnswer("w3", "Test", "Question", acceptableAnswers = listOf("Yes"))
            start(s, q); lock(s, "a", "Yes"); lock(s, "b", "No")
            judgeWritten(s, "a", true)
            assertEquals(20, score(s, 0))
            start(s, q.copy(id = "next"))
            assertNull(s.gameSession.value.pendingReversal())
            reverse(s)
            assertEquals(20, score(s, 0))
        } finally { s.stop() }
    }

    @Test fun potIsSharedAgainWhenAWrittenJudgementIsReversedAfterTheReview() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.WRITTEN, pot = 10)
            val q = Question.TextAnswer("w4", "Test", "Question", acceptableAnswers = listOf("Yes"))
            start(s, q); lock(s, "a", "Yes"); lock(s, "b", "Yes")
            judgeWritten(s, "a", true); continueReview(s)
            assertEquals(10, pot(s))                      // nothing is paid out before the review ends
            judgeWritten(s, "b", true); continueReview(s)
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
            assertEquals(listOf(25, 25), s.gameSession.value.teams.map { it.score })   // 20 each plus half of the pot
            assertEquals(0, pot(s))
            reverse(s)                                    // b was wrong after all: a collects the whole pot
            assertEquals(listOf(30, 0), s.gameSession.value.teams.map { it.score })
            assertEquals(0, pot(s))
            reverse(s)
            assertEquals(listOf(25, 25), s.gameSession.value.teams.map { it.score })
            assertEquals(0, pot(s))
        } finally { s.stop() }
    }

    @Test fun refusedOralBuzzAcceptedBeforeTheNextTeamAnswersEndsTheQuestionAndPaysThePot() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.BUZZER, teams = 1, pot = 10)
            val q = guessWho("oral-a")
            start(s, q); buzz(s, q); judgeOral(s, false)
            assertEquals(-5, score(s, 0))
            assertEquals(15, pot(s))                      // the penalty went into the pot
            assertEquals(GameState.QUESTION_ACTIVE, s.gameSession.value.state)
            reverse(s)
            assertEquals(30, score(s, 0))                 // penalty back, full first-clue reward and the old pot
            assertEquals(0, pot(s))
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
            assertFalse(s.gameSession.value.answerTimerRunning)
            assertNull(s.gameSession.value.answerTimerTeamId)
        } finally { s.stop() }
    }

    @Test fun oralAnswerAcceptedOnALaterClueKeepsItsReducedRewardAndPotBothWays() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.BUZZER, teams = 1)
            val q = guessWho("oral-b")
            start(s, q); buzz(s, q); judgeOral(s, false)
            repeat(Scoring.CLUE_SECONDS) { tick(s) }
            assertEquals(1, s.gameSession.value.currentFlipNumber)
            buzz(s, q); judgeOral(s, true)
            assertEquals(10, score(s, 0))                 // -5, then clue 2 pays 15; the 5 lost stays in the pot until the next question
            assertEquals(5, pot(s))
            reverse(s)
            assertEquals(-10, score(s, 0))                // the 15 taken back, a new 5 penalty
            assertEquals(10, pot(s))
            reverse(s)
            assertEquals(10, score(s, 0))                 // clue 2 reward again, not the full 20
            assertEquals(5, pot(s))
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
        } finally { s.stop() }
    }

    @Test fun categoryWagerFollowsTheReversedAnswer() {
        val base = GameSession(roomId = "r", state = GameState.REVEAL_ANSWER,
            currentQuestion = Question.TextAnswer("q", "Test", "Question", acceptableAnswers = listOf("Yes")),
            teams = listOf(Team("a", "A", score = 10 + 20 + 30, sessionToken = "t")),
            submissions = mapOf("a" to AnswerSubmission("a", "q", AnswerValue.TextSelection("Yes"), true, 0L, 0, isCorrect = true)),
            lastJudgement = LastJudgement("a", "q", true, 20, written = true),
            categoryWagerQuestionId = "q", categoryWagerLimits = mapOf("a" to 40), categoryWagers = mapOf("a" to 30),
            categoryWagerSettled = true, categoryWagerResults = listOf(CategoryWagerResult("a", "A", 30, true, 30)))
        val reversed = base.reverseLastJudgement()!!
        // 60 - 30 (stake won) - 20 (reward) + 0 (refused, no penalty) - 30 (stake lost)
        assertEquals(-20, reversed.teams.single().score)
        assertEquals(-30, reversed.categoryWagerResults.single().delta)
        assertEquals(30, reversed.pot)                    // the lost stake waits in the pot
    }
}
