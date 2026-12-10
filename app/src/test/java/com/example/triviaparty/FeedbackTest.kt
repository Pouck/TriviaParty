package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.network.GameEvent
import com.example.triviaparty.network.GameServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FeedbackTest {
    private val question = Question.TextAnswer("q1", "Geo", "Capital of Australia?", acceptableAnswers = listOf("Canberra"))
    private fun session() = GameSession("r", state = GameState.REVEAL_ANSWER, currentQuestion = question,
        teams = listOf(Team("a", "Blue", sessionToken = "ta")), players = listOf(Player("p1", "Ann", "a", "ta")),
        submissions = mapOf("a" to AnswerSubmission("a", "q1", AnswerValue.TextSelection("Sydney"), true, 0L, 0, typedText = "Sydney")))

    @Test fun aTapBecomesALogLineWithTheTeamAndPlayer() {
        val e = session().feedbackEntry("a", "p1", "q1", "good", true, "", 5L)!!
        assertEquals(listOf("q1", "Geo", "Blue", "Ann", "good"), listOf(e.questionId, e.category, e.teamName, e.playerName, e.tag))
        assertNull(e.text); assertNull(e.answerText)
    }

    @Test fun aWrongAnswerFlagKeepsWhatTheTeamTyped() {
        val e = session().feedbackEntry("a", "p1", "q1", "wrong_answer", true, " Sydney is accepted ", 5L)!!
        assertEquals("Sydney", e.answerText); assertEquals("Sydney is accepted", e.text)
    }

    @Test fun takingATapBackIsLoggedAsOff() {
        assertFalse(session().feedbackEntry("a", "p1", "q1", "bad", false, "", 5L)!!.on)
    }

    @Test fun unknownButtonsUnknownTeamsAndEmptyCommentsAreIgnored() {
        val s = session()
        assertNull(s.feedbackEntry("a", "p1", "q1", "nonsense", true, "", 0))
        assertNull(s.feedbackEntry("zzz", "p1", "q1", "good", true, "", 0))
        assertNull(s.feedbackEntry("a", "p1", "q1", "comment", true, "   ", 0))
        assertNull(s.feedbackEntry("a", "p1", "never-played", "good", true, "", 0))
    }

    @Test fun aCommentSentAfterTheNextQuestionStartedStillCountsForThePlayedOne() {
        val later = session().copy(currentQuestion = question.copy(id = "q2"), playedQuestionIds = listOf("q1"))
        val e = later.feedbackEntry("a", "p1", "q1", "comment", true, "Too easy", 9L)!!
        assertEquals("q1", e.questionId); assertNull(e.category)
    }

    @Test fun longCommentsAreCut() {
        val e = session().feedbackEntry("a", "p1", "q1", "comment", true, "x".repeat(1000), 0)!!
        assertEquals(FeedbackTags.MAX_TEXT, e.text!!.length)
    }

    @Test fun theServerWritesOneLinePerTapAndCapsASingleQuestion() {
        val file = File.createTempFile("feedback", ".jsonl").apply { deleteOnExit(); delete() }
        val s = GameServer()
        try {
            s.feedbackLog = FeedbackLog(file)
            @Suppress("UNCHECKED_CAST")
            (GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(s) as MutableStateFlow<GameSession>).value = session()
            val handle = GameServer::class.java.getDeclaredMethod("handleSubmitFeedback", String::class.java, GameEvent.SubmitFeedback::class.java).apply { isAccessible = true }
            handle.invoke(s, "p1", GameEvent.SubmitFeedback("a", "q1", "good"))
            handle.invoke(s, "p1", GameEvent.SubmitFeedback("a", "q1", "diff2"))
            val lines = file.readLines()
            assertEquals(2, lines.size)
            assertEquals("diff2", Json.decodeFromString(FeedbackLogEntry.serializer(), lines[1]).tag)
            repeat(100) { handle.invoke(s, "p1", GameEvent.SubmitFeedback("a", "q1", "bad", it % 2 == 0)) }
            assertEquals(FeedbackTags.MAX_PER_PLAYER_QUESTION, file.readLines().size)
            assertTrue(s.feedbackLogText().isNotBlank())
        } finally { s.stop() }
    }
}
