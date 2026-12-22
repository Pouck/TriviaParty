package com.example.triviaparty.model

import kotlinx.serialization.Serializable
import kotlin.random.Random

/**
 * The "Ronde hématophage": a short extra round of true/false questions. Every participating team answers in secret;
 * the first correct answer takes 20 points from the other participants, plus the round's own cagnotte. A wrong answer
 * costs 10, which goes into that cagnotte and can only be won on a later question of the round.
 */
object SpecialRoundRules {
    const val NAME = "Ronde hématophage"
    const val QUESTIONS = 3
    const val REWARD = 20
    const val PENALTY = 10
    const val MIN_TEAMS = 2
    /** A game needs a package before and a package after the special round. */
    const val MIN_PACKAGES = 3
}

/** The kinds of special round; a game gets one of them. */
@Serializable
enum class SpecialKind { HEMATOPHAGE, DELEGATION }

/** What the last special question did, for the screens. */
@Serializable
data class SpecialResult(
    val questionId: String,
    val winnerId: String?,
    /** What the winner gained in total: the payments plus the cagnotte. */
    val gain: Int = 0,
    /** Points each paying team lost to the winner. */
    val payments: Map<String, Int> = emptyMap(),
    /** Points each team with a wrong answer lost into the cagnotte. */
    val penalties: Map<String, Int> = emptyMap(),
    val cagnotteWon: Int = 0
)

@Serializable
data class SpecialRound(
    /** The package that holds its questions. */
    val category: String,
    /** Its questions; they are not counted in the game's "Question n sur N". */
    val questionIds: List<String> = emptyList(),
    /** Teams that asked to take part. */
    val volunteerIds: List<String> = emptyList(),
    /** Teams that asked not to take part: they are drawn only when too few teams are willing. */
    val declinedIds: List<String> = emptyList(),
    /** Team mode: each player's answer (true: take part, false: sit out). A team's stance is the majority of its players. */
    val playerStances: Map<String, Boolean> = emptyMap(),
    /** Fixed when its first question starts: the volunteers, topped up by a draw to the minimum. */
    val participantIds: List<String> = emptyList(),
    /** Penalties waiting for a correct answer of a later question of the round. */
    val cagnotte: Int = 0,
    val lastResult: SpecialResult? = null,
    val kind: SpecialKind = SpecialKind.HEMATOPHAGE,
    /** Ronde Délégation: who buzzed, whom they chose, and who is answering now. Cleared with each question. */
    val delegation: Delegation? = null,
    val delegationResult: DelegationResult? = null
) {
    val minTeams: Int get() = if (kind == SpecialKind.DELEGATION) DelegationRules.MIN_TEAMS else SpecialRoundRules.MIN_TEAMS
}

/**
 * The "Question n sur N" the screens show: the special round's questions are outside the normal count, and inside
 * the round the count is its own (1 to 3).
 */
fun GameSession.displayedProgress(): Pair<Int, Int> {
    val special = specialRound ?: return roundNumber to totalRounds
    if (inSpecialRound) return playedQuestionIds.count { it in special.questionIds }.coerceAtLeast(1) to special.questionIds.size
    val asked = playedQuestionIds.count { it in special.questionIds }
    return (roundNumber - asked) to (totalRounds - special.questionIds.size)
}

/** True while the game is in the questions or the introduction of the special round. */
val GameSession.inSpecialRound: Boolean get() = specialRound != null && currentCategory == specialRound.category

/** Everyone in the game can answer the current question, unless it is a special question the team sits out. */
fun GameSession.mayAnswer(teamId: String): Boolean {
    val special = specialRound?.takeIf { inSpecialRound } ?: return true
    return special.participantIds.isEmpty() || teamId in special.participantIds
}

fun GameSession.volunteerForSpecialRound(teamId: String, volunteering: Boolean): GameSession =
    answerSpecialRound(teamId, null, if (volunteering) true else null)

/**
 * A team (or, in team mode, one of its players) says whether it takes part: true to volunteer, false to sit out,
 * null to take the answer back. In team mode a team volunteers or declines when a majority of its players say so.
 */
fun GameSession.answerSpecialRound(teamId: String, playerId: String?, stance: Boolean?): GameSession {
    val special = specialRound?.takeIf { inSpecialRound && it.participantIds.isEmpty() } ?: return this
    if (teams.none { it.id == teamId }) return this
    if (teamMode && playerId != null) {
        if (players.none { it.id == playerId && it.teamId == teamId }) return this
        val stances = if (stance == null) special.playerStances - playerId else special.playerStances + (playerId to stance)
        return copy(specialRound = special.copy(playerStances = stances)).resolveSpecialStances()
    }
    val volunteers = if (stance == true) (special.volunteerIds + teamId).distinct() else special.volunteerIds - teamId
    val declined = if (stance == false) (special.declinedIds + teamId).distinct() else special.declinedIds - teamId
    return copy(specialRound = special.copy(volunteerIds = volunteers, declinedIds = declined))
}

/**
 * Team mode: settles each team's stance from its players' answers. The players who count are the connected ones
 * (all of them if none is connected); a strict majority of them decides, otherwise the team has no stance yet.
 */
fun GameSession.resolveSpecialStances(): GameSession {
    val special = specialRound?.takeIf { teamMode && it.participantIds.isEmpty() } ?: return this
    val volunteers = mutableListOf<String>()
    val declined = mutableListOf<String>()
    teams.forEach { team ->
        val members = players.filter { it.teamId == team.id }.let { all -> all.filter { it.isConnected }.ifEmpty { all } }
        if (members.isEmpty()) return@forEach
        val threshold = members.size / 2 + 1
        val yes = members.count { special.playerStances[it.id] == true }
        val no = members.count { special.playerStances[it.id] == false }
        if (yes >= threshold) volunteers += team.id else if (no >= threshold) declined += team.id
    }
    return if (volunteers == special.volunteerIds && declined == special.declinedIds) this
        else copy(specialRound = special.copy(volunteerIds = volunteers, declinedIds = declined))
}

/** Volunteers take part; if fewer than the minimum volunteered, other connected teams are drawn to make up the number. */
fun GameSession.fixSpecialParticipants(random: Random = Random.Default): GameSession {
    val special = specialRound ?: return this
    if (special.participantIds.isNotEmpty()) return this
    val playing = teams.filter { it.id !in quitTeamIds }
    val volunteers = special.volunteerIds.filter { id -> playing.any { it.id == id } }
    val missing = (special.minTeams - volunteers.size).coerceAtLeast(0)
    // Teams that asked to sit out are drawn last, and only when too few teams are willing.
    val others = playing.map { it.id }.filter { it !in volunteers }.shuffled(random)
    val drawn = (others.filter { it !in special.declinedIds } + others.filter { it in special.declinedIds }).take(missing)
    return copy(specialRound = special.copy(participantIds = volunteers + drawn))
}

/** Whether the special round can be played: enough teams, and it has not been played yet. */
fun GameSession.canPlaySpecialRound(): Boolean =
    specialRound?.let { it.participantIds.isEmpty() && teams.count { team -> team.id !in quitTeamIds } >= it.minTeams } == true

/**
 * Settles the current special question once its answers are in (each submission's isCorrect already set).
 * The earliest correct answer wins [SpecialRoundRules.REWARD], paid in equal whole shares by the other participants
 * (a team never pays more than it has), plus what the cagnotte held before this question. Every participant with a
 * wrong answer pays the penalty into the cagnotte afterwards, so a team never wins back its own penalty.
 */
fun GameSession.settleSpecialQuestion(): GameSession {
    val special = specialRound ?: return this
    val question = currentQuestion ?: return this
    val participants = special.participantIds
    val answers = submissions.values.filter { it.questionId == question.id && it.isLocked && it.teamId in participants }
    val winner = answers.filter { it.isCorrect == true }.minByOrNull { it.timestamp }?.teamId
    val scoreOf = teams.associate { it.id to it.score }.toMutableMap()

    val payers = participants.filter { it != winner && it in scoreOf }
    val payments = linkedMapOf<String, Int>()
    if (winner != null && payers.isNotEmpty()) {
        val base = SpecialRoundRules.REWARD / payers.size
        val extra = SpecialRoundRules.REWARD % payers.size
        payers.forEachIndexed { index, id ->
            val owed = base + if (index < extra) 1 else 0
            val paid = owed.coerceAtMost(scoreOf.getValue(id).coerceAtLeast(0))
            if (paid > 0) { payments[id] = paid; scoreOf[id] = scoreOf.getValue(id) - paid }
        }
    }
    val collected = payments.values.sum()
    val cagnotteWon = if (winner != null) special.cagnotte else 0
    if (winner != null) scoreOf[winner] = scoreOf.getValue(winner) + collected + cagnotteWon

    val penalties = linkedMapOf<String, Int>()
    answers.filter { it.isCorrect == false && !it.declined }.forEach { sub ->
        val paid = SpecialRoundRules.PENALTY.coerceAtMost(scoreOf.getValue(sub.teamId).coerceAtLeast(0))
        if (paid > 0) { penalties[sub.teamId] = paid; scoreOf[sub.teamId] = scoreOf.getValue(sub.teamId) - paid }
    }
    val result = SpecialResult(question.id, winner, collected + cagnotteWon, payments, penalties, cagnotteWon)
    return copy(
        teams = teams.map { it.copy(score = scoreOf.getValue(it.id)) },
        specialRound = special.copy(cagnotte = special.cagnotte - cagnotteWon + penalties.values.sum(), lastResult = result))
}

/** A two-choice Vrai / Faux question. */
fun Question.isTrueFalseChoice(): Boolean =
    this is Question.MultipleChoice && options.map { it.trim().lowercase() }.toSet() == setOf("vrai", "faux")

/**
 * Three questions for the special round. In order of preference: true/false from three different
 * categories, multiple choice from three different categories, true/false with repeated categories,
 * multiple choice with repeated categories. Multiple choice means any choice question that needs no
 * variant or picture. Empty when even those are missing. [groupOf] names the category a question comes from.
 */
fun pickSpecialQuestions(
    candidates: List<Question>, excludeIds: Set<String>, random: Random = Random.Default,
    groupOf: (Question) -> String = { it.category },
): List<Question> {
    val usable = candidates.filter { it.id !in excludeIds }.distinctBy { it.id }
    val trueFalse = usable.filter { it.isTrueFalseChoice() }.shuffled(random)
    val choices = usable.filter { it is Question.MultipleChoice && it.options.size >= 3 && it.imageUrl.isNullOrBlank() && it.randomVariants.isEmpty() }.shuffled(random)
    fun spread(from: List<Question>) = from.distinctBy(groupOf).take(SpecialRoundRules.QUESTIONS).takeIf { it.size == SpecialRoundRules.QUESTIONS }
    return spread(trueFalse) ?: spread(choices)
        ?: trueFalse.take(SpecialRoundRules.QUESTIONS).takeIf { it.size == SpecialRoundRules.QUESTIONS }
        ?: choices.take(SpecialRoundRules.QUESTIONS).takeIf { it.size == SpecialRoundRules.QUESTIONS }
        ?: emptyList()
}

/** Where the special round goes among [count] packages: after at least one and before at least one. */
fun specialRoundPosition(count: Int, random: Random = Random.Default): Int? =
    if (count < SpecialRoundRules.MIN_PACKAGES) null else random.nextInt(1, count)
