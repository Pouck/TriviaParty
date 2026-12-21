package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.network.GameEvent
import com.example.triviaparty.network.GameServer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class HostlessAnsweringTest {
    @Suppress("UNCHECKED_CAST") private fun state(s: GameServer) =
        GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(s) as MutableStateFlow<GameSession>
    private fun call(s: GameServer, name: String, event: GameEvent) =
        GameServer::class.java.getDeclaredMethod(name, event.javaClass).apply { isAccessible = true }.invoke(s, event)
    private fun start(s: GameServer, q: Question) =
        GameServer::class.java.getDeclaredMethod("startQuestion", Question::class.java, String::class.java).apply { isAccessible = true }.invoke(s, q, q.category)
    private fun tick(s: GameServer) = GameServer::class.java.getDeclaredMethod("hostlessTick").apply { isAccessible = true }.invoke(s)
    private fun seed(s: GameServer, mode: CategoryAnswerMode) {
        state(s).value = s.gameSession.value.copy(currentCategoryAnswerMode = mode, hostless = HostlessSetup(2),
            teams = listOf("a", "b").map { Team(it, "Team $it", sessionToken = "token-$it") })
    }
    private fun lock(s: GameServer, id: String, text: String) =
        call(s, "handleLockAnswer", GameEvent.LockAnswer(id, s.gameSession.value.currentQuestion!!.id, AnswerValue.TextSelection(text)))
    private fun decline(s: GameServer, id: String) =
        call(s, "handleDeclineAnswer", GameEvent.DeclineAnswer(id, s.gameSession.value.currentQuestion!!.id))
    private fun score(s: GameServer, i: Int) = s.gameSession.value.teams[i].score
    private val written = Question.TextAnswer("w", "Test", "Question", acceptableAnswers = listOf("Yes"))
    private fun riddle() = Question.GuessWho("g", "Test", clues = listOf("1", "2", "3", "4"), acceptableAnswers = listOf("Yes"))
    private fun buzz(s: GameServer, id: String) {
        if (s.gameSession.value.questionReading)
            GameServer::class.java.getDeclaredMethod("handleHostStartQuestionTimer").apply { isAccessible = true }.invoke(s)
        lock(s, id, "BUZZ")
    }
    private fun answer(s: GameServer, id: String, text: String) =
        call(s, "handleSubmitBuzzAnswer", GameEvent.SubmitBuzzAnswer(id, s.gameSession.value.currentQuestion!!.id, text))

    @Test fun writtenAnswersAreGradedWithoutAHost() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.WRITTEN)
            start(s, written); lock(s, "a", "yes"); lock(s, "b", "No")
            assertEquals(GameState.ANSWER_REVIEW, s.gameSession.value.state)
            tick(s); tick(s)
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
            assertEquals(listOf(20, 0), listOf(score(s, 0), score(s, 1)))
        } finally { s.stop() }
    }

    @Test fun aNearMissIsRefusedForNow() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.WRITTEN)
            start(s, written.copy(acceptableAnswers = listOf("Constantinople")))
            lock(s, "a", "Constantinople la ville"); lock(s, "b", "Constantinople")
            tick(s); tick(s)
            assertEquals(listOf(0, 20), listOf(score(s, 0), score(s, 1)))
        } finally { s.stop() }
    }

    @Test fun declinedWrittenAnswerCostsNothingAndTheOthersAreStillGraded() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.WRITTEN)
            start(s, written)
            decline(s, "a")
            assertEquals(GameState.QUESTION_ACTIVE, s.gameSession.value.state)
            lock(s, "b", "Yes")
            assertEquals(GameState.ANSWER_REVIEW, s.gameSession.value.state)
            tick(s); tick(s)
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
            assertEquals(listOf(0, 20), listOf(score(s, 0), score(s, 1)))
            assertEquals(0, s.gameSession.value.pot)
        } finally { s.stop() }
    }

    @Test fun aChoiceQuestionEndsWhenTheLastTeamAnswersOrDeclines() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.SIMULTANEOUS)
            start(s, Question.MultipleChoice("mc", "Test", "Q", options = listOf("A", "B"), correctOptionIndex = 0))
            call(s, "handleLockAnswer", GameEvent.LockAnswer("a", "mc", AnswerValue.MultipleChoiceSelection(0)))
            assertEquals(GameState.QUESTION_ACTIVE, s.gameSession.value.state)
            decline(s, "b")
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
            assertEquals(listOf(20, 0), listOf(score(s, 0), score(s, 1)))
            assertTrue(s.gameSession.value.submissions.getValue("b").declined)
        } finally { s.stop() }
    }

    @Test fun aTeamCannotDeclineTwiceOrAfterAnswering() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.SIMULTANEOUS)
            start(s, Question.MultipleChoice("mc2", "Test", "Q", options = listOf("A", "B"), correctOptionIndex = 0))
            call(s, "handleLockAnswer", GameEvent.LockAnswer("a", "mc2", AnswerValue.MultipleChoiceSelection(1)))
            decline(s, "a")
            assertFalse(s.gameSession.value.submissions.getValue("a").declined)
        } finally { s.stop() }
    }

    @Test fun buzzedTeamTypesItsAnswerAndACorrectOneEndsTheQuestion() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.BUZZER)
            val q = riddle(); start(s, q); buzz(s, "a")
            assertEquals("a", s.gameSession.value.answerTimerTeamId)
            answer(s, "a", "yes")
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
            assertEquals(20, score(s, 0))
            assertEquals("yes", s.gameSession.value.submissions.getValue("a").typedText)
        } finally { s.stop() }
    }

    @Test fun aWrongTypedBuzzAnswerCostsFiveIntoThePotAndTheQuestionContinues() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.BUZZER)
            val q = riddle(); start(s, q); buzz(s, "a")
            answer(s, "a", "Nope")
            assertEquals(GameState.QUESTION_ACTIVE, s.gameSession.value.state)
            assertEquals(-5, score(s, 0)); assertEquals(5, s.gameSession.value.pot)
            assertEquals("Nope", s.gameSession.value.submissions.getValue("a").typedText)
        } finally { s.stop() }
    }

    @Test fun onlyTheTeamThatBuzzedCanAnswerAndBuzzQuestionsCannotBeDeclined() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.BUZZER)
            val q = riddle(); start(s, q)
            decline(s, "b")
            assertNull(s.gameSession.value.submissions["b"])
            buzz(s, "a")
            answer(s, "b", "Yes")
            assertEquals(GameState.QUESTION_ACTIVE, s.gameSession.value.state)
            assertEquals(0, score(s, 1))
        } finally { s.stop() }
    }

    @Test fun aHostedGameIgnoresDeclinesAndTypedBuzzAnswers() {
        val s = GameServer()
        try {
            seed(s, CategoryAnswerMode.SIMULTANEOUS)
            state(s).value = s.gameSession.value.copy(hostless = null)
            start(s, Question.MultipleChoice("mc3", "Test", "Q", options = listOf("A", "B"), correctOptionIndex = 0))
            decline(s, "a")
            assertNull(s.gameSession.value.submissions["a"])
        } finally { s.stop() }
    }
}
