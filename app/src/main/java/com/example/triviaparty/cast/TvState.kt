package com.example.triviaparty.cast

import com.example.triviaparty.model.GameSession
import com.example.triviaparty.model.DelegationPhase
import com.example.triviaparty.model.inDelegationRound
import com.example.triviaparty.model.currentDelegationStakes
import com.example.triviaparty.model.delegationPhaseSeconds
import com.example.triviaparty.model.GameState
import com.example.triviaparty.model.reward
import com.example.triviaparty.model.claimablePot
import com.example.triviaparty.model.displayedProgress
import com.example.triviaparty.model.inSpecialRound
import com.example.triviaparty.model.AnswerValue
import com.example.triviaparty.model.Question
import com.example.triviaparty.model.CategoryAnswerMode
import com.example.triviaparty.model.CategoryWagerResult
import com.example.triviaparty.model.ImageRevealTiming
import com.example.triviaparty.model.spectatorOptions
import com.example.triviaparty.model.revealPrompt
import com.example.triviaparty.model.activePrompt
import com.example.triviaparty.model.isChronologyQuestion
import com.example.triviaparty.model.choiceVerdict
import com.example.triviaparty.model.pendingWrittenAnswers
import com.example.triviaparty.model.openContestText
import com.example.triviaparty.model.typedAnswer
import com.example.triviaparty.util.LocalMediaUrls
import kotlinx.serialization.Serializable
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Public TV data only: never send team credentials or private draft answers to a receiver. */
@Serializable
data class TvState(
    val type: String = "state",
    val version: Int = 1,
    val roomId: String,
    val phase: GameState,
    val category: String?,
    val categories: List<String>,
    val categoryAnswerMode: CategoryAnswerMode?,
    val categoryQuestionTypes: List<String>,
    val categoryQuestionCount: Int,
    val picker: String?,
    val round: Int,
    val totalRounds: Int,
    val question: TvQuestion?,
    val teams: List<TvTeam>,
    val flip: Int,
    val secondsRemaining: Int,
    val points: Int,
    /** Penalties and lost wagers waiting for the next correct answer. */
    val pot: Int = 0,
    /** Points in the pot that this question cannot award; they become claimable on the next question. */
    val potPending: Int = 0,
    val categoryAnswerTimeSeconds: Int = 0,
    val answeringTeam: String? = null,
    val submittedAnswer: String? = null,
    val submittedAnswerResult: Boolean? = null,
    val answerSecondsRemaining: Int? = null,
    val wagerResults: List<CategoryWagerResult> = emptyList(),
    val questionReading: Boolean = false,
    val joinUrl: String = "",
    val joinQrUrl: String = "",
    val secondsPerFlip: Int = 5,
    val imageRevealDurationSeconds: Int = 0,
    val answerTimeSeconds: Int = 10,
    val timerPaused: Boolean = false,
    val subjectVote: TvSubjectVote? = null,
    val answerSoundId: Int = 0,
    val answerSound: String? = null,
    val answerSoundClip: String? = null,
    val answerSoundPlaybackEnabled: Boolean = true,
    val speedUpMusicForClueTransition: Boolean = false,
    val gameEndSoundClip: String = "game-end.wav",
    val audioBankVersion: String = "classical-answer-cues-20261025",
    val buzzerSoundId: Int = 0,
    val pointsCountdown: Boolean = false,
    val readyCount: Int = 0,
    val connectedCount: Int = 0,
    val playersReadyReading: Boolean = false,
    val clueCount: Int = 0,
    val inRoundMusicMode: String? = null,
    val pictureReveal: Boolean = false,
    /** A game without a host: the TV shows the lobby slots, ready counts, votes and pauses. */
    val hostless: Boolean = false,
    val teamSlots: Int = 0,
    /** Name of the team that paused the game. */
    val pausedBy: String? = null,
    /** The vote the teams are asked for, in words. */
    val contestText: String? = null,
    /** The Ronde hématophage is in progress: red page, its own cagnotte, volunteers and participants by name. */
    val special: Boolean = false,
    val specialVolunteers: List<String> = emptyList(),
    val specialParticipants: List<String> = emptyList(),
    /** "HEMATOPHAGE" or "DELEGATION" while a special round is in progress. */
    val specialKind: String? = null,
    /** Ronde Délégation: what the team on the floor is doing, and what the last question did. */
    val floorNote: String? = null,
    val specialNote: String? = null
) {
    fun encode(): String = json.encodeToString(this)

    companion object {
        private val json = Json { encodeDefaults = true }

        /** Penalties the current special question put in the cagnotte; the next question can win them. */
        private fun specialPending(session: GameSession): Int {
            val special = session.specialRound ?: return 0
            special.delegationResult?.takeIf { it.questionId == session.currentQuestion?.id }?.let { return it.cagnotteChange.coerceAtLeast(0) }
            val result = special.lastResult?.takeIf { it.questionId == session.currentQuestion?.id } ?: return 0
            return result.penalties.values.sum()
        }

        fun from(session: GameSession, port: Int = 8080): TvState {
            val networkSession = LocalMediaUrls.networkSession(session)
            val questionVisible = session.state in setOf(
                GameState.QUESTION_ACTIVE, GameState.ANSWER_REVIEW, GameState.REVEAL_ANSWER, GameState.ROUND_SUMMARY
            )
            val q = networkSession.currentQuestion?.takeIf { questionVisible }
            val reveal = session.state in setOf(GameState.REVEAL_ANSWER, GameState.ROUND_SUMMARY)
            val reviewSubmission = if(session.state==GameState.ANSWER_REVIEW)
                session.validatedWrittenTeamId?.let {session.submissions[it]} ?: session.pendingWrittenAnswers().firstOrNull() else null
            val config = session.timingConfig
            // Before a question starts, its picture still lacks the session's reveal effect (applied at start).
            val guess = session.currentQuestion as? Question.GuessWho
            val pictureReveal = guess != null && !guess.imageUrl.isNullOrBlank() &&
                (guess.imageRevealMode != com.example.triviaparty.model.ImageRevealMode.NONE ||
                    session.state in setOf(GameState.CATEGORY_INTRO, GameState.WAGER_OPEN) &&
                    session.sessionImageRevealMode in com.example.triviaparty.model.ImageRevealMode.entries.map { it.name } - "NONE")
            return TvState(
                roomId = session.roomId,
                phase = session.state,
                questionReading = session.questionReading,
                joinUrl = "http://${session.hostIpAddress}:$port/play",
                // Only the lobby shows it, and it is too large to resend with every other snapshot.
                joinQrUrl = if (session.state == GameState.LOBBY)
                    com.example.triviaparty.util.JoinQrSvg.dataUri("http://${session.hostIpAddress}:$port/play") else "",
                secondsPerFlip = session.timingConfig.secondsPerFlip,
                imageRevealDurationSeconds = (session.currentQuestion as? Question.GuessWho)
                    ?.takeIf { it.imageRevealMode != com.example.triviaparty.model.ImageRevealMode.NONE }
                    ?.let { ImageRevealTiming.REVEAL_DURATION_SECONDS } ?: 0,
                answerTimeSeconds = session.delegationPhaseSeconds() ?: session.answerTimeSeconds,
                timerPaused = session.timerPaused,
                subjectVote=session.subjectVoting?.let { TvSubjectVote(it.candidates,it.selected,it.totals(),it.round,it.remainingSlots,it.hostTieBreak,it.completed,it.ballots.size) },
                answerSoundId=session.answerSoundId,answerSound=session.answerSound,answerSoundClip=session.answerSoundClip,
                answerSoundPlaybackEnabled=session.answerSoundPlaybackEnabled,
                speedUpMusicForClueTransition=session.speedUpMusicForClueTransition,
                audioBankVersion=session.audioBankVersion,
                gameEndSoundClip=session.gameEndSoundClip,
                buzzerSoundId=session.buzzerSoundId,
                readyCount=session.teams.count { it.isConnected && it.id in session.readyTeamIds },
                connectedCount=session.teams.count { it.isConnected },
                playersReadyReading=session.questionReading && session.currentQuestion?.isChronologyQuestion()==true,
                // Text clues only: a picture reveals continuously and has none to count.
                clueCount=if (pictureReveal) 0 else guess?.clues?.size ?: 0,
                pictureReveal=pictureReveal,
                hostless = session.hostless != null,
                teamSlots = session.hostless?.teamSlots ?: 0,
                pausedBy = session.pausedByTeamId?.let { id -> session.teams.find { it.id == id }?.name },
                contestText = session.openContestText(),
                inRoundMusicMode=when {
                    session.state != GameState.QUESTION_ACTIVE || session.questionReading -> null
                    session.currentQuestion is Question.GuessWho && session.currentQuestion.imageRevealMode != com.example.triviaparty.model.ImageRevealMode.NONE -> "IMAGE_GUESS_WHO"
                    session.currentQuestion is Question.GuessWho -> "GUESS_WHO"
                    else -> "THINKING"
                },
                category = session.currentCategory,
                categories = session.availableCategories,
                categoryAnswerMode = session.currentCategoryAnswerMode,
                categoryQuestionTypes = session.currentCategoryQuestionTypes,
                categoryQuestionCount = session.currentCategoryQuestionCount,
                picker = session.teams.find { it.id == session.pickerTeamId }?.name,
                round = session.displayedProgress().first,
                totalRounds = session.displayedProgress().second,
                special = session.inSpecialRound,
                specialKind = session.specialRound?.takeIf { session.inSpecialRound }?.kind?.name,
                floorNote = delegationFloorNote(session),
                specialNote = if (reveal) delegationResultNote(session) else null,
                specialVolunteers = if (session.inSpecialRound) session.teams.filter { it.id in session.specialRound!!.volunteerIds }.map { it.name } else emptyList(),
                specialParticipants = if (session.inSpecialRound) session.teams.filter { it.id in session.specialRound!!.participantIds }.map { it.name } else emptyList(),
                question = q?.let { TvQuestion.from(it, reveal, session.currentFlipNumber).let { tv ->
                    when {
                        tv.imageRevealMode != null -> tv.copy(answerMode="BUZZER")
                        session.currentCategoryAnswerMode==CategoryAnswerMode.WRITTEN -> tv.copy(answerMode="WRITTEN")
                        else -> tv
                    }
                } },
                teams = session.teams.mapIndexed { colorIndex,it ->
                    val submission = session.submissions[it.id]
                    val matching = q != null && submission?.questionId == q.id && submission.isLocked
                    val result = if(!matching) null else if(reveal || session.state==GameState.ANSWER_REVIEW) submission?.isCorrect
                        else if(session.state==GameState.QUESTION_ACTIVE) q?.choiceVerdict(submission!!.answer) else null
                    // The stake rides above the tile; its outcome shows as soon as the team's own answer is ruled on.
                    val wagerOn = q != null && session.categoryWagerQuestionId == q.id && it.id in session.categoryWagerLimits
                    val stake = if (wagerOn) session.categoryWagers[it.id]?.takeIf { amount -> amount > 0 } else null
                    val settled = session.categoryWagerResults.firstOrNull { r -> r.teamId == it.id }?.takeIf { session.categoryWagerSettled }
                    val ruled = if (matching) submission?.isCorrect else null
                    val wagerDelta = when {
                        stake == null -> null
                        settled != null -> settled.delta
                        it.id in session.wagerForfeitTeamIds || ruled == false -> -stake
                        ruled == true -> stake
                        else -> null
                    }
                    val wagerApplied = if (stake != null) settled?.delta ?: 0 else 0
                    TvTeam(it.name, it.score, submission?.isLocked == true, it.isConnected,
                        correct = reveal && q != null && submission?.questionId == q.id &&
                            submission.isLocked && submission.isCorrect == true,
                        answerResult = result,colorIndex=colorIndex,
                        ready = session.hostless != null && it.id in session.readyTeamIds,
                        vote = session.voteBanners[it.id],
                        typed = if (session.hostless != null && reveal) session.typedAnswer(it.id) else null,
                        quit = it.id in session.quitTeamIds,
                        wager = stake, wagerDelta = wagerDelta, wagerApplied = wagerApplied,
                        potShare = if (q != null) session.potClaim?.takeIf { c -> c.questionId == q.id }?.shares?.get(it.id) ?: 0 else 0,
                        attempts = if (session.hostless != null && q != null) attemptsOf(session, it.id) else emptyList())
                },
                flip = session.currentFlipNumber,
                secondsRemaining = (config.secondsPerFlip - session.elapsedSecondsInFlip).coerceAtLeast(0),
                points = session.currentDelegationStakes()?.first ?: q?.reward(session.currentFlipNumber, session.elapsedSecondsInFlip) ?: 0,
                // In the special round the cagnotte is its own; penalties paid on this question wait for the next.
                pot = session.specialRound?.takeIf { session.inSpecialRound }?.let { it.cagnotte - specialPending(session) } ?: session.claimablePot(),
                potPending = if (session.inSpecialRound) specialPending(session) else session.pot - session.claimablePot(),
                categoryAnswerTimeSeconds = session.currentCategoryAnswerTimeSeconds,
                submittedAnswer = (reviewSubmission?.answer as? AnswerValue.TextSelection)?.text,
                submittedAnswerResult = reviewSubmission?.isCorrect,
                answeringTeam = (if(session.state==GameState.ANSWER_REVIEW) reviewSubmission?.teamId else session.answerTimerTeamId)
                    ?.let { teamId -> session.teams.find { it.id == teamId }?.name },
                answerSecondsRemaining = session.answerTimerRemainingSeconds.takeIf { session.answerTimerRunning },
                wagerResults = session.categoryWagerResults.takeIf { session.state == GameState.WAGER_RESULTS }.orEmpty()
            )
        }
    }
}

private fun nameOf(session: GameSession, teamId: String?) = session.teams.find { it.id == teamId }?.name.orEmpty()

/** What the team on the floor is doing in the Ronde Délégation, under its name. */
private fun delegationFloorNote(session: GameSession): String? {
    val delegation = session.specialRound?.takeIf { session.inDelegationRound }?.delegation ?: return null
    val (x, y) = session.currentDelegationStakes() ?: return null
    return when {
        delegation.phase == DelegationPhase.CHOOSING -> "Choisit un délégué ou répond seule \u00b7 enjeu +$x"
        delegation.delegateId == null -> "Répond seule \u00b7 +${x + y} / \u2212${x + y}"
        else -> "Délégué par ${nameOf(session, delegation.buzzerId)} \u00b7 +$y / \u2212$x"
    }
}

/** The outcome of the last Ronde Délégation question, in a line. */
private fun delegationResultNote(session: GameSession): String? {
    val special = session.specialRound?.takeIf { session.inDelegationRound } ?: return null
    val result = special.delegationResult?.takeIf { it.questionId == session.currentQuestion?.id }
        ?: return if (special.delegation == null) "Personne n\u2019a buzzé" else null
    fun signed(delta: Int) = if (delta >= 0) "+$delta" else "\u2212${-delta}"
    val parts = mutableListOf(if (result.correct) "Bonne réponse" else "Mauvaise réponse",
        "${nameOf(session, result.buzzerId)} ${signed(result.buzzerDelta)}")
    result.delegateId?.let { parts += "${nameOf(session, it)} ${signed(result.delegateDelta)}" }
    parts += if (result.correct) "cagnotte vidée" else "cagnotte +${result.cagnotteChange}"
    return parts.joinToString(" \u00b7 ")
}

@Serializable data class TvSubjectVote(val candidates: List<String>, val selected: List<String>, val totals: Map<String,Int>,
    val round: Int, val slots: Int, val hostTieBreak: Boolean, val completed: Boolean, val ballots: Int)

@Serializable
data class TvTeam(val name: String, val score: Int, val locked: Boolean, val connected: Boolean,
    val correct: Boolean = false, val answerResult: Boolean? = null,val colorIndex: Int = 0,
    /** Hostless games: ready for the next step, the vote cast above the tile, the typed answer, and having left. */
    val ready: Boolean = false, val vote: Boolean? = null, val typed: String? = null, val quit: Boolean = false,
    /** Stake on the current question, what it wins or loses once known, and what the score already holds of it. */
    val wager: Int? = null, val wagerDelta: Int? = null, val wagerApplied: Int = 0,
    /** This team's share of the pot for the current question, already in its score. */
    val potShare: Int = 0,
    /** Typed answers to the current question, wrong ones included, oldest first. */
    val attempts: List<TvAttempt> = emptyList())

@Serializable data class TvAttempt(val text: String, val correct: Boolean)

/** The answers a team typed for this question; the last one follows the current ruling, which a vote may have changed. */
private fun attemptsOf(session: GameSession, teamId: String): List<TvAttempt> {
    val own = session.answerLog.filter { it.teamId == teamId }
    val final = session.submissions[teamId]?.isCorrect
    return own.mapIndexed { index, attempt ->
        val last = index == own.lastIndex && final != null && attempt.text == session.typedAnswer(teamId)
        TvAttempt(attempt.text, if (last) final == true else attempt.correct)
    }
}

@Serializable
data class TvQuestion(
    val prompt: String,
    val imageUrl: String?,
    val options: List<String>,
    val answer: String?,
    val mapTarget: Question.MapTarget? = null,
    val mapOptions: List<TvMapOption> = emptyList(),
    val id: String = "",
    val answerMode: String? = null,
    val imageRevealMode: String? = null,
    val imageRevealStep: Int = 0,
    val imageRevealSteps: Int = 1,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val correctOptionIndex: Int? = null
) {
    companion object {
        fun from(question: Question, reveal: Boolean, flipNumber: Int = 0): TvQuestion {
            val choices = when (question) {
                is Question.MultipleChoice -> question
                is Question.SpeedRace -> question.subQuestion
                else -> null
            }
            val answer = if (!reveal) null else when (question) {
                is Question.MultipleChoice -> question.options.getOrNull(question.correctOptionIndex)
                is Question.SpeedRace -> question.subQuestion.options.getOrNull(question.subQuestion.correctOptionIndex)
                is Question.Ordering -> question.correctOrderIds.mapNotNull { id ->
                    question.items.find { it.id == id }?.text
                }.joinToString(" → ")
                is Question.TextAnswer -> question.acceptableAnswers.firstOrNull()
                is Question.GuessWho -> question.acceptableAnswers.firstOrNull()
                is Question.MapPin -> question.options.getOrNull(question.correctOptionIndex)?.label ?: "Réponse indiquée sur la carte"
            }
            return TvQuestion(
                id = question.id,
                answerMode = if (question is Question.TextAnswer || question is Question.GuessWho) "BUZZER" else "SIMULTANEOUS",
                imageRevealMode = (question as? Question.GuessWho)?.imageRevealMode?.takeIf { it != com.example.triviaparty.model.ImageRevealMode.NONE }?.name,
                imageRevealStep = flipNumber,
                imageRevealSteps = (question as? Question.GuessWho)?.let { if (it.imageRevealMode == com.example.triviaparty.model.ImageRevealMode.NONE) it.clues.size else it.imageRevealSteps } ?: 1,
                correctOptionIndex = choices?.correctOptionIndex?.takeIf { reveal },
                prompt = if (question is Question.Ordering) {
                    question.prompt.substringBefore('\n') + "\n" +
                        question.items.joinToString("\n") { "• ${it.text}" }
                } else if (reveal && !question.isChronologyQuestion()) {
                    question.revealPrompt()
                } else {
                    val rawPrompt = question.activePrompt(flipNumber)
                    // Compact long descriptions or prompts if needed to stay well within limits
                    if (rawPrompt.length > 1000) rawPrompt.take(1000) + "…" else rawPrompt
                },
                imageUrl = question.imageUrl ?: choices?.imageUrl,
                options = question.spectatorOptions().let { opts ->
                    if (opts.size > 20) opts.take(20) else opts
                },
                answer = answer,
                mapTarget = (question as? Question.MapPin)?.target?.takeIf { reveal },
                mapOptions = (question as? Question.MapPin)?.options?.map { TvMapOption(it.label, it.xRatio, it.yRatio) }?.let { if (it.size > 50) it.take(50) else it }.orEmpty()
            )
        }
    }
}

@Serializable
data class TvMapOption(val label: String, val xRatio: Float, val yRatio: Float)
