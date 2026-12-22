package com.example.triviaparty

import com.example.triviaparty.model.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class SpecialRoundTest {
    private val q = Question.MultipleChoice("tf1", SpecialRoundRules.NAME, "Vrai ou faux ?", options = listOf("Vrai", "Faux"), correctOptionIndex = 0)
    private fun team(id: String, score: Int) = Team(id, id, score, sessionToken = "t$id")
    private fun sub(id: String, correct: Boolean?, at: Long) =
        AnswerSubmission(id, "tf1", AnswerValue.MultipleChoiceSelection(0), true, at, 0, isCorrect = correct)

    private fun game(scores: List<Int>, cagnotte: Int = 0, vararg answers: AnswerSubmission): GameSession {
        val teams = scores.mapIndexed { i, s -> team(('a' + i).toString(), s) }
        return GameSession("r", teams = teams, currentQuestion = q, currentCategory = SpecialRoundRules.NAME,
            specialRound = SpecialRound(SpecialRoundRules.NAME, participantIds = teams.map { it.id }, cagnotte = cagnotte),
            submissions = answers.associateBy { it.teamId })
    }

    @Test fun firstCorrectAnswerTakesTwentyFromTheOthersEvenly() {
        val settled = game(listOf(50, 50, 50), 0, sub("a", false, 1), sub("b", true, 5), sub("c", true, 3)).settleSpecialQuestion()
        // c answered correctly first: a and b each pay 10; a's wrong answer also costs 10 into the cagnotte.
        assertEquals(listOf(30, 40, 70), settled.teams.map { it.score })
        assertEquals(10, settled.specialRound!!.cagnotte)
        assertEquals("c", settled.specialRound!!.lastResult!!.winnerId)
    }

    @Test fun withTwoTeamsTheOtherPaysAll() {
        val settled = game(listOf(40, 40), 0, sub("a", true, 1), sub("b", false, 2)).settleSpecialQuestion()
        assertEquals(listOf(60, 10), settled.teams.map { it.score })   // b pays 20 to a, then 10 for the wrong answer
        assertEquals(10, settled.specialRound!!.cagnotte)
    }

    @Test fun aTeamNeverPaysBelowZeroAndThePenaltyWaitsForTheNextQuestion() {
        val settled = game(listOf(0, 5, 100), 30, sub("c", true, 1), sub("b", false, 2)).settleSpecialQuestion()
        // a has nothing to pay; b pays 10 (its share) but only has 5; the winner also takes the 30 held before this question.
        assertEquals(listOf(0, 0, 135), settled.teams.map { it.score })
        // b had 0 left after paying, so no penalty goes in; the cagnotte was claimed.
        assertEquals(0, settled.specialRound!!.cagnotte)
    }

    @Test fun nobodyCorrectLeavesPointsAloneAndWrongAnswersFillTheCagnotte() {
        val settled = game(listOf(30, 30, 30), 5, sub("a", false, 1), sub("b", false, 2)).settleSpecialQuestion()
        assertEquals(listOf(20, 20, 30), settled.teams.map { it.score })
        assertEquals(25, settled.specialRound!!.cagnotte)
        assertNull(settled.specialRound!!.lastResult!!.winnerId)
    }

    @Test fun teamsOutsideTheRoundNeitherPayNorAnswer() {
        val base = game(listOf(50, 50, 50), 0, sub("a", true, 1), sub("b", false, 2), sub("c", false, 3))
        val onlyAB = base.copy(specialRound = base.specialRound!!.copy(participantIds = listOf("a", "b")))
        val settled = onlyAB.settleSpecialQuestion()
        assertEquals(listOf(70, 20, 50), settled.teams.map { it.score })
        assertTrue(onlyAB.mayAnswer("a")); assertFalse(onlyAB.mayAnswer("c"))
    }

    @Test fun volunteersAreTopUpToTwoByADraw() {
        val teams = listOf(team("a", 0), team("b", 0), team("c", 0), team("d", 0))
        val start = GameSession("r", teams = teams, currentCategory = SpecialRoundRules.NAME, specialRound = SpecialRound(SpecialRoundRules.NAME))
        assertEquals(2, start.fixSpecialParticipants(Random(1)).specialRound!!.participantIds.size)
        val one = start.volunteerForSpecialRound("c", true).fixSpecialParticipants(Random(2)).specialRound!!.participantIds
        assertEquals(2, one.size); assertTrue("c" in one)
        val three = start.volunteerForSpecialRound("a", true).volunteerForSpecialRound("b", true).volunteerForSpecialRound("d", true)
            .fixSpecialParticipants().specialRound!!.participantIds
        assertEquals(setOf("a", "b", "d"), three.toSet())
    }

    private fun intro(vararg ids: String, teamMode: Boolean = false, players: List<Player> = emptyList()) =
        GameSession("r", teams = ids.map { team(it, 0) }, currentCategory = SpecialRoundRules.NAME, teamMode = teamMode, players = players,
            specialRound = SpecialRound(SpecialRoundRules.NAME))

    @Test fun aTeamThatDeclinesIsDrawnOnlyWhenTooFewAreWilling() {
        val base = intro("a", "b", "c", "d")
        val declined = base.answerSpecialRound("a", null, false).answerSpecialRound("b", null, false).answerSpecialRound("c", null, true)
        // One volunteer, two declined, one undecided: the undecided team fills the second place.
        repeat(20) { seed ->
            val picked = declined.fixSpecialParticipants(Random(seed)).specialRound!!.participantIds
            assertEquals(setOf("c", "d"), picked.toSet())
        }
        // Not enough willing teams: a decliner is drawn after all.
        val few = base.answerSpecialRound("a", null, false).answerSpecialRound("b", null, false).answerSpecialRound("c", null, false)
        val picked = few.fixSpecialParticipants(Random(3)).specialRound!!.participantIds
        assertEquals(2, picked.size)
        // Volunteering after declining replaces the answer; tapping again takes it back.
        val changed = few.answerSpecialRound("a", null, true)
        assertEquals(listOf("a"), changed.specialRound!!.volunteerIds); assertFalse("a" in changed.specialRound!!.declinedIds)
        assertTrue(changed.answerSpecialRound("a", null, null).specialRound!!.let { "a" !in it.volunteerIds && "a" !in it.declinedIds })
    }

    @Test fun inTeamModeTheMajorityOfAPlayersDecides() {
        val players = listOf("p1", "p2", "p3").map { Player(it, it, "a", "tok$it") } + listOf("q1", "q2").map { Player(it, it, "b", "tok$it") }
        var g = intro("a", "b", teamMode = true, players = players)
        g = g.answerSpecialRound("a", "p1", true)
        assertTrue(g.specialRound!!.volunteerIds.isEmpty())                      // 1 of 3 is no majority
        g = g.answerSpecialRound("a", "p2", true)
        assertEquals(listOf("a"), g.specialRound!!.volunteerIds)                 // 2 of 3
        g = g.answerSpecialRound("a", "p3", false).answerSpecialRound("a", "p2", false)
        assertTrue(g.specialRound!!.volunteerIds.isEmpty()); assertEquals(listOf("a"), g.specialRound!!.declinedIds)   // now 2 against
        // Two players need both; one against one is undecided.
        g = g.answerSpecialRound("b", "q1", true).answerSpecialRound("b", "q2", false)
        assertFalse("b" in g.specialRound!!.volunteerIds); assertFalse("b" in g.specialRound!!.declinedIds)
        // Someone else's player cannot vote for the team.
        assertEquals(g, g.answerSpecialRound("b", "p1", true))
    }

    @Test fun aPlayerWhoLeavesNoLongerCountsInTheVote() {
        val players = listOf("p1", "p2", "p3").map { Player(it, it, "a", "tok$it") }
        var g = intro("a", "b", teamMode = true, players = players)
        g = g.answerSpecialRound("a", "p1", true).answerSpecialRound("a", "p2", true)
        g = g.answerSpecialRound("a", "p3", false)
        assertEquals(listOf("a"), g.specialRound!!.volunteerIds)
        // The two who agreed drop away: the one left against now decides.
        g = g.afterPlayerConnectionChanged("p1", false).afterPlayerConnectionChanged("p2", false)
        assertTrue(g.specialRound!!.volunteerIds.isEmpty()); assertEquals(listOf("a"), g.specialRound!!.declinedIds)
    }

    private fun tf(id: String) = Question.MultipleChoice(id, "x", "Vrai ou faux $id ?", options = listOf("Vrai", "Faux"), correctOptionIndex = 0)
    private fun mcq(id: String) = Question.MultipleChoice(id, "x", "Question $id ?", options = listOf("A", "B", "C", "D"), correctOptionIndex = 1)

    @Test fun trueFalseIsPreferredAndMultipleChoiceIsTheFallback() {
        val both = (1..5).map { tf("t$it") } + (1..5).map { mcq("m$it") }
        assertTrue(pickSpecialQuestions(both, emptySet(), Random(1)).all { it.isTrueFalseChoice() })
        val few = listOf(tf("t1"), tf("t2")) + (1..5).map { mcq("m$it") }
        val picked = pickSpecialQuestions(few, emptySet(), Random(1))
        assertEquals(3, picked.size); assertTrue(picked.none { it.isTrueFalseChoice() })
        assertTrue(pickSpecialQuestions(listOf(tf("t1")), emptySet()).isEmpty())
        assertTrue(pickSpecialQuestions((1..5).map { tf("t$it") }, setOf("t1", "t2", "t3")).isEmpty())
    }

    @Test fun theThreeQuestionsComeFromThreeCategories() {
        val pool = (1..4).flatMap { c -> (1..6).map { tf("c${c}t$it") } }
        repeat(30) { seed ->
            val picked = pickSpecialQuestions(pool, emptySet(), Random(seed), groupOf = { it.id.substringBefore('t') })
            assertEquals(3, picked.size)
            assertEquals(3, picked.map { it.id.substringBefore('t') }.toSet().size)
        }
        // Not enough true/false categories: multiple choice from three categories wins over true/false from one.
        val mixed = (1..5).map { tf("c1t$it") } + (1..3).flatMap { c -> (1..2).map { mcq("c${c}m$it") } }
        val picked = pickSpecialQuestions(mixed, emptySet(), Random(3), groupOf = { it.id.substringBefore(if ('m' in it.id) 'm' else 't') })
        assertTrue(picked.none { it.isTrueFalseChoice() })
        assertEquals(3, picked.map { it.id.substringBefore('m') }.toSet().size)
        val oneCategory = (1..5).map { tf("c1t$it") }
        assertEquals(3, pickSpecialQuestions(oneCategory, emptySet(), Random(1), groupOf = { "c1" }).size)
    }

    @Test fun thePositionLeavesAPackageBeforeAndAfter() {
        assertNull(specialRoundPosition(2))
        repeat(50) { assertTrue(specialRoundPosition(4, Random(it))!! in 1..3) }
    }

    @Test fun specialQuestionsAreOutsideTheNormalCount() {
        val special = SpecialRound(SpecialRoundRules.NAME, questionIds = listOf("s1", "s2", "s3"))
        val normal = GameSession("r", specialRound = special, currentCategory = "Arts", roundNumber = 9, totalRounds = 15,
            playedQuestionIds = listOf("a", "b", "s1", "s2", "s3", "c", "d", "e", "f"))
        assertEquals(6 to 12, normal.displayedProgress())
        val inside = normal.copy(currentCategory = SpecialRoundRules.NAME, roundNumber = 4, playedQuestionIds = listOf("a", "b", "s1", "s2"))
        assertEquals(2 to 3, inside.displayedProgress())
    }
}
