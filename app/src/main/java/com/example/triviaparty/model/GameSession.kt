package com.example.triviaparty.model

import kotlinx.serialization.Serializable

@Serializable
enum class GameState {
    LOBBY,
    SUBJECT_VOTING,
    CATEGORY_SELECT,
    CATEGORY_INTRO,
    WAGER_OPEN,
    WAGER_RESULTS,
    QUESTION_ACTIVE,
    ANSWER_REVIEW,
    REVEAL_ANSWER,
    ROUND_SUMMARY,
    GAME_ENDED
}

@Serializable
data class GameSession(
    val roomId: String,
    val subjectVoting: SubjectVoting? = null,
    val answerSoundId: Int = 0,
    val answerSound: String? = null,
    val answerSoundClip: String? = null,
    val answerSoundsEnabled: Boolean = true,
    val buzzerSoundsEnabled: Boolean = true,
    val answerSoundPlaybackEnabled: Boolean = true,
    val speedUpMusicForClueTransition: Boolean = false,
    val gameEndSoundClip: String = "game-end.wav",
    val buzzerSoundId: Int = 0,
    val categoryBuzzerSound: String = "wolf",
    val sessionImageRevealMode: String = "PIXELATE",
    val buzzQueue: List<BuzzPress> = emptyList(),
    val state: GameState = GameState.LOBBY,
    val currentCategory: String? = null,
    val currentCategoryAnswerMode: CategoryAnswerMode? = null,
    val currentCategoryAnswerTimeSeconds: Int = 0,
    val currentCategoryQuestionTypes: List<String> = emptyList(),
    val currentCategoryQuestionCount: Int = 0,
    val masterCategories: List<String> = emptyList(),
    val availableCategories: List<String> = emptyList(),
    val retiredCategories: List<String> = emptyList(),
    val currentQuestion: Question? = null,
    val teams: List<Team> = emptyList(),
    val teamMode: Boolean = false,
    val players: List<Player> = emptyList(),
    /** In team mode, the first player to edit or submit owns that team's answer until its normal reset. */
    val answeringPlayerIds: Map<String, String> = emptyMap(),
    val pendingJoinRequests: List<String> = emptyList(),
    val requireHostValidation: Boolean = false,
    val currentFlipNumber: Int = 0,
    val elapsedSecondsInFlip: Int = 0,
    val questionReading: Boolean = false,
    val readyTeamIds: List<String> = emptyList(),
    val validatedWrittenTeamId: String? = null,
    val lastJudgement: LastJudgement? = null,
    /** Penalties and lost wagers waiting for the next correct answer. */
    val pot: Int = 0,
    val potClaim: PotClaim? = null,
    /** Set for a game without a host; null for a normal hosted game. */
    val hostless: HostlessSetup? = null,
    val timerPaused: Boolean = false,
    val submissions: Map<String, AnswerSubmission> = emptyMap(), // teamId -> AnswerSubmission
    val textBuzzedTeamIds: List<String> = emptyList(),
    val answerTimerTeamId: String? = null,
    val answerTimerRemainingSeconds: Int? = null,
    val answerTimerRunning: Boolean = false,
    val pickerTeamId: String? = null,
    val roundNumber: Int = 0,
    val totalRounds: Int = 5,
    val categoryQuestionLimit: Int? = null,
    val timingConfig: HourglassConfig = HourglassConfig(),
    val answerTimeSeconds: Int = 10,
    val categoryRules: Map<String, CategoryGameRules> = emptyMap(),
    val categoryWagerQuestionId: String? = null,
    val categoryWagerLimits: Map<String, Int> = emptyMap(),
    val categoryWagers: Map<String, Int> = emptyMap(),
    val categoryWagerProposals: Map<String, CategoryWagerProposal> = emptyMap(),
    val categoryWagerResults: List<CategoryWagerResult> = emptyList(),
    val categoryWagerSettled: Boolean = false,
    val categoryWagerResultsShown: Boolean = false,
    val playedQuestionIds: List<String> = emptyList(),
    val hostIpAddress: String = "127.0.0.1",
    val audioBankVersion: String = "classical-answer-cues-20261025"
)
