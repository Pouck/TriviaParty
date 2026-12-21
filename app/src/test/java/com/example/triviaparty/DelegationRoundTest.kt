package com.example.triviaparty

import com.example.triviaparty.model.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class DelegationRoundTest {
    private fun team(id: String, score: Int) = Team(id, id, score, sessionToken = "t$id")
    private val question = Question.MultipleChoice("q1", "x", "?", options = listOf("A", "B", "C", "D"), correctOptionIndex = 1)

    private fun game(cagnotte: Int = 0, delegation: Delegation? = null, scores: List<Int> = listOf(100, 100, 100)) =
        GameSession("r", teams = scores.mapIndexed { i, s -> team("abc"[i].toString(), s) }, currentQuestion = question,
            currentCategory = DelegationRules.NAME,
            specialRound = SpecialRound(DelegationRules.NAME, kind = SpecialKind.DELEGATION, participantIds = listOf("a", "b", "c"),
                cagnotte = cagnotte, delegation = delegation))

    @Test fun stakesFollowTheCagnotteInProportionAndRoundToFive() {
        assertEquals(20 to 10, delegationStakes(0))
        assertEquals(40 to 20, delegationStakes(30))
        assertEquals(60 to 30, delegationStakes(60))
        assertEquals(110 to 55, delegationStakes(135))   // 20+90, 10+45
        // X + Y is the new points plus the cagnotte, up to rounding.
        listOf(0, 30, 90, 270).forEach { c -> assertEquals(30 + c, delegationStakes(c).let { it.first + it.second }) }
        assertEquals(20 to 10, delegationStakes(-5))
    }

    @Test fun aRightDelegatedAnswerPaysBothTeamsAndEmptiesTheCagnotte() {
        val settled = game(30, Delegation("a", DelegationPhase.ANSWERING, "b", true)).settleDelegationQuestion()
        assertEquals(listOf(140, 120, 100), settled.teams.map { it.score })
        assertEquals(0, settled.specialRound!!.cagnotte)
        assertEquals(-30, settled.specialRound!!.delegationResult!!.cagnotteChange)
    }

    @Test fun aWrongDelegatedAnswerCostsTheBuzzerYAndTheDelegateXAndFillsTheCagnotte() {
        val first = game(0, Delegation("a", DelegationPhase.ANSWERING, "b", false)).settleDelegationQuestion()
        assertEquals(listOf(90, 80, 100), first.teams.map { it.score })
        assertEquals(30, first.specialRound!!.cagnotte)
        // The next wrong answer keeps the old cagnotte and adds what was lost: 20 + 40.
        val second = first.copy(specialRound = first.specialRound!!.copy(delegation = Delegation("a", DelegationPhase.ANSWERING, "b", false)))
            .settleDelegationQuestion()
        assertEquals(listOf(70, 40), second.teams.map { it.score }.take(2))
        assertEquals(90, second.specialRound!!.cagnotte)
    }

    @Test fun aTeamAnsweringForItselfPlaysForTheWholePot() {
        val right = game(30, Delegation("a", DelegationPhase.ANSWERING, null, true)).settleDelegationQuestion()
        assertEquals(160, right.teams[0].score)
        val wrong = game(30, Delegation("a", DelegationPhase.ANSWERING, null, false)).settleDelegationQuestion()
        assertEquals(40, wrong.teams[0].score)
        assertEquals(90, wrong.specialRound!!.cagnotte)
    }

    @Test fun lossesStopAtZeroAndOnlyWhatWasTakenGoesToTheCagnotte() {
        val settled = game(0, Delegation("a", DelegationPhase.ANSWERING, "b", false), listOf(4, 15, 100)).settleDelegationQuestion()
        assertEquals(listOf(0, 0, 100), settled.teams.map { it.score })
        assertEquals(4 + 15, settled.specialRound!!.cagnotte)
        val negative = game(0, Delegation("a", DelegationPhase.ANSWERING, "b", false), listOf(-5, 8, 0)).settleDelegationQuestion()
        assertEquals(listOf(-5, 0), negative.teams.map { it.score }.take(2))
    }

    @Test fun anAnswerThatNeverCameCountsAsWrongAndNobodyBuzzingMovesNothing() {
        val timedOut = game(0, Delegation("a", DelegationPhase.ANSWERING, "b", null)).settleDelegationQuestion()
        assertEquals(listOf(90, 80, 100), timedOut.teams.map { it.score })
        val nobody = game(30)
        assertSame(nobody, nobody.settleDelegationQuestion())
    }

    @Test fun theFloorPassesFromBuzzToChoiceToAnswer() {
        val none = game()
        val buzzed = none.beginDelegation("a")
        assertEquals("a", buzzed.specialRound!!.delegation!!.buzzerId)
        assertEquals("a", buzzed.beginDelegation("b").specialRound!!.delegation!!.buzzerId)
        // Only the buzzer chooses, and only another team of the round.
        assertEquals(buzzed, buzzed.chooseDelegate("b", "c"))
        assertEquals(buzzed, buzzed.chooseDelegate("a", "a"))
        assertEquals(buzzed, buzzed.chooseDelegate("a", "zzz"))
        val chosen = buzzed.chooseDelegate("a", "c")
        assertEquals(DelegationPhase.ANSWERING, chosen.specialRound!!.delegation!!.phase)
        assertEquals("c", chosen.specialRound!!.delegation!!.answererId)
        assertEquals(chosen, chosen.chooseDelegate("a", "b"))   // too late to change
        val alone = buzzed.chooseDelegate("a", null)
        assertEquals("a", alone.specialRound!!.delegation!!.answererId)
        val answered = chosen.recordDelegationAnswer(true)
        assertEquals(true, answered.specialRound!!.delegation!!.correct)
        assertEquals(answered, answered.recordDelegationAnswer(false))   // the first answer stands
    }

    @Test fun teamsSittingOutCannotBuzzOrBeChosen() {
        val outside = game().copy(specialRound = game().specialRound!!.copy(participantIds = listOf("a", "b")))
        assertEquals(outside, outside.beginDelegation("c"))
        assertEquals(listOf("b"), outside.delegateCandidates("a").map { it.id })
    }

    @Test fun threeTeamsAreNeededAndTheFloorClearsForTheNextQuestion() {
        assertEquals(3, DelegationRules.MIN_TEAMS)
        val s = game(delegation = Delegation("a"))
        assertNull(s.withoutDelegation().specialRound!!.delegation)
        assertEquals(DelegationRules.CHOOSE_SECONDS, s.delegationPhaseSeconds())
        assertEquals(DelegationRules.ANSWER_SECONDS, s.chooseDelegate("a", null).delegationPhaseSeconds())
    }

    @Test fun twoTeamsCannotPlayAndVolunteersAreToppedUpToThree() {
        val two = GameSession("r", teams = listOf(team("a", 0), team("b", 0)), currentCategory = DelegationRules.NAME,
            specialRound = SpecialRound(DelegationRules.NAME, kind = SpecialKind.DELEGATION))
        assertFalse(two.canPlaySpecialRound())
        val four = GameSession("r", teams = listOf(team("a", 0), team("b", 0), team("c", 0), team("d", 0)), currentCategory = DelegationRules.NAME,
            specialRound = SpecialRound(DelegationRules.NAME, kind = SpecialKind.DELEGATION, volunteerIds = listOf("d")))
        assertTrue(four.canPlaySpecialRound())
        val fixed = four.fixSpecialParticipants(Random(1)).specialRound!!.participantIds
        assertEquals(3, fixed.size); assertTrue("d" in fixed)
    }

    private fun mcq(id: String, options: Int = 4) = Question.MultipleChoice(id, "x", "Q $id", options = List(options) { "o$it" }, correctOptionIndex = 0)

    @Test fun questionsComeFromDifferentCategoriesAndAreNeverTrueFalse() {
        val tf = Question.MultipleChoice("tf", "x", "?", options = listOf("Vrai", "Faux"), correctOptionIndex = 0)
        val pool = (1..3).flatMap { c -> (1..4).map { mcq("c${c}q$it") } } + tf
        repeat(20) { seed ->
            val picked = pickDelegationQuestions(pool, emptySet(), Random(seed), groupOf = { it.id.substringBefore('q') })
            assertEquals(3, picked.size)
            assertEquals(3, picked.map { it.id.substringBefore('q') }.toSet().size)
            assertFalse(picked.any { it.id == "tf" })
        }
        // Three-option questions are the fallback, and too few questions mean no round.
        val few = listOf(mcq("a1", 3), mcq("a2", 3), mcq("a3", 3))
        assertEquals(3, pickDelegationQuestions(few, emptySet()).size)
        assertTrue(pickDelegationQuestions(few.take(2), emptySet()).isEmpty())
    }
}
