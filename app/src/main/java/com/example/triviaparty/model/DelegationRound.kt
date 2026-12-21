package com.example.triviaparty.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * The "Ronde Délégation": multiple-choice questions at the buzzer. The team that buzzes may hand the answer to another
 * team of the round. If the answer is right the buzzing team wins X and the delegate Y; if it is wrong they lose Y and
 * X. Both amounts grow with the round's cagnotte, which holds the points lost on earlier questions.
 */
object DelegationRules {
    const val NAME = "Ronde Délégation"
    const val QUESTIONS = 3
    const val MIN_TEAMS = 3
    /** What the buzzing team and the delegate are worth on a question before the cagnotte is added. */
    const val BASE_BUZZER = 20
    const val BASE_DELEGATE = 10
    /** The buzzing team's share of the cagnotte; the delegate has the rest. */
    const val BUZZER_SHARE = 2.0 / 3.0
    const val CHOOSE_SECONDS = 10
    const val ANSWER_SECONDS = 30
}

@Serializable enum class DelegationPhase { CHOOSING, ANSWERING }

@Serializable
data class Delegation(
    val buzzerId: String,
    val phase: DelegationPhase = DelegationPhase.CHOOSING,
    /** The team the buzzer handed the answer to; null while choosing or when the buzzer answers itself. */
    val delegateId: String? = null,
    /** Set once the answering team has answered (or ran out of time). */
    val correct: Boolean? = null
) {
    val answererId: String get() = delegateId ?: buzzerId
}

/** What the question did, for the screens. Deltas are the points that really moved. */
@Serializable
data class DelegationResult(
    val questionId: String,
    val buzzerId: String,
    val delegateId: String?,
    val correct: Boolean,
    val buzzerDelta: Int,
    val delegateDelta: Int,
    /** Points the cagnotte gained (a wrong answer) or paid out (a right one, negative). */
    val cagnotteChange: Int
)

/** The two amounts at stake for a cagnotte of [cagnotte]: X for the buzzing team, Y for the delegate. */
fun delegationStakes(cagnotte: Int): Pair<Int, Int> {
    val pot = cagnotte.coerceAtLeast(0)
    fun nearest5(value: Double) = (value / 5.0).roundToInt() * 5
    return nearest5(DelegationRules.BASE_BUZZER + pot * DelegationRules.BUZZER_SHARE) to
        nearest5(DelegationRules.BASE_DELEGATE + pot * (1 - DelegationRules.BUZZER_SHARE))
}

val GameSession.inDelegationRound: Boolean
    get() = inSpecialRound && specialRound?.kind == SpecialKind.DELEGATION

/** X and Y for the question being played. */
fun GameSession.currentDelegationStakes(): Pair<Int, Int>? =
    specialRound?.takeIf { inDelegationRound }?.let { delegationStakes(it.cagnotte) }

/** Seconds the team now on the floor has: choosing a delegate is quicker than answering. */
fun GameSession.delegationPhaseSeconds(): Int? = specialRound?.takeIf { inDelegationRound }?.delegation?.let {
    if (it.phase == DelegationPhase.CHOOSING) DelegationRules.CHOOSE_SECONDS else DelegationRules.ANSWER_SECONDS
}

/** Teams a buzzing team can hand the answer to: the other participants still in the game. */
fun GameSession.delegateCandidates(buzzerId: String): List<Team> {
    val special = specialRound?.takeIf { inDelegationRound } ?: return emptyList()
    return teams.filter { it.id != buzzerId && it.id in special.participantIds && it.id !in quitTeamIds && it.isConnected }
}

/** The first participating team to buzz takes the floor and has [DelegationRules.CHOOSE_SECONDS] to pick a delegate. */
fun GameSession.beginDelegation(buzzerId: String): GameSession {
    val special = specialRound?.takeIf { inDelegationRound && it.delegation == null && mayAnswer(buzzerId) } ?: return this
    return copy(specialRound = special.copy(delegation = Delegation(buzzerId)))
}

/** The buzzing team names a delegate, or null to answer for itself. Starts the answering phase. */
fun GameSession.chooseDelegate(buzzerId: String, delegateId: String?): GameSession {
    val special = specialRound?.takeIf { inDelegationRound } ?: return this
    val delegation = special.delegation?.takeIf { it.phase == DelegationPhase.CHOOSING && it.buzzerId == buzzerId } ?: return this
    if (delegateId != null && delegateCandidates(buzzerId).none { it.id == delegateId }) return this
    return copy(specialRound = special.copy(delegation = delegation.copy(phase = DelegationPhase.ANSWERING, delegateId = delegateId)))
}

/** The answering team has answered, or its time ran out ([correct] false). */
fun GameSession.recordDelegationAnswer(correct: Boolean): GameSession {
    val special = specialRound?.takeIf { inDelegationRound } ?: return this
    val delegation = special.delegation?.takeIf { it.phase == DelegationPhase.ANSWERING && it.correct == null } ?: return this
    return copy(specialRound = special.copy(delegation = delegation.copy(correct = correct)))
}

/**
 * Settles the current question once the answer is in. A right answer pays X to the buzzing team and Y to the delegate and
 * empties the cagnotte; a wrong one takes Y from the buzzing team and X from the delegate (never more than a team has) and
 * adds what was taken to the cagnotte. A team that answers for itself plays for the whole X + Y. Nobody buzzed: nothing moves.
 */
fun GameSession.settleDelegationQuestion(): GameSession {
    val special = specialRound?.takeIf { inDelegationRound } ?: return this
    val question = currentQuestion ?: return this
    val delegation = special.delegation ?: return this
    val (x, y) = delegationStakes(special.cagnotte)
    val correct = delegation.correct == true
    val alone = delegation.delegateId == null
    val scores = teams.associate { it.id to it.score }.toMutableMap()
    fun lose(id: String, amount: Int): Int {
        val paid = amount.coerceAtMost(scores.getValue(id).coerceAtLeast(0))
        scores[id] = scores.getValue(id) - paid
        return paid
    }
    var buzzerDelta: Int; var delegateDelta = 0; val cagnotte: Int
    if (correct) {
        buzzerDelta = if (alone) x + y else x
        delegateDelta = if (alone) 0 else y
        scores[delegation.buzzerId] = scores.getValue(delegation.buzzerId) + buzzerDelta
        delegation.delegateId?.let { scores[it] = scores.getValue(it) + delegateDelta }
        cagnotte = 0
    } else {
        val lostByBuzzer = lose(delegation.buzzerId, if (alone) x + y else y)
        val lostByDelegate = delegation.delegateId?.let { lose(it, x) } ?: 0
        buzzerDelta = -lostByBuzzer; delegateDelta = -lostByDelegate
        cagnotte = special.cagnotte + lostByBuzzer + lostByDelegate
    }
    val result = DelegationResult(question.id, delegation.buzzerId, delegation.delegateId, correct, buzzerDelta, delegateDelta, cagnotte - special.cagnotte)
    return copy(teams = teams.map { it.copy(score = scores.getValue(it.id)) },
        specialRound = special.copy(cagnotte = cagnotte, delegationResult = result))
}

/** A question of a new turn starts with no one on the floor. */
fun GameSession.withoutDelegation(): GameSession =
    specialRound?.takeIf { it.delegation != null }?.let { copy(specialRound = it.copy(delegation = null)) } ?: this

/**
 * Three multiple-choice questions for the Ronde Délégation, from three different categories where the pool allows.
 * Four-option questions come first; true/false, picture and variant questions are never used.
 */
fun pickDelegationQuestions(
    candidates: List<Question>, excludeIds: Set<String>, random: Random = Random.Default,
    groupOf: (Question) -> String = { it.category },
): List<Question> {
    val usable = candidates.filter { it.id !in excludeIds }.distinctBy { it.id }.filter {
        it is Question.MultipleChoice && it.options.size >= 3 && !it.isTrueFalseChoice() && it.imageUrl.isNullOrBlank() && it.randomVariants.isEmpty()
    }.shuffled(random)
    val four = usable.filter { (it as Question.MultipleChoice).options.size == 4 }
    fun spread(from: List<Question>) = from.distinctBy(groupOf).take(DelegationRules.QUESTIONS).takeIf { it.size == DelegationRules.QUESTIONS }
    fun any(from: List<Question>) = from.take(DelegationRules.QUESTIONS).takeIf { it.size == DelegationRules.QUESTIONS }
    return spread(four) ?: spread(usable) ?: any(four) ?: any(usable) ?: emptyList()
}
