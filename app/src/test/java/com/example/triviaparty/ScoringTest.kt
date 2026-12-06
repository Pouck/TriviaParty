package com.example.triviaparty

import com.example.triviaparty.model.*
import org.junit.Assert.*
import org.junit.Test

class ScoringTest {
    private val choice = Question.MultipleChoice("mc", "Test", "Question", options = listOf("A", "B"), correctOptionIndex = 0)
    private val text = Question.TextAnswer("t", "Test", "Question", basePoints = 100, acceptableAnswers = listOf("A"))
    private val clues = Question.GuessWho("g", "Test", clues = listOf("1", "2", "3", "4"), acceptableAnswers = listOf("A"))
    private val picture = Question.GuessWho("p", "Test", clues = emptyList(), imageUrl = "media/p.jpg",
        imageRevealMode = ImageRevealMode.PIXELATE, acceptableAnswers = listOf("A"))
    private fun team(id: String, score: Int = 0) = Team(id, id, score, sessionToken = "t$id")
    private fun session(vararg scores: Int, pot: Int = 0) = GameSession("r", currentQuestion = choice, pot = pot,
        teams = scores.mapIndexed { index, score -> team(('a' + index).toString(), score) })

    @Test fun everyQuestionStartsAtTwentyWhateverItsStoredValueOrSpeed() {
        assertEquals(20, choice.reward(0, 0))
        assertEquals(20, choice.reward(0, 31))
        assertEquals(20, text.reward(3, 17))   // the stored 100 and the flip number are ignored
    }

    @Test fun cluesAndPictureStepsEachCostFivePoints() {
        assertEquals(listOf(20, 15, 10, 5), (0..3).map { clues.reward(it) })
        assertEquals(5, clues.reward(9))        // never below the last clue
        assertEquals(listOf(20, 15, 10, 5), listOf(0, 8, 16, 24).map { picture.reward(0, it) })
        assertEquals(listOf(20, 20, 15, 5), listOf(0, 7, 8, 31).map { picture.reward(0, it) })
    }

    @Test fun potIsSplitInWholeSharesAndTheRemainderStays() {
        val claimed = session(0, 0, 0, pot = 10).claimPot(listOf("a", "b", "c"))
        assertEquals(listOf(3, 3, 3), claimed.teams.map { it.score })
        assertEquals(1, claimed.pot)
        val alone = session(0, 0, pot = 15).claimPot(listOf("b"))
        assertEquals(listOf(0, 15), alone.teams.map { it.score })
        assertEquals(0, alone.pot)
    }

    @Test fun smallPotWaitsAndNobodyCorrectLeavesItAlone() {
        val small = session(0, 0, 0, pot = 2).claimPot(listOf("a", "b", "c"))
        assertEquals(2, small.pot); assertEquals(listOf(0, 0, 0), small.teams.map { it.score }); assertNull(small.potClaim)
        val none = session(0, 0, pot = 10)
        assertSame(none, none.claimPot(emptyList()))
    }

    @Test fun aClaimCanBeTakenBackExactly() {
        val before = session(5, 5, pot = 11)
        val claimed = before.claimPot(listOf("a", "b"))
        assertEquals(listOf(10, 10), claimed.teams.map { it.score }); assertEquals(1, claimed.pot)
        val restored = claimed.unclaimPot()
        assertEquals(before.teams, restored.teams); assertEquals(11, restored.pot); assertNull(restored.potClaim)
    }

    @Test fun refusedBuzzerAnswersFeedThePotButWrittenOnesDoNot() {
        val buzzing = GameSession("r", currentQuestion = clues, teams = listOf(team("a"), team("b")),
            submissions = mapOf("a" to AnswerSubmission("a", "g", AnswerValue.TextSelection("BUZZ"), true, 0L, 0)))
        val rejected = buzzing.rejectOralAnswer("a")
        assertEquals(-Scoring.BUZZER_PENALTY, rejected.teams[0].score)
        assertEquals(Scoring.BUZZER_PENALTY, rejected.pot)
        assertEquals(0, judgedWrongPenalty(written = true))
        assertEquals(5, judgedWrongPenalty(written = false))
    }
}
