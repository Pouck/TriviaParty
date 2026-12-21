package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.network.GameEvent
import com.example.triviaparty.network.GameServer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class HostlessContestTest {
    private val now = 500L
    private fun typed(team: String, text: String, ok: Boolean?, flip: Int = 0) =
        AnswerSubmission(team, "q", AnswerValue.TextSelection(text), true, 0L, flip, isCorrect = ok)
    private fun team(id: String, score: Int = 0) = Team(id, "Team $id", score, sessionToken = "t$id")
    private fun reveal(mode: CategoryAnswerMode = CategoryAnswerMode.WRITTEN, teams: List<Team>, subs: Map<String, AnswerSubmission>, pot: Int = 0,
                       question: Question = Question.TextAnswer("q", "Test", "Q", acceptableAnswers = listOf("Yes"))) =
        GameSession("r", state = GameState.REVEAL_ANSWER, hostless = HostlessSetup(teams.size), currentQuestion = question,
            currentCategoryAnswerMode = mode, teams = teams, submissions = subs, pot = pot, contestWindowEndsMs = 1_000L)

    // ---- who may contest ----

    @Test fun aTeamMayContestItsOwnRefusalOrAnotherTeamsAcceptance() {
        val s = reveal(teams = listOf(team("a"), team("b")), subs = mapOf("a" to typed("a", "Yess", false), "b" to typed("b", "Yes", true)))
        assertTrue(s.canContest("a", "a", now))      // my answer was refused
        assertTrue(s.canContest("a", "b", now))      // theirs was accepted
        assertFalse(s.canContest("b", "b", now))     // mine was accepted: nothing to ask
        assertFalse(s.canContest("b", "a", now))     // their refusal is not mine to dispute
    }

    @Test fun contestsAreOnlyPossibleInTheWindowOnTypedAnswersOnce() {
        val s = reveal(teams = listOf(team("a"), team("b")), subs = mapOf("a" to typed("a", "Yess", false), "b" to typed("b", "Yes", true)))
        assertFalse(s.canContest("a", "a", 1_000L))                               // window over
        assertFalse(s.copy(hostless = null).canContest("a", "a", now))            // hosted game
        assertFalse(s.copy(state = GameState.QUESTION_ACTIVE).canContest("a", "a", now))
        val mc = reveal(teams = listOf(team("a"), team("b")), subs = mapOf("a" to typed("a", "A", false)),
            question = Question.MultipleChoice("q", "Test", "Q", options = listOf("A", "B"), correctOptionIndex = 1))
        assertFalse(mc.canContest("a", "a", now))                                 // choices are graded exactly
        val opened = s.openContest("c1", ContestKind.CONTEST, "a", "a", now)
        assertFalse(opened.canContest("b", "a", now))                             // one dispute per answer
    }

    @Test fun passingOrTypingNothingCannotBeContested() {
        val declined = AnswerSubmission("a", "q", AnswerValue.TextSelection(""), true, 0L, 0, isCorrect = false, declined = true)
        val s = reveal(teams = listOf(team("a"), team("b")), subs = mapOf("a" to declined, "b" to typed("b", "Yes", true)))
        assertFalse(s.canContest("a", "a", now))
    }

    @Test fun aTeamHasThreeContestsPerGame() {
        val s = reveal(teams = listOf(team("a"), team("b")), subs = mapOf("a" to typed("a", "Yess", false), "b" to typed("b", "Yes", true)))
        assertTrue(s.copy(contestQuotaUsed = mapOf("a" to 2)).canContest("a", "a", now))
        assertFalse(s.copy(contestQuotaUsed = mapOf("a" to 3)).canContest("a", "a", now))
    }

    // ---- votes ----

    private fun threeTeams() = reveal(teams = listOf(team("a"), team("b"), team("c")),
        subs = mapOf("a" to typed("a", "Yess", false), "b" to typed("b", "Yes", true), "c" to typed("c", "No", false)))

    @Test fun theContestingTeamDoesNotVoteAndEachTeamVotesOnce() {
        val s = threeTeams().openContest("c1", ContestKind.CONTEST, "a", "a", now)
        assertEquals(listOf("b", "c"), s.contests.single().voterIds)
        assertNull(s.castContestVote("a", "c1", true))
        val voted = s.castContestVote("b", "c1", true)!!
        assertNull(voted.castContestVote("b", "c1", false))
        assertEquals(mapOf("b" to true), voted.voteBanners)
    }

    @Test fun aNearMissIsDecidedByEveryoneButTheAnsweringTeam() {
        val s = threeTeams().openContest("n1", ContestKind.NEAR_MISS, null, "a", now)
        assertEquals(listOf("b", "c"), s.contests.single().voterIds)
        assertTrue(s.contests.single().toCorrect)
    }

    @Test fun aMajorityOfAllVotersChangesTheRulingAndATieKeepsIt() {
        val open = threeTeams().openContest("c1", ContestKind.CONTEST, "a", "a", now)
        val tie = open.castContestVote("b", "c1", true)!!.castContestVote("c", "c1", false)!!.resolveDueContests(now)
        assertEquals(ContestOutcome.KEPT, tie.contests.single().outcome)
        assertEquals(0, tie.teams.first { it.id == "a" }.score)
        val oneYesOneAbsent = open.castContestVote("b", "c1", true)!!.resolveDueContests(now + HostlessTiming.CONTEST_VOTE_MS)   // c never voted: counts as no
        assertEquals(ContestOutcome.KEPT, oneYesOneAbsent.contests.single().outcome)
        val both = open.castContestVote("b", "c1", true)!!.castContestVote("c", "c1", true)!!.resolveDueContests(now)
        assertEquals(ContestOutcome.APPLIED, both.contests.single().outcome)
        assertEquals(20, both.teams.first { it.id == "a" }.score)
    }

    @Test fun openContestsWaitUntilEveryoneVotedOrTimeIsUp() {
        val open = threeTeams().openContest("c1", ContestKind.CONTEST, "a", "a", now)
        assertTrue(open.resolveDueContests(now).contests.single().open)
        assertFalse(open.resolveDueContests(now + HostlessTiming.CONTEST_VOTE_MS).contests.single().open)
    }

    @Test fun aLostContestUsesQuotaAndAWonOneDoesNot() {
        val open = threeTeams().openContest("c1", ContestKind.CONTEST, "a", "a", now)
        val lost = open.resolveDueContests(now + HostlessTiming.CONTEST_VOTE_MS)
        assertEquals(1, lost.contestQuotaUsed["a"])
        val won = open.castContestVote("b", "c1", true)!!.castContestVote("c", "c1", true)!!.resolveDueContests(now)
        assertNull(won.contestQuotaUsed["a"])
        val nearMissLost = threeTeams().openContest("n1", ContestKind.NEAR_MISS, null, "a", now).resolveDueContests(now + HostlessTiming.CONTEST_VOTE_MS)
        assertTrue(nearMissLost.contestQuotaUsed.isEmpty())
    }

    // ---- what a changed ruling does to scores ----

    @Test fun acceptingAWrittenAnswerPaysTheRewardAndAShareOfThePot() {
        val s = reveal(teams = listOf(team("a"), team("b", 20)), pot = 10,
            subs = mapOf("a" to typed("a", "Yess", false), "b" to typed("b", "Yes", true))).let { it.claimPot(it.correctTeamIds()) }
        assertEquals(listOf(0, 30), s.teams.map { it.score }); assertEquals(0, s.pot)     // b collected the whole pot
        val flipped = s.applyVerdict("a", true)!!
        assertEquals(listOf(25, 25), flipped.teams.map { it.score })                      // 20 each, the pot split 5 and 5
        assertEquals(0, flipped.pot)
        assertEquals(true, flipped.submissions.getValue("a").isCorrect)
    }

    @Test fun refusingAnAcceptedWrittenAnswerTakesItBackWithoutAPenalty() {
        val s = reveal(teams = listOf(team("a", 20), team("b", 20)),
            subs = mapOf("a" to typed("a", "Yes", true), "b" to typed("b", "Yes", true)))
        val flipped = s.applyVerdict("a", false)!!
        assertEquals(listOf(0, 20), flipped.teams.map { it.score })
        assertEquals(0, flipped.pot)
    }

    @Test fun anOralRefusalCostsFiveIntoThePotAndReversingItGivesItBack() {
        val riddle = Question.GuessWho("q", "Test", clues = listOf("1", "2", "3", "4"), acceptableAnswers = listOf("Yes"))
        val before = reveal(CategoryAnswerMode.BUZZER, teams = listOf(team("a", -5), team("b", 20)), pot = 5, question = riddle,
            subs = mapOf("a" to typed("a", "No", false), "b" to typed("b", "Yes", true))).let { it.claimPot(it.correctTeamIds()) }
        assertEquals(listOf(-5, 25), before.teams.map { it.score })                       // b collected the pot the refusal fed
        val accepted = before.applyVerdict("a", true)!!
        assertEquals(listOf(20, 20), accepted.teams.map { it.score })                     // the penalty is gone, the reward is paid
        assertEquals(0, accepted.pot)
        val refusedAgain = accepted.applyVerdict("a", false)!!
        assertEquals(before.teams.map { it.score }, refusedAgain.teams.map { it.score })
        assertEquals(0, refusedAgain.pot)
    }

    @Test fun aRulingThatDoesNotChangeChangesNothing() {
        val s = reveal(teams = listOf(team("a", 20)), subs = mapOf("a" to typed("a", "Yes", true)))
        assertNull(s.applyVerdict("a", true))
        assertNull(s.copy(state = GameState.QUESTION_ACTIVE).applyVerdict("a", false))
    }

    // ---- through the server ----

    @Suppress("UNCHECKED_CAST") private fun state(s: GameServer) =
        GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(s) as MutableStateFlow<GameSession>
    private fun call(s: GameServer, name: String, event: GameEvent) =
        GameServer::class.java.getDeclaredMethod(name, event.javaClass).apply { isAccessible = true }.invoke(s, event)
    private fun tick(s: GameServer) = GameServer::class.java.getDeclaredMethod("hostlessTick").apply { isAccessible = true }.invoke(s)

    @Test fun aNearMissGoesToAVoteAtTheRevealAndPaysWhenApproved() {
        val s = GameServer()
        try {
            var t = 1_000_000L
            s.clock = { t }
            state(s).value = s.gameSession.value.copy(currentCategoryAnswerMode = CategoryAnswerMode.WRITTEN, hostless = HostlessSetup(2),
                teams = listOf(team("a"), team("b")))
            GameServer::class.java.getDeclaredMethod("startQuestion", Question::class.java, String::class.java).apply { isAccessible = true }
                .invoke(s, Question.TextAnswer("w", "Test", "Q", acceptableAnswers = listOf("Constantinople")), "Test")
            call(s, "handleLockAnswer", GameEvent.LockAnswer("a", "w", AnswerValue.TextSelection("Constantinople la ville")))
            call(s, "handleLockAnswer", GameEvent.LockAnswer("b", "w", AnswerValue.TextSelection("Constantinople")))
            tick(s); tick(s)                                   // review begins, then it is graded
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
            assertEquals(listOf(0, 20), s.gameSession.value.teams.map { it.score })
            tick(s)                                            // the reveal opens the window and the vote
            val contest = s.gameSession.value.contests.single()
            assertEquals(ContestKind.NEAR_MISS, contest.kind); assertEquals("a", contest.targetTeamId)
            assertEquals(listOf("b"), contest.voterIds)
            call(s, "handleCastContestVote", GameEvent.CastContestVote("b", contest.id, true))
            assertEquals(ContestOutcome.APPLIED, s.gameSession.value.contests.single().outcome)
            assertEquals(listOf(20, 20), s.gameSession.value.teams.map { it.score })
            assertEquals(mapOf("b" to true), s.gameSession.value.voteBanners)
        } finally { s.stop() }
    }

    @Test fun theGameWaitsForOpenVotesAndMovesOnAfterTheResultPause() {
        val s = GameServer()
        try {
            var t = 1_000_000L
            s.clock = { t }
            state(s).value = s.gameSession.value.copy(currentCategoryAnswerMode = CategoryAnswerMode.WRITTEN, hostless = HostlessSetup(2),
                teams = listOf(team("a"), team("b")))
            GameServer::class.java.getDeclaredMethod("startQuestion", Question::class.java, String::class.java).apply { isAccessible = true }
                .invoke(s, Question.TextAnswer("w2", "Test", "Q", acceptableAnswers = listOf("Constantinople")), "Test")
            call(s, "handleLockAnswer", GameEvent.LockAnswer("a", "w2", AnswerValue.TextSelection("Constantinople la ville")))
            call(s, "handleLockAnswer", GameEvent.LockAnswer("b", "w2", AnswerValue.TextSelection("Constantinople")))
            tick(s); tick(s); tick(s)                          // graded, revealed, vote opened
            t += 10_000                                        // the window (8 s) is over, the vote (15 s) is not
            tick(s)
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
            assertTrue(s.gameSession.value.contests.single().open)
            t += 5_000                                         // the vote times out: the ruling is kept
            tick(s)
            assertEquals(ContestOutcome.KEPT, s.gameSession.value.contests.single().outcome)
            assertEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)   // the result stays up for a moment
            t += HostlessTiming.RESULT_PAUSE_MS
            tick(s)
            assertNotEquals(GameState.REVEAL_ANSWER, s.gameSession.value.state)
        } finally { s.stop() }
    }
}
