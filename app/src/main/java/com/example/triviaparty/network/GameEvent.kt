package com.example.triviaparty.network

import com.example.triviaparty.model.AnswerValue
import com.example.triviaparty.model.GameSession
import com.example.triviaparty.model.CategoryGameRules
import com.example.triviaparty.model.HourglassConfig
import kotlinx.serialization.Serializable

@Serializable
sealed class GameEvent {

    // --- Client -> Server Events ---
    @Serializable
    data class JoinRoom(val roomId: String, val teamName: String, val sessionToken: String, val playerName: String = "") : GameEvent()

    @Serializable
    data class UpdateDraftAnswer(val teamId: String, val questionId: String, val answer: AnswerValue) : GameEvent()

    @Serializable
    data class LockAnswer(val teamId: String, val questionId: String, val answer: AnswerValue) : GameEvent()
    /** A team says it is ready (or not) in the lobby of a hostless game. */
    /** A team asks to take part in the special round (or withdraws). */
    @Serializable data class SpecialVolunteer(val teamId: String, val volunteering: Boolean = true, val declining: Boolean = false) : GameEvent()
    /** Ronde Délégation: the team that buzzed hands the answer to [delegateId], or answers itself when it is null. */
    @Serializable data class ChooseDelegate(val teamId: String, val delegateId: String? = null) : GameEvent()
    @Serializable data class SetLobbyReady(val teamId: String, val ready: Boolean = true) : GameEvent()
    /** The team that buzzed types its answer (hostless games). */
    @Serializable data class SubmitBuzzAnswer(val teamId: String, val questionId: String, val text: String) : GameEvent()
    /** The team passes on this question instead of answering (hostless games). */
    @Serializable data class DeclineAnswer(val teamId: String, val questionId: String) : GameEvent()
    /** Asks the other teams to change the ruling on a typed answer after the reveal (hostless games). */
    @Serializable data class ContestAnswer(val teamId: String, val targetTeamId: String, val questionId: String) : GameEvent()
    @Serializable data class CastContestVote(val teamId: String, val contestId: String, val approve: Boolean) : GameEvent()
    /** The team leaves a hostless game for good; its score stays in the ranking. */
    @Serializable data class QuitGame(val teamId: String) : GameEvent()
    /** One player's opinion of a question after its answer is shown: a button, taken back or not, or a comment. */
    @Serializable data class SubmitFeedback(val teamId: String, val questionId: String, val tag: String, val on: Boolean = true, val text: String = "") : GameEvent()
    @Serializable data class PauseGame(val teamId: String) : GameEvent()
    /** The pausing team resumes at once; the other teams resume only when all of them ask. */
    @Serializable data class ResumeGame(val teamId: String) : GameEvent()
    @Serializable data class PlayerReady(val teamId: String,val questionId: String,val clueIndex: Int) : GameEvent()
    @Serializable data class HostJudgeWrittenAnswer(val teamId: String,val questionId: String,val correct: Boolean,val playSound: Boolean = false) : GameEvent()

    @Serializable data class HostContinueWrittenReview(val questionId: String) : GameEvent()

    @Serializable
    data class HostStartGame(
        val categories: List<String>,
        val totalRounds: Int = 5,
        val timingConfig: HourglassConfig = HourglassConfig(),
        val answerTimeSeconds: Int = 10,
        val categoryRules: Map<String, CategoryGameRules> = emptyMap(),
        val voteSettings: com.example.triviaparty.model.VoteSettings? = null,
        val allAudiencesOnly: Boolean = false,
        val questionsPerPackage: Int = 6,
        val answerSoundsEnabled: Boolean = true,
        val teamMode: Boolean = false,
        val buzzerSoundsEnabled: Boolean = true,
        val limitQuestionsPerCategory: Boolean = false,
        val hostless: com.example.triviaparty.model.HostlessSetup? = null,
        /** Adds one Ronde hématophage somewhere between the first and the last package. */
        val specialRounds: Boolean = false
    ) : GameEvent()

    @Serializable data class HostSkipCategory(val category: String) : GameEvent()

    @Serializable object HostOpenSubjectVote : GameEvent()
    @Serializable object HostCloseSubjectVote : GameEvent()
    @Serializable data class SubmitSubjectVote(val teamId: String, val round: Int, val subjects: List<String>) : GameEvent()
    @Serializable data class HostBreakSubjectTie(val subjects: List<String>) : GameEvent()

    @Serializable
    object HostBeginCategorySelect : GameEvent()

    @Serializable
    object HostOfferCategoryWager : GameEvent()

    @Serializable
    data class SubmitCategoryWager(val teamId: String, val questionId: String, val amount: Int) : GameEvent()
    @Serializable data class VoteCategoryWager(val teamId:String,val questionId:String,val proposalId:String,val approve:Boolean):GameEvent()

    @Serializable
    data class HostSelectCategory(val category: String) : GameEvent()

    @Serializable
    data class HostNextQuestion(val questionId: String? = null) : GameEvent()

    @Serializable
    object HostPauseTimer : GameEvent()

    @Serializable
    object HostResumeTimer : GameEvent()

    @Serializable
    object HostStartQuestionTimer : GameEvent()
    @Serializable object HostAdvanceClue : GameEvent()

    @Serializable
    object HostRevealAnswer : GameEvent()

    @Serializable
    data class HostJudgeTextBuzz(val teamId: String, val correct: Boolean,val playSound: Boolean = false) : GameEvent()

    @Serializable
    object HostStartTextAnswerTimer : GameEvent()

    @Serializable
    data class HostAdjustScore(val teamId: String, val deltaPoints: Int) : GameEvent()

    /** Turns the last accepted answer into a refused one, or the reverse, with its points or penalty. */
    @Serializable
    object HostReverseLastJudgement : GameEvent()

    @Serializable
    data class HostSetScore(val teamId: String, val newScore: Int) : GameEvent()

    @Serializable
    data class HostApproveRejoin(val teamName: String, val newSessionToken: String) : GameEvent()

    @Serializable
    data class HostSetValidationMode(val requireValidation: Boolean) : GameEvent()

    @Serializable
    data class HostValidateTeam(val teamName: String, val approve: Boolean, val sessionToken: String? = null) : GameEvent()


    // --- Server -> Client Events ---
    @Serializable
    data class RoomStateBroadcast(val session: GameSession) : GameEvent()

    @Serializable
    data class JoinResponse(
        val success: Boolean,
        val message: String,
        val teamId: String? = null,
        val requiresHostApproval: Boolean = false,
        val playerId: String? = null
    ) : GameEvent()

    @Serializable
    data class HourglassTick(val flipNumber: Int, val elapsedSecondsInFlip: Int) : GameEvent()

    @Serializable
    data class ErrorEvent(val message: String) : GameEvent()
}
