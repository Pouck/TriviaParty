package com.example.triviaparty

import com.example.triviaparty.model.*
import org.junit.Assert.*
import org.junit.Test

class TeamModeTest {
    private val team = Team("t", "Bleus", 0, sessionToken = "tok")
    private val ann = Player("ann", "Ann", "t", "a")
    private val bob = Player("bob", "Bob", "t", "b")
    private fun base() = GameSession("r", teams = listOf(team), players = listOf(ann, bob), teamMode = true,
        categoryWagerLimits = mapOf("t" to 40))

    @Test fun anAnswerOwnerWhoLeavesReleasesTheTeamsAnswer() {
        val owned = base().copy(answeringPlayerIds = mapOf("t" to "ann"))
        val after = owned.afterPlayerConnectionChanged("ann", stillConnected = false)
        assertTrue(after.answeringPlayerIds.isEmpty())
        assertTrue(after.teams.single().isConnected)   // Bob is still there
        assertFalse(after.players.first { it.id == "ann" }.isConnected)
    }

    @Test fun aLockedAnswerStaysOwnedAndAnotherPlayerLeavingChangesNothing() {
        val locked = AnswerSubmission("t", "q", AnswerValue.MultipleChoiceSelection(1), true, 0, 0)
        val owned = base().copy(answeringPlayerIds = mapOf("t" to "ann"), submissions = mapOf("t" to locked))
        assertEquals("ann", owned.afterPlayerConnectionChanged("ann", false).answeringPlayerIds["t"])
        assertEquals("ann", owned.afterPlayerConnectionChanged("bob", false).answeringPlayerIds["t"])
        // Still connected through another socket: nothing is released.
        val open = base().copy(answeringPlayerIds = mapOf("t" to "ann"))
        assertEquals("ann", open.afterPlayerConnectionChanged("ann", true).answeringPlayerIds["t"])
    }

    @Test fun theTeamIsDisconnectedWhenItsLastPlayerLeaves() {
        val gone = base().afterPlayerConnectionChanged("ann", false).afterPlayerConnectionChanged("bob", false)
        assertFalse(gone.teams.single().isConnected)
    }

    private fun proposal(voters: List<String>) = CategoryWagerProposal("p", 30, "ann", voters)

    @Test fun aProposalWithNoOneToAskIsAccepted() {
        val result = base().resolveWagerProposal("t", proposal(emptyList()))
        assertEquals(30, result.categoryWagers["t"])
        assertEquals(CategoryWagerStatus.ACCEPTED, result.categoryWagerProposals["t"]!!.status)
    }

    @Test fun votesDecideAMultiVoterProposal() {
        val three = proposal(listOf("bob", "cy", "di"))
        assertEquals(CategoryWagerStatus.PENDING, base().resolveWagerProposal("t", three.copy(approvedPlayerIds = listOf("bob"))).categoryWagerProposals["t"]!!.status)
        assertEquals(CategoryWagerStatus.ACCEPTED, base().resolveWagerProposal("t", three.copy(approvedPlayerIds = listOf("bob", "cy"))).categoryWagerProposals["t"]!!.status)
        assertEquals(CategoryWagerStatus.REJECTED, base().resolveWagerProposal("t", three.copy(rejectedPlayerIds = listOf("bob", "cy"))).categoryWagerProposals["t"]!!.status)
        assertEquals(CategoryWagerStatus.REJECTED, base().resolveWagerProposal("t", proposal(listOf("bob")).copy(amount = 35, approvedPlayerIds = listOf("bob"))).categoryWagerProposals["t"]!!.status)
    }

    @Test fun aVoterWhoLeavesNoLongerHoldsUpTheProposal() {
        val pending = base().copy(categoryWagerProposals = mapOf("t" to proposal(listOf("bob"))))
        val after = pending.afterPlayerConnectionChanged("bob", false)
        assertEquals(30, after.categoryWagers["t"])
        assertEquals(CategoryWagerStatus.ACCEPTED, after.categoryWagerProposals["t"]!!.status)
    }

    @Test fun aLeavingVoterRecountsTheVotesOthersAlreadyCast() {
        val pending = base().copy(categoryWagerProposals = mapOf("t" to proposal(listOf("bob", "cy", "di")).copy(approvedPlayerIds = listOf("cy"), rejectedPlayerIds = listOf("bob"))),
            players = listOf(ann, bob, Player("cy", "Cy", "t", "c"), Player("di", "Di", "t", "d")))
        // bob's rejection leaves with him: two voters remain, cy approves -> threshold 2, still pending.
        val after = pending.afterPlayerConnectionChanged("bob", false)
        assertEquals(CategoryWagerStatus.PENDING, after.categoryWagerProposals["t"]!!.status)
        assertEquals(listOf("cy", "di"), after.categoryWagerProposals["t"]!!.eligiblePlayerIds)
    }
}
