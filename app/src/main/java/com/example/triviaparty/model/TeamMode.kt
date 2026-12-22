package com.example.triviaparty.model

/**
 * Settles a team's wager proposal from its votes. A proposal nobody is left to vote on is accepted
 * (the proposer is alone in the team), so a team can never be stuck waiting for votes that cannot come.
 */
fun GameSession.resolveWagerProposal(teamId: String, proposal: CategoryWagerProposal): GameSession {
    val voters = proposal.eligiblePlayerIds.size
    val threshold = voters / 2 + 1
    var status = when {
        voters == 0 || proposal.approvedPlayerIds.size >= threshold -> CategoryWagerStatus.ACCEPTED
        proposal.rejectedPlayerIds.size > voters - threshold -> CategoryWagerStatus.REJECTED
        else -> CategoryWagerStatus.PENDING
    }
    if (status == CategoryWagerStatus.ACCEPTED && (categoryWagerLimits[teamId] == null || !Scoring.isValidStake(proposal.amount))) {
        status = CategoryWagerStatus.REJECTED
    }
    return copy(
        categoryWagerProposals = categoryWagerProposals + (teamId to proposal.copy(status = status)),
        categoryWagers = if (status == CategoryWagerStatus.ACCEPTED) categoryWagers + (teamId to proposal.amount) else categoryWagers)
}

/**
 * Team mode: a player's connection changed. When they are gone for good ([stillConnected] false) the team
 * no longer waits on them: the answer they owned is released (unless already locked) and they stop counting
 * as a voter on the team's pending wager proposal.
 */
fun GameSession.afterPlayerConnectionChanged(playerId: String, stillConnected: Boolean): GameSession {
    val player = players.firstOrNull { it.id == playerId } ?: return this
    val teamId = player.teamId
    val updatedPlayers = players.map { if (it.id == playerId) it.copy(isConnected = stillConnected) else it }
    val teamConnected = updatedPlayers.any { it.teamId == teamId && it.isConnected }
    // The players who are away stop counting in the team's volunteering vote for a special round.
    var result = copy(players = updatedPlayers, teams = teams.map { if (it.id == teamId) it.copy(isConnected = teamConnected) else it })
        .resolveSpecialStances()
    if (stillConnected) return result

    if (result.answeringPlayerIds[teamId] == playerId && result.submissions[teamId]?.isLocked != true) {
        result = result.copy(answeringPlayerIds = result.answeringPlayerIds - teamId)
    }
    val proposal = result.categoryWagerProposals[teamId]
    if (proposal != null && proposal.status == CategoryWagerStatus.PENDING && teamId !in result.categoryWagers && playerId in proposal.eligiblePlayerIds) {
        result = result.resolveWagerProposal(teamId, proposal.copy(
            eligiblePlayerIds = proposal.eligiblePlayerIds - playerId,
            approvedPlayerIds = proposal.approvedPlayerIds - playerId,
            rejectedPlayerIds = proposal.rejectedPlayerIds - playerId))
    }
    return result
}
