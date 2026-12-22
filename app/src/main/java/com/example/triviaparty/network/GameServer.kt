package com.example.triviaparty.network

import com.example.triviaparty.cast.TvState
import com.example.triviaparty.data.GamePackageImportRepository
import com.example.triviaparty.data.QuestionBankRepository
import com.example.triviaparty.data.balancedCategoryOrder
import com.example.triviaparty.data.categoryProfileFor
import com.example.triviaparty.data.GamePackageRepository
import com.example.triviaparty.data.browseGroup
import com.example.triviaparty.data.isTestPackage
import com.example.triviaparty.data.combineGamePackages
import com.example.triviaparty.data.selectBalancedPackages
import com.example.triviaparty.data.CategoryProfile
import com.example.triviaparty.data.CategoryFormat
import com.example.triviaparty.data.HostReviewStore
import com.example.triviaparty.model.*
import com.example.triviaparty.data.withCategory
import com.example.triviaparty.util.LocalMediaUrls
import com.example.triviaparty.util.NetworkUtils
import io.ktor.http.ContentType
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.cio.*
import io.ktor.server.response.respondText
import io.ktor.server.response.respondBytes
import io.ktor.server.request.*
import kotlinx.serialization.json.jsonPrimitive
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.util.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot

private object DummyWebSocketSession : WebSocketSession {
    override val coroutineContext = Dispatchers.Default
    override val incoming = Channel<Frame>()
    override val outgoing = Channel<Frame>()
    override val extensions = emptyList<WebSocketExtension<*>>()
    override var maxFrameSize = 0L
    override var masking = false
    override suspend fun flush() {}
    override suspend fun send(frame: Frame) {}
    @Suppress("DEPRECATION")
    override fun terminate() {}
}

class GameServer(
    val port: Int = 8080,
    private val readTvAsset: ((String) -> String)? = null,
    private val importedPackagesDirectory: File? = null,
    private val readPlayerAsset: ((String) -> String)? = null,
    private val readTvBinaryAsset: ((String) -> ByteArray)? = null,
    private val privateReactions: com.example.triviaparty.model.PrivateReactionBank? = null,
    /** Shuffle each category's questions per game and prefer least-played ones. Tests turn this off for a fixed order. */
    private val rotateQuestions: Boolean = true
) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var serverEngine: ApplicationEngine? = null
    private val playHistory = com.example.triviaparty.data.QuestionPlayHistory(
        importedPackagesDirectory?.parentFile?.let { File(it, "question-history.json") })
    /** How often each category was played, so a random draw avoids the ones seen lately. */
    private val categoryHistory = com.example.triviaparty.data.QuestionPlayHistory(
        importedPackagesDirectory?.parentFile?.let { File(it, "category-history.json") })

    private val _gameSession = MutableStateFlow(GameSession(roomId = generateRoomId(), hostIpAddress = NetworkUtils.getLocalIpAddress()))
    val gameSession: StateFlow<GameSession> = _gameSession.asStateFlow()

    private val clientSessions = ConcurrentHashMap<WebSocketSession, String>() // WebSocketSession -> TeamId/Host
    private val clientPlayerIds = ConcurrentHashMap<WebSocketSession, String>() // WebSocketSession -> PlayerId in team mode
    // Hosts and TV viewers subscribe without joining as a player.
    private val subscribers = ConcurrentHashMap.newKeySet<WebSocketSession>()
    private val tvSubscribers = ConcurrentHashMap.newKeySet<WebSocketSession>()
    private val browserPlayers = ConcurrentHashMap.newKeySet<WebSocketSession>()
    private val judges = ConcurrentHashMap.newKeySet<WebSocketSession>()
    private val judgeToken = UUID.randomUUID().toString() + UUID.randomUUID().toString()
    fun privateJudgeUrl(): String = "http://${NetworkUtils.getLocalIpAddress()}:$port/judge#$judgeToken"
    private val pendingPlayers = ConcurrentHashMap<WebSocketSession, GameEvent.JoinRoom>()

    private var reactionPicker = AnswerReactionPicker(privateReactions?.clips?.takeIf { it.isNotEmpty() } ?: ReactionCatalogue.clips)
    private val endingSoundPicker = GameEndingSoundPicker()
    private val serverScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val clientMutationMutex = Mutex()
    private var broadcastJob: Job? = null
    private var timerJob: Job? = null
    private var lobbyJob: Job? = null
    /** Current time in milliseconds; tests replace it to move time by hand. */
    internal var clock: () -> Long = { System.currentTimeMillis() }
    private var answerTimerJob: Job? = null
    private var isTimerPaused = false
    private var gameTimingConfig: HourglassConfig? = null
    private var votePackages: List<GamePackage> = emptyList()
    private var questionsPerGeneratedPackage: Int = 6
    private var soundQuestionId: String? = null
    private var soundedResults: Map<String, Boolean?> = emptyMap()
    private var questionHasSound = false
    private var revealedSoundQuestionId: String? = null
    private var pendingForcedAnswerSoundOutcome: String? = null

    fun start() {
        if (serverEngine != null) return
        val localIp = NetworkUtils.getLocalIpAddress()
        _gameSession.value = _gameSession.value.copy(hostIpAddress = localIp,
            audioBankVersion = privateReactions?.version ?: _gameSession.value.audioBankVersion)


        serverEngine = embeddedServer(CIO, port = port, host = "0.0.0.0") {
            install(WebSockets) {
                pingPeriodMillis = 15000L
                timeoutMillis = 30000L
            }
            routing {
                get("/room-info") {
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    val current = _gameSession.value
                    val info = """{"type":"room-info","roomId":"${current.roomId}","hostIp":"${current.hostIpAddress}","roomName":"Trivia Room ${current.roomId}","teamsCount":${current.teams.size},"state":"${current.state.name}"}"""
                    call.respondText(info, ContentType.Application.Json)
                }
                get("/play") {
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    call.respondText(readPlayerAsset?.invoke("index.html") ?: "Player page unavailable",
                        ContentType.Text.Html)
                }
                get("/play/sound-sampler") { call.respondText(readPlayerAsset?.invoke("sound-sampler.html") ?: "", ContentType.Text.Html) }
                get("/play/sound-credits") { call.respondText(readPlayerAsset?.invoke("sound-credits.html") ?: "", ContentType.Text.Html) }
                get("/play/sounds/{name}") {
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    val name = call.parameters["name"]?.removeSuffix(".mp3")
                    val bytes = if (name in CategoryBuzzerSounds.ids) readTvBinaryAsset?.invoke("phone-sounds/$name.mp3") else null
                    if (bytes == null) call.respondText("Not found", status = io.ktor.http.HttpStatusCode.NotFound)
                    else call.respondBytes(bytes, ContentType("audio", "mpeg"))
                }
                get("/play/player.css") {
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    call.respondText(readPlayerAsset?.invoke("player.css") ?: "", ContentType.Text.CSS)
                }
                get("/play/player.js") {
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    call.respondText(readPlayerAsset?.invoke("player.js") ?: "", ContentType("application", "javascript"))
                }
                webSocket("/play/ws") {
                    browserPlayers.add(this)
                    subscribers.add(this)
                    try {
                        sendToSession(this, GameEvent.RoomStateBroadcast(LocalMediaUrls.networkSession(_gameSession.value, port)))
                        for (frame in incoming) {
                            if (frame is Frame.Text) handleClientMessage(this, frame.readText())
                        }
                    } finally {
                        browserPlayers.remove(this)
                        subscribers.remove(this)
                        dropPendingRequest(this)
                        disconnectPlayer(this)
                    }
                }
                get("/judge") {
                    call.respondText(readPlayerAsset?.invoke("judge.html") ?: "",ContentType.Text.Html)
                }
                get("/judge.js") {
                    call.respondText(readPlayerAsset?.invoke("judge.js") ?: "",ContentType("application","javascript"))
                }
                webSocket("/judge/ws") {
                    if (call.request.queryParameters["token"] != judgeToken) {
                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY,"Accès privé requis"))
                        return@webSocket
                    }
                    judges.add(this)
                    try {
                        send(Frame.Text(judgeStateText(_gameSession.value)))
                        for (frame in incoming) if (frame is Frame.Text) {
                            val fields = runCatching { Json.parseToJsonElement(frame.readText()).jsonObject }.getOrNull() ?: continue
                            val type = fields["type"]?.jsonPrimitive?.content?.substringAfterLast('.') ?: continue
                            if (type !in setOf("HostJudgeTextBuzz","HostStartQuestionTimer","HostPauseTimer","HostResumeTimer")) continue
                            if (fields["questionId"]?.jsonPrimitive?.content != _gameSession.value.currentQuestion?.id) continue
                            handleClientMessage(this,frame.readText())
                        }
                    } finally { judges.remove(this) }
                }
                get("/tv") {
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    call.respondText(
                        readTvAsset?.invoke("display.html") ?: localTvShell,
                        ContentType.Text.Html
                    )
                }

                get("/tv/cast") {
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    call.respondText(readTvAsset?.invoke("cast.html") ?: "Receiver unavailable", ContentType.Text.Html)
                }

                get("/tv/join-qr.svg") {
                    call.response.headers.append("Access-Control-Allow-Origin", "*")
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    val url = "http://${_gameSession.value.hostIpAddress}:$port/play"
                    call.respondText(com.example.triviaparty.util.JoinQrSvg.render(url), ContentType("image", "svg+xml"))
                }

                get("/tv/display.css") {
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    call.respondText(
                        readTvAsset?.invoke("receiver.css") ?: "",
                        ContentType.Text.CSS
                    )
                }

                get("/tv/display.js") {
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    call.respondText(
                        readTvAsset?.invoke("display.js") ?: "",
                        ContentType("application", "javascript")
                    )
                }

                get("/tv/receiver.js") {
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    call.respondText(
                        readTvAsset?.invoke("receiver.js") ?: "",
                        ContentType("application", "javascript")
                    )
                }

                listOf("feedback-good.png", "feedback-bad.png", "feedback-red-stroke.png").forEach { name ->
                    get("/tv/$name") {
                        val bytes = readTvBinaryAsset?.invoke(name)
                        if (bytes == null) call.respondText("Not found", status = io.ktor.http.HttpStatusCode.NotFound)
                        else call.respondBytes(bytes, ContentType("image", "png"))
                    }
                }
                get("/tv/hourglass.svg") {
                    call.respondText(readTvAsset?.invoke("hourglass.svg") ?: "", ContentType("image", "svg+xml"))
                }
                listOf("buzzer","success").forEach { kind ->
                    listOf("/tv/$kind-sampler","/tv/$kind-sampler.html").forEach { path ->
                        get(path) { call.respondText(readTvAsset?.invoke("$kind-sampler.html") ?: "",ContentType.Text.Html) }
                    }
                }
                get("/tv/audio-credits") {
                    val credits = privateReactions?.credits() ?: readTvAsset?.invoke("audio-credits.html") ?: "Audio credits unavailable"
                    call.respondText(credits.replace("</html>", "<p><a href=\"/tv/winner-music-credits\">Musiques de fin de partie</a> · <a href=\"/tv/in-round-music-credits\">Musiques de réflexion</a></p></html>"), ContentType.Text.Html)
                }

                get("/tv/music/cat-theme.mp3") {
                    call.response.headers.append("Cache-Control", "public, max-age=31536000, immutable")
                    val bytes=readTvBinaryAsset?.invoke("music/cat-theme.mp3")
                    if(bytes==null) call.respondText("Not found",status=io.ktor.http.HttpStatusCode.NotFound)
                    else respondAudio(call,bytes,ContentType("audio","mpeg"))
                }

                get("/tv/music/anitra-dance.mp3") {
                    call.response.headers.append("Cache-Control", "public, max-age=31536000, immutable")
                    val bytes=readTvBinaryAsset?.invoke("music/anitra-dance.mp3")
                    if(bytes==null) call.respondText("Not found",status=io.ktor.http.HttpStatusCode.NotFound)
                    else respondAudio(call,bytes,ContentType("audio","mpeg"))
                }

                get("/tv/in-round-music-credits") {
                    call.respondText(readTvAsset?.invoke("in-round-music-credits.html") ?: "", ContentType.Text.Html)
                }

                get("/tv/winner-music-credits") {
                    call.respondText(readTvAsset?.invoke("winner-music-credits.html") ?: "",ContentType.Text.Html)
                }

                get("/tv/sounds/{name}") {
                    call.response.headers.append("Cache-Control", "no-store, max-age=0")
                    val name=call.parameters["name"]
                    val allowed=com.example.triviaparty.model.AnswerReactions.isAllowed(name)
                    var servedName=name
                    var bytes=privateReactions?.audio("sounds/$name")
                    if(bytes==null && allowed && name!=null) bytes=readTvBinaryAsset?.invoke("sounds/$name")
                    if(bytes==null && allowed && name?.endsWith(".wav")==true) {
                        val mp3Name=name.removeSuffix(".wav")+".mp3"
                        if(com.example.triviaparty.model.AnswerReactions.isAllowed(mp3Name)) {
                            bytes=readTvBinaryAsset?.invoke("sounds/$mp3Name")
                            if(bytes!=null) servedName=mp3Name
                        }
                    }
                    if(bytes==null) call.respondText("Not found",status=io.ktor.http.HttpStatusCode.NotFound)
                    else respondAudio(call,bytes,ContentType("audio",if(servedName?.endsWith(".mp3")==true) "mpeg" else "wav"))
                }

                get("/media/{packageId}/{assetPath...}") {
                    val packageId = call.parameters["packageId"]
                    val assetPath = call.parameters.getAll("assetPath")?.joinToString("/")
                    val image = if (packageId != null && assetPath != null) {
                        importedPackagesDirectory?.let { GamePackageImportRepository.mediaFile(it, packageId, assetPath) }
                    } else null
                    if (image == null) {
                        call.respondText("Not found", status = io.ktor.http.HttpStatusCode.NotFound)
                    } else {
                        val contentType = when (image.extension.lowercase()) {
                            "png" -> ContentType.Image.PNG
                            "jpg", "jpeg" -> ContentType.Image.JPEG
                            "webp" -> ContentType("image", "webp")
                            else -> ContentType.Application.OctetStream
                        }
                        call.respondBytes(image.readBytes(), contentType)
                    }
                }

                webSocket("/tv/ws") {
                    tvSubscribers.add(this)
                    try {
                        send(Frame.Text(TvState.from(LocalMediaUrls.networkSession(_gameSession.value, port)).encode()))
                        for (frame in incoming) {
                            if (frame is Frame.Close) break
                        }
                    } catch (_: Exception) {
                        // TVs can disconnect when their browser is closed or sleeps.
                    } finally {
                        tvSubscribers.remove(this)
                    }
                }

                webSocket("/ws") {
                    // Only the Android host uses the full, answer-bearing protocol.
                    // remoteHost can resolve to "localhost" on Android; use the socket IP.
                    if (call.request.local.remoteAddress !in setOf("127.0.0.1","::1","0:0:0:0:0:0:0:1")) {
                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY,"Utilisez /play"))
                        return@webSocket
                    }
                    subscribers.add(this)
                    try {
                        sendToSession(this, GameEvent.RoomStateBroadcast(LocalMediaUrls.networkSession(_gameSession.value, port)))

                        for (frame in incoming) {
                            if (frame is Frame.Text) {
                                val text = frame.readText()
                                handleClientMessage(this, text)
                            }
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        subscribers.remove(this)
                        dropPendingRequest(this)
                        disconnectPlayer(this)
                    }
                }
            }
        }.start(wait = false)
    }

    fun stop() {
        timerJob?.cancel()
        lobbyJob?.cancel()
        stopAnswerTimer()
        serverEngine?.stop(1000, 2000)
        serverEngine = null
        subscribers.clear()
        tvSubscribers.clear()
        clientSessions.clear()
        clientPlayerIds.clear()
        browserPlayers.clear()
        judges.clear()
        pendingPlayers.clear()
    }

    private suspend fun handleClientMessage(session: WebSocketSession, text: String) {
        val event = try {
            json.decodeFromString<GameEvent>(text)
        } catch (e: Exception) {
            return
        }

        // Browser connections are always players, including before they join.
        if (session in browserPlayers && event !is GameEvent.JoinRoom &&
            event !is GameEvent.UpdateDraftAnswer && event !is GameEvent.LockAnswer && event !is GameEvent.SubmitCategoryWager && event !is GameEvent.VoteCategoryWager && event !is GameEvent.SubmitSubjectVote && event !is GameEvent.PlayerReady && event !is GameEvent.SetLobbyReady && event !is GameEvent.SpecialVolunteer && event !is GameEvent.ChooseDelegate && event !is GameEvent.SubmitBuzzAnswer && event !is GameEvent.DeclineAnswer &&
            event !is GameEvent.ContestAnswer && event !is GameEvent.CastContestVote &&
            event !is GameEvent.QuitGame && event !is GameEvent.PauseGame && event !is GameEvent.ResumeGame && event !is GameEvent.SubmitFeedback) return

        clientMutationMutex.withLock { when (event) {
            is GameEvent.JoinRoom -> handleJoinRoom(session, event)
            is GameEvent.SubmitCategoryWager -> if (clientSessions[session] == event.teamId) handleCategoryWager(session,event)
            is GameEvent.VoteCategoryWager -> if(clientSessions[session]==event.teamId)handleVoteCategoryWager(session,event)
            is GameEvent.HostOfferCategoryWager -> if (!clientSessions.containsKey(session)) offerCategoryWager()
            is GameEvent.UpdateDraftAnswer -> if (clientSessions[session] == event.teamId) handleUpdateDraftAnswer(session,event)
            is GameEvent.LockAnswer -> if (clientSessions[session] == event.teamId) handleLockAnswer(session,event)
            is GameEvent.HostStartGame -> if (!clientSessions.containsKey(session)) handleHostStartGame(event)
            is GameEvent.HostOpenSubjectVote -> if (!clientSessions.containsKey(session)) {
                val current=_gameSession.value
                if(current.state==GameState.LOBBY && current.subjectVoting!=null && current.teams.any { it.isConnected }) {
                    _gameSession.value=current.copy(state=GameState.SUBJECT_VOTING); broadcastState()
                }
            }
            is GameEvent.SubmitSubjectVote -> if(clientSessions[session]==event.teamId) handleSubjectVote(event)
            is GameEvent.HostCloseSubjectVote -> if(!clientSessions.containsKey(session)) closeSubjectVote()
            is GameEvent.HostBreakSubjectTie -> if(!clientSessions.containsKey(session)) breakSubjectTie(event)
            is GameEvent.HostSkipCategory -> if(!clientSessions.containsKey(session)) handleHostSkipCategory(event)
            is GameEvent.HostBeginCategorySelect -> if (!clientSessions.containsKey(session)) handleHostBeginCategorySelect()
            is GameEvent.HostSelectCategory -> handleHostSelectCategory(session, event)
            is GameEvent.HostNextQuestion -> if (!clientSessions.containsKey(session)) handleHostNextQuestion(event)
            is GameEvent.HostPauseTimer -> if (!clientSessions.containsKey(session)) {
                isTimerPaused = true
                _gameSession.value = _gameSession.value.copy(timerPaused=true)
                broadcastState()
            }
            is GameEvent.HostResumeTimer -> if (!clientSessions.containsKey(session)) {
                isTimerPaused = false
                _gameSession.value = _gameSession.value.copy(timerPaused=false)
                broadcastState()
            }
            is GameEvent.HostStartQuestionTimer -> if (!clientSessions.containsKey(session)) {
                handleHostStartQuestionTimer()
            }
            is GameEvent.HostAdvanceClue -> if (!clientSessions.containsKey(session)) handleHostAdvanceClue()
            is GameEvent.HostRevealAnswer -> if (!clientSessions.containsKey(session)) handleHostRevealAnswer()
            is GameEvent.PlayerReady -> if(clientSessions[session]==event.teamId) handlePlayerReady(event)
            is GameEvent.SetLobbyReady -> if(clientSessions[session]==event.teamId) handleSetLobbyReady(event)
            is GameEvent.SpecialVolunteer -> if(clientSessions[session]==event.teamId) handleSpecialVolunteer(event,clientPlayerIds[session])
            is GameEvent.ChooseDelegate -> if(clientSessions[session]==event.teamId) handleChooseDelegate(session,event)
            is GameEvent.SubmitBuzzAnswer -> if(clientSessions[session]==event.teamId) handleSubmitBuzzAnswer(event)
            is GameEvent.DeclineAnswer -> if(clientSessions[session]==event.teamId) handleDeclineAnswer(event)
            is GameEvent.ContestAnswer -> if(clientSessions[session]==event.teamId) handleContestAnswer(event)
            is GameEvent.QuitGame -> if(clientSessions[session]==event.teamId && !handleSinglePlayerLeaves(session,event.teamId)) handleQuitGame(event)
            is GameEvent.PauseGame -> if(clientSessions[session]==event.teamId) handlePauseGame(event)
            is GameEvent.ResumeGame -> if(clientSessions[session]==event.teamId) handleResumeGame(event)
            is GameEvent.CastContestVote -> if(clientSessions[session]==event.teamId) handleCastContestVote(event)
            is GameEvent.SubmitFeedback -> if(clientSessions[session]==event.teamId) handleSubmitFeedback(clientPlayerIds[session] ?: event.teamId,event)
            is GameEvent.HostContinueWrittenReview -> if(!clientSessions.containsKey(session)) handleContinueWrittenReview(event)
            is GameEvent.HostJudgeWrittenAnswer -> if(!clientSessions.containsKey(session)) handleWrittenJudgement(event)
            is GameEvent.HostJudgeTextBuzz -> handleHostJudgeTextBuzz(session, event)
            is GameEvent.HostStartTextAnswerTimer -> if (!clientSessions.containsKey(session)) startTextAnswerTimer()
            is GameEvent.HostReverseLastJudgement -> if (!clientSessions.containsKey(session)) handleHostReverseLastJudgement()
            is GameEvent.HostAdjustScore -> handleHostAdjustScore(event)
            is GameEvent.HostSetScore -> handleHostSetScore(event)
            is GameEvent.HostApproveRejoin -> handleHostApproveRejoin(event)
            is GameEvent.HostSetValidationMode -> handleHostSetValidationMode(event)
            is GameEvent.HostValidateTeam -> handleHostValidateTeam(session, event)
            else -> {}
        } }
    }

    private suspend fun handleJoinRoom(session: WebSocketSession, event: GameEvent.JoinRoom) {
        val currentSession = _gameSession.value
        if (event.roomId != currentSession.roomId || event.teamName.isBlank() ||
            event.teamName.trim().length > TeamLimits.MAX_NAME_LENGTH || event.sessionToken.isBlank() ||
            currentSession.teamMode && (event.playerName.isBlank() || event.playerName.length > 60)) {
            sendToSession(session, GameEvent.JoinResponse(false, "Code de partie ou nom d’équipe invalide."))
            return
        }
        if (clientSessions.containsKey(session)) return
        currentSession.hostlessJoinRefusal(event.teamName, event.sessionToken)?.let {
            sendToSession(session, GameEvent.JoinResponse(false, it)); return
        }
        if(currentSession.teamMode) {
            val player=currentSession.players.firstOrNull { it.sessionToken==event.sessionToken }
            if(player!=null) {
                val team=currentSession.teams.firstOrNull { it.id==player.teamId }
                if(team==null || !team.name.equals(event.teamName,ignoreCase=true)) {
                    sendToSession(session,GameEvent.JoinResponse(false,"This player is registered to a different team."));return
                }
                _gameSession.value=currentSession.copy(players=currentSession.players.map { if(it.id==player.id)it.copy(isConnected=true)else it },
                    teams=currentSession.teams.map { if(it.id==team.id)it.copy(isConnected=true)else it })
                clientSessions[session]=team.id;clientPlayerIds[session]=player.id
                sendToSession(session,GameEvent.JoinResponse(true,"Connection restored",team.id,playerId=player.id))
                broadcastState();return
            }
            if(currentSession.requireHostValidation && currentSession.hostless==null) {
                val label="${event.playerName.trim()} — ${event.teamName.trim()}"
                pendingPlayers[session]=event
                _gameSession.value=currentSession.copy(pendingJoinRequests=(currentSession.pendingJoinRequests+label).distinct())
                sendToSession(session,GameEvent.JoinResponse(false,"Host approval required.",requiresHostApproval=true))
                broadcastState();return
            }
            addTeamPlayer(session,event);return
        }
        val existingTeam = currentSession.teams.find { it.name.equals(event.teamName, ignoreCase = true) }

        if (existingTeam != null) {
            if (existingTeam.sessionToken == event.sessionToken) {
                val updatedTeams = currentSession.teams.map {
                    if (it.id == existingTeam.id) it.copy(isConnected = true) else it
                }
                _gameSession.value = currentSession.copy(teams = updatedTeams)
                clientSessions[session] = existingTeam.id
                sendToSession(session, GameEvent.JoinResponse(success = true, message = "Connexion rétablie", teamId = existingTeam.id))
                broadcastState()
            } else {
                pendingPlayers[session] = event
                _gameSession.value = currentSession.copy(pendingJoinRequests = (currentSession.pendingJoinRequests + event.teamName).distinct())
                sendToSession(session, GameEvent.JoinResponse(success = false, message = "Nom d’équipe déjà utilisé. Demande envoyée à l’hôte.", requiresHostApproval = true))
                broadcastState()
            }
        } else {
            if (currentSession.requireHostValidation && currentSession.hostless == null) {
                pendingPlayers[session] = event
                val updatedPending = (currentSession.pendingJoinRequests + event.teamName).distinct()
                _gameSession.value = currentSession.copy(pendingJoinRequests = updatedPending)
                sendToSession(session, GameEvent.JoinResponse(success = false, message = "Validation de l’hôte requise. Demande envoyée.", requiresHostApproval = true))
                broadcastState()
            } else {
                val newTeamId = UUID.randomUUID().toString()
                val newTeam = Team(id = newTeamId, name = event.teamName, sessionToken = event.sessionToken)
                val updatedTeams = currentSession.teams + newTeam
                _gameSession.value = currentSession.copy(teams = updatedTeams)
                clientSessions[session] = newTeamId
                sendToSession(session, GameEvent.JoinResponse(success = true, message = "Vous avez rejoint la partie", teamId = newTeamId))
                broadcastState()
            }
        }
    }

    private suspend fun addTeamPlayer(session:WebSocketSession,event:GameEvent.JoinRoom) {
        val current=_gameSession.value
        val existing=current.teams.firstOrNull { it.name.equals(event.teamName,ignoreCase=true) }
        val teamId=existing?.id ?: UUID.randomUUID().toString()
        val playerId=UUID.randomUUID().toString()
        val teams=if(existing==null)current.teams+Team(teamId,event.teamName.trim(),sessionToken=UUID.randomUUID().toString())
            else current.teams.map { if(it.id==teamId)it.copy(isConnected=true)else it }
        val player=Player(playerId,event.playerName.trim(),teamId,event.sessionToken)
        _gameSession.value=current.copy(teams=teams,players=current.players+player)
        clientSessions[session]=teamId;clientPlayerIds[session]=playerId
        sendToSession(session,GameEvent.JoinResponse(true,"You joined ${event.teamName.trim()}.",teamId,playerId=playerId))
        broadcastState()
    }

    private fun claimTeamAnswer(session:WebSocketSession,teamId:String):Boolean {
        val current=_gameSession.value
        if(!current.teamMode)return true
        val playerId=clientPlayerIds[session] ?: teamId
        val owner=current.answeringPlayerIds[teamId]
        if(owner!=null)return owner==playerId
        _gameSession.value=current.copy(answeringPlayerIds=current.answeringPlayerIds+(teamId to playerId))
        return true
    }

    /** The line the host sees for a join request. */
    private fun pendingLabel(request: GameEvent.JoinRoom, teamMode: Boolean) =
        if (teamMode) "${request.playerName.trim()} — ${request.teamName.trim()}" else request.teamName

    /** A player who leaves takes the join request with them, so the host's list never keeps a row nobody can answer. */
    private suspend fun dropPendingRequest(session: WebSocketSession) = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
        clientMutationMutex.withLock {
            val request = pendingPlayers.remove(session) ?: return@withLock
            val current = _gameSession.value
            val label = pendingLabel(request, current.teamMode)
            // Another connection may have asked under the same name.
            if (pendingPlayers.values.any { pendingLabel(it, current.teamMode).equals(label, ignoreCase = true) }) return@withLock
            val remaining = current.pendingJoinRequests.filter { !it.equals(label, ignoreCase = true) }
            if (remaining.size != current.pendingJoinRequests.size) {
                _gameSession.value = current.copy(pendingJoinRequests = remaining)
                broadcastState()
            }
        }
    }

    /** Runs under the same lock as every client event, so a closing socket cannot overwrite a change made at the same moment. */
    private suspend fun disconnectPlayer(session:WebSocketSession) = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
        clientMutationMutex.withLock {
            val teamId=clientSessions.remove(session) ?: return@withLock
            val playerId=clientPlayerIds.remove(session)
            if(playerId==null || !_gameSession.value.teamMode) {
                if(!clientSessions.containsValue(teamId))markTeamDisconnected(teamId)
                return@withLock
            }
            var updated=_gameSession.value.afterPlayerConnectionChanged(playerId,clientPlayerIds.containsValue(playerId))
            // A game without a host keeps waiting for a team whose last phone just dropped; the clock starts now.
            if(updated.hostless!=null && teamId !in updated.awaySince && updated.teams.any { it.id==teamId && !it.isConnected }) {
                updated=updated.copy(awaySince=updated.awaySince+(teamId to clock()))
            }
            _gameSession.value=updated
            broadcastState()
        }
    }

    private fun handleUpdateDraftAnswer(session:WebSocketSession,event: GameEvent.UpdateDraftAnswer) {
        val currentSession = _gameSession.value
        if (currentSession.state != GameState.QUESTION_ACTIVE || currentSession.questionReading || currentSession.currentQuestion?.id != event.questionId) return
        val existingSub = currentSession.submissions[event.teamId]
        if (existingSub?.isLocked == true) return
        if(!claimTeamAnswer(session,event.teamId))return
        val answerSession=_gameSession.value

        val newSub = AnswerSubmission(
            teamId = event.teamId,
            questionId = event.questionId,
            answer = event.answer,
            isLocked = false,
            timestamp = System.currentTimeMillis(),
            flipNumberWhenLocked = answerSession.currentFlipNumber
        )
        val newMap = answerSession.submissions + (event.teamId to newSub)
        _gameSession.value = answerSession.copy(submissions = newMap)
        broadcastState()
    }

    @Synchronized
    private fun handleLockAnswer(event: GameEvent.LockAnswer) {
        val session = clientSessions.keys.find { clientSessions[it] == event.teamId } ?: DummyWebSocketSession
        clientSessions[session] = event.teamId
        clientPlayerIds[session] = event.teamId
        handleLockAnswer(session, event)
    }

    @Synchronized
    private fun handleLockAnswer(session:WebSocketSession,event: GameEvent.LockAnswer) {
        val currentSession = _gameSession.value
        if (currentSession.state != GameState.QUESTION_ACTIVE || currentSession.questionReading || currentSession.currentQuestion?.id != event.questionId) return
        // The Ronde Délégation checks this itself: the buzzer's own buzz is a locked submission, yet it may still answer.
        if (currentSession.submissions[event.teamId]?.isLocked == true && !currentSession.inDelegationRound) return

        val question = currentSession.currentQuestion
        if (currentSession.inDelegationRound) { handleDelegationLock(session, event); return }
        if(currentSession.currentCategoryAnswerMode==CategoryAnswerMode.WRITTEN) {
            val text=(event.answer as? AnswerValue.TextSelection)?.text?.trim()?.take(240) ?: return
            if(text.isBlank()) return
            if(!claimTeamAnswer(session,event.teamId))return
            val answerSession=_gameSession.value
            val submission=AnswerSubmission(event.teamId,question.id,AnswerValue.TextSelection(text),true,System.currentTimeMillis(),answerSession.currentFlipNumber,answerSession.elapsedSecondsInFlip)
            _gameSession.value=answerSession.copy(submissions=answerSession.submissions+(event.teamId to submission))
            val connected=answerSession.teams.filter { it.isConnected }
            if(connected.isNotEmpty() && connected.all { _gameSession.value.submissions[it.id]?.isLocked==true }) beginWrittenReview()
            else broadcastState()
            return
        }
        if (question.isOralBuzzerQuestion() || (event.answer as? AnswerValue.TextSelection)?.text == "BUZZ") {
            if(!claimTeamAnswer(session,event.teamId))return
            val answerSession=_gameSession.value
            val updated = answerSession.recordBuzz(event.teamId, System.currentTimeMillis())
            if (updated == answerSession) return
            _gameSession.value = updated
            if (updated.buzzerSoundId != currentSession.buzzerSoundId) broadcastBuzzerCue(updated)
            startTextAnswerTimer()
            broadcastState()
            return
        }

        if(currentSession.teams.none { it.id == event.teamId } || !currentSession.mayAnswer(event.teamId)) return
        val acceptedAnswer = event.answer
        if(!claimTeamAnswer(session,event.teamId))return
        val answerSession=_gameSession.value

        val newSub = AnswerSubmission(
            teamId = event.teamId,
            questionId = event.questionId,
            answer = acceptedAnswer,
            isLocked = true,
            timestamp = System.currentTimeMillis(),
            flipNumberWhenLocked = currentSession.currentFlipNumber,
            elapsedSecondsInFlipWhenLocked = answerSession.elapsedSecondsInFlip
        )
        val newMap = answerSession.submissions + (event.teamId to newSub)
        _gameSession.value = answerSession.copy(submissions = newMap)

        val activeTeams = answerSession.teams.filter { it.isConnected && answerSession.mayAnswer(it.id) }
        val allLocked = activeTeams.all { team -> newMap[team.id]?.isLocked == true }
        if (allLocked && activeTeams.isNotEmpty()) {
            stopTimer()
            evaluateQuestionScoresAndReveal()
        } else {
            broadcastState()
        }
    }

    private fun handleHostStartGame(event: GameEvent.HostStartGame) {
        questionsPerGeneratedPackage = event.questionsPerPackage.coerceIn(1, 20)
        // A previous vote game leaves generated packages behind, which shrinks the category list
        // (254 -> 5) until restart. Every game starts from the full bank.
        QuestionBankRepository.resetGeneratedPackages()
        reactionPicker = AnswerReactionPicker(privateReactions?.clips?.takeIf { it.isNotEmpty() } ?: ReactionCatalogue.clips,event.allAudiencesOnly)
        votePackages=if(event.voteSettings==null) emptyList() else GamePackageRepository.packages.filter { pack ->
            !pack.isTestPackage() && GamePackageRepository.categoryNamesFor(pack).any { it in event.categories }
        }
        val settings=event.voteSettings?.let { VoteSettings(it.categories.coerceIn(1,50),it.setsPerCategory.coerceIn(1,50)) }
        val subjects=votePackages.groupBy { it.browseGroup() }.filterValues { it.size >= (settings?.setsPerCategory ?: 1) }.keys.sorted()
        val voting=settings?.takeIf { subjects.isNotEmpty() }?.let {
            SubjectVoting(it.copy(categories=it.categories.coerceAtMost(subjects.size)),subjects)
        }
        soundQuestionId=null; soundedResults=emptyMap();questionHasSound=false;revealedSoundQuestionId=null;pendingForcedAnswerSoundOutcome=null
        gameTimingConfig = event.timingConfig
        stopTimer()
        stopAnswerTimer()
        isTimerPaused = false
        val previousPlayerSessions = clientSessions.keys.toList()
        clientSessions.clear()
        clientPlayerIds.clear()
        pendingPlayers.clear()
        if (previousPlayerSessions.isNotEmpty()) {
            serverScope.launch {
                previousPlayerSessions.forEach { socket ->
                    runCatching { socket.close(CloseReason(CloseReason.Codes.NORMAL, "A new game has started")) }
                }
            }
        }

        val selectedCategories = if (event.categories.isNotEmpty()) event.categories else QuestionBankRepository.sampleCategories
        // Test only: a game with random categories (hosted or hostless) plays packages of the generated pool, one per
        // chosen category's subject, when kb-pool-test.json sits in the app's files folder; otherwise the classic bank.
        val kbPool = if (voting == null)
            com.example.triviaparty.data.KbPoolSource.loadFrom(importedPackagesDirectory?.parentFile) else null
        val kbPlan = kbPool?.let { pool ->
            val subjectOf = GamePackageRepository.packages.filter { !it.isTestPackage() }
                .flatMap { pack -> GamePackageRepository.categoryNamesFor(pack).map { it to pack.browseGroup() } }.toMap()
            val topics = selectedCategories.distinct().mapNotNull { subjectOf[it] }.filter { it in pool.topics }
            if (topics.isEmpty()) null else QuestionBankRepository.generatePackages(topics, 1, questionsPerGeneratedPackage,
                difficultyForQuestionId = { pool.difficulties[it] }, playCountForQuestionId = { playHistory.count(it) },
                source = pool.files, entitiesForQuestionId = { pool.entities[it].orEmpty() }, hubEntities = pool.hubs).takeIf { it.packages.isNotEmpty() }
        }
        val poolCategories = if (kbPlan != null) balancedCategoryOrder(kbPlan.categories, ::categoryProfileFor)
            else if(voting!=null) selectedCategories.distinct() else balancedCategoryOrder(
            getRemainingCategories(selectedCategories.distinct(), emptyList()), ::categoryProfileFor)
        val validCategories = poolCategories

        // Without a vote the chosen categories are played in packages, never in full (a classic category holds hundreds).
        val categoryQuestionLimit = event.questionsPerPackage.takeIf { event.limitQuestionsPerCategory || (event.hostless != null && voting == null) }
        val totalAvailableQuestions = poolCategories.sumOf { cat ->
            QuestionBankRepository.getQuestionsForCategory(cat).size.let { count ->
                categoryQuestionLimit?.let { minOf(count, it) } ?: count
            }
        }
        // The setup flow sends the intended playable question count (for example,
        // six questions per generated package). Do not expand it back to every
        // question in the source bank here.
        // Nobody in a hostless game picks how many questions to play: it plays every question of the
        // chosen categories (a vote sets its own total once it closes).
        val configuredRounds = if (event.hostless != null && voting == null) totalAvailableQuestions.coerceAtLeast(1)
            else event.totalRounds.coerceIn(1, totalAvailableQuestions.coerceAtLeast(1))

        specialRoundsOn = event.specialRounds
        QuestionBankRepository.setSpecialPackage(null)
        val freshRoomId = generateRoomId()
        val sessionRevealMode = listOf("PIXELATE", "BLUR", "SHUFFLE", "UNCOVER").random()
        _gameSession.value = _gameSession.value.copy(
            roomId = freshRoomId,
            subjectVoting=voting,
            answerSoundId=0,answerSound=null,answerSoundClip=null,answerSoundsEnabled=event.answerSoundsEnabled,buzzerSoundsEnabled=event.buzzerSoundsEnabled,
            answerSoundPlaybackEnabled=true,speedUpMusicForClueTransition=false,buzzerSoundId=0,
            sessionImageRevealMode=sessionRevealMode,
            gameEndSoundClip=endingSoundPicker.choose(),
            state = GameState.LOBBY,
            // Team mode also works without a host: a team is then a group of phones sharing one name.
            teamMode=event.teamMode,players=emptyList(),answeringPlayerIds=emptyMap(),
            categoryWagerQuestionId = null,
            categoryWagerLimits = emptyMap(),
            categoryWagers = emptyMap(),
            categoryWagerProposals=emptyMap(),
            categoryWagerResults = emptyList(),
            categoryWagerSettled = false,
            categoryWagerResultsShown = false,
            pot = 0, potClaim = null, potBeforeQuestion = null, lastJudgement = null,
            hostless = event.hostless?.normalized(),
            contests = emptyList(), contestQuotaUsed = emptyMap(), contestWindowEndsMs = null, voteBanners = emptyMap(), wagerForfeitTeamIds = emptyList(),
            phaseId = null, phaseDeadlineMs = null,
            quitTeamIds = emptyList(), awaySince = emptyMap(), pausedByTeamId = null, pausedAtMs = null, resumeVotes = emptyList(),
            lobbyDeadlineMs = event.hostless?.let { clock() + HostlessTiming.LOBBY_TIMEOUT_MS },
            readyTeamIds = emptyList(),
            currentCategory = null,
            currentCategoryAnswerMode = null,
            currentCategoryAnswerTimeSeconds = 0,
            currentCategoryQuestionTypes = emptyList(),
            currentCategoryQuestionCount = 0,
            masterCategories = poolCategories,
            availableCategories = validCategories,
            retiredCategories = emptyList(),
            pickerTeamId = null,
            currentQuestion = null,
            teams = emptyList(),
            pendingJoinRequests = emptyList(),
            requireHostValidation = false,
            currentFlipNumber = 0,
            elapsedSecondsInFlip = 0,
            submissions = emptyMap(),
            textBuzzedTeamIds = emptyList(), buzzQueue = emptyList(),
            answerTimerTeamId = null,
            answerTimerRemainingSeconds = null,
            answerTimerRunning = false,
            roundNumber = 0,
            totalRounds = configuredRounds,
            categoryQuestionLimit = categoryQuestionLimit,
            timingConfig = event.timingConfig,
            answerTimeSeconds = event.answerTimeSeconds.coerceAtLeast(1),
            categoryRules = if (kbPlan != null) kbPlan.packages.associate { it.category to CategoryGameRules(HourglassConfig(), 10) }
                else event.categoryRules.filterKeys { it in validCategories },
            playedQuestionIds = emptyList(),
            specialRound = null
        )
        if (event.specialRounds && voting == null) _gameSession.value = withSpecialRound(_gameSession.value, kbPool)
        broadcastState()
        startLobbyWatcher()
    }

    /** Moves a hostless game along every second: the lobby, then every wait of the game. */
    private fun startLobbyWatcher() {
        lobbyJob?.cancel()
        if (_gameSession.value.hostless == null) return
        lobbyJob = serverScope.launch {
            while (isActive) {
                delay(1000)
                if (!hostlessTick()) break
            }
        }
    }

    /**
     * A new wait gives itself its deadline and clears the ready taps of the one before. This also runs
     * when a tap arrives first, so a quick tap on a new screen is never wiped by the next tick.
     */
    @Synchronized private fun beginPhaseIfNew(): Boolean {
        val current = _gameSession.value
        val key = current.phaseKey()
        if (current.phaseId == key) return false
        val next = current.copy(phaseId = key, phaseDeadlineMs = current.phaseTimeoutMs()?.let { clock() + it },
            readyTeamIds = if (current.state in READY_GATE_STATES) emptyList() else current.readyTeamIds)
        _gameSession.value = if (current.state == GameState.REVEAL_ANSWER) openReview(next) else next
        return true
    }

    /** One step of a hostless game; false once the game is over and there is nothing left to watch. */
    @Synchronized private fun hostlessTick(): Boolean {
        val current = _gameSession.value
        if (current.hostless == null || current.state == GameState.GAME_ENDED) return false
        if (current.state == GameState.LOBBY) { hostlessLobbyTick(); return true }
        if (current.paused) return true
        // Teams that are back are no longer away.
        val stillAway = current.awaySince.filterKeys { id -> current.teams.any { it.id == id && !it.isConnected } }
        if (stillAway.size != current.awaySince.size) { _gameSession.value = current.copy(awaySince = stillAway); return true }
        if (beginPhaseIfNew()) { broadcastState(); return true }
        when (current.driverStep(clock())) {
            DriverStep.WAIT -> {}
            DriverStep.CLOSE_VOTE -> closeSubjectVote()
            DriverStep.OFFER_WAGER -> offerCategoryWager()
            DriverStep.START_QUESTION -> handleHostNextQuestion(GameEvent.HostNextQuestion())
            DriverStep.NEXT -> hostlessAdvance()
            DriverStep.GRADE_WRITTEN -> hostlessGradeWritten()
            DriverStep.RESOLVE_CONTESTS -> resolveContests()
        }
        return true
    }

    /** The team that buzzed types its answer; a clear match is correct, everything else is refused for now. */
    @Synchronized private fun handleSubmitBuzzAnswer(event: GameEvent.SubmitBuzzAnswer) {
        val session = _gameSession.value
        val question = session.currentQuestion ?: return
        if (session.hostless == null || session.state != GameState.QUESTION_ACTIVE || question.id != event.questionId ||
            session.answerTimerTeamId != event.teamId) return
        val text = event.text.trim().take(240)
        if (text.isBlank()) return
        val buzz = session.submissions[event.teamId]
            ?.takeIf { it.isLocked && it.questionId == question.id && it.isCorrect != false && it.isBuzz() } ?: return
        _gameSession.value = session.copy(submissions = session.submissions + (event.teamId to buzz.copy(typedText = text)))
        judgeTextBuzz(GameEvent.HostJudgeTextBuzz(event.teamId, AnswerGrading.match(question, text) == AnswerMatch.CLEAR_MATCH))
    }

    /** A team passes: it counts as having answered, so the question can end as soon as everyone has. */
    @Synchronized private fun handleDeclineAnswer(event: GameEvent.DeclineAnswer) {
        val session = _gameSession.value
        val question = session.currentQuestion ?: return
        if (session.hostless == null || session.state != GameState.QUESTION_ACTIVE || session.questionReading ||
            question.id != event.questionId || session.teams.none { it.id == event.teamId } ||
            session.submissions[event.teamId]?.isLocked == true) return
        val written = session.currentCategoryAnswerMode == CategoryAnswerMode.WRITTEN
        if (!written && (question.isOralBuzzerQuestion() || session.currentCategoryAnswerMode == CategoryAnswerMode.BUZZER)) return
        val declined = AnswerSubmission(event.teamId, question.id, AnswerValue.TextSelection(""), true, clock(),
            session.currentFlipNumber, session.elapsedSecondsInFlip, declined = true)
        val updated = session.copy(submissions = session.submissions + (event.teamId to declined))
        _gameSession.value = updated
        val connected = updated.teams.filter { it.isConnected }
        val allIn = connected.isNotEmpty() && connected.all { updated.submissions[it.id]?.isLocked == true }
        when {
            !allIn -> broadcastState()
            written -> beginWrittenReview()
            else -> { stopTimer(); evaluateQuestionScoresAndReveal() }
        }
    }

    /** Written answers are graded by comparison with the accepted answers; near misses are refused for now. */
    private fun hostlessGradeWritten() {
        repeat(64) {
            val session = _gameSession.value
            val question = session.currentQuestion ?: return
            if (session.state != GameState.ANSWER_REVIEW) return
            val pending = session.pendingWrittenAnswers().firstOrNull() ?: return
            val text = (pending.answer as? AnswerValue.TextSelection)?.text.orEmpty()
            val correct = !pending.declined && AnswerGrading.match(question, text) == AnswerMatch.CLEAR_MATCH
            handleWrittenJudgement(GameEvent.HostJudgeWrittenAnswer(pending.teamId, question.id, correct))
            handleContinueWrittenReview(GameEvent.HostContinueWrittenReview(question.id))
        }
    }

    /**
     * Team mode: a player who quits while teammates remain leaves alone; the team keeps playing without them.
     * Returns false when the whole team should quit instead (classic mode, or the last player).
     */
    private suspend fun handleSinglePlayerLeaves(session: WebSocketSession, teamId: String): Boolean {
        val current = _gameSession.value
        if (current.hostless == null || !current.teamMode || teamId in current.quitTeamIds) return false
        val playerId = clientPlayerIds[session] ?: return false
        if (current.players.count { it.teamId == teamId } < 2) return false
        var updated = current.afterPlayerConnectionChanged(playerId, false)
        updated = updated.copy(players = updated.players.filter { it.id != playerId }).resolveSpecialStances()
        // The teammates who stay may all be away already: the game then waits for the team as it does for any dropped team.
        if (teamId !in updated.awaySince && updated.teams.any { it.id == teamId && !it.isConnected }) {
            updated = updated.copy(awaySince = updated.awaySince + (teamId to clock()))
        }
        clientSessions.remove(session); clientPlayerIds.remove(session)
        _gameSession.value = updated
        sendToSession(session, GameEvent.JoinResponse(false, "Vous avez quitté la partie."))
        broadcastState()
        return true
    }

    @Synchronized private fun handleQuitGame(event: GameEvent.QuitGame) {
        val session = _gameSession.value
        if (session.hostless == null || session.teams.none { it.id == event.teamId } || event.teamId in session.quitTeamIds) return
        if (session.state == GameState.LOBBY) {
            // Before the game starts a team that leaves simply frees its slot.
            _gameSession.value = session.copy(teams = session.teams.filter { it.id != event.teamId }, readyTeamIds = session.readyTeamIds - event.teamId,
                players = session.players.filter { it.teamId != event.teamId })
            broadcastState()
            return
        }
        var left = session.copy(
            quitTeamIds = session.quitTeamIds + event.teamId,
            teams = session.teams.map { if (it.id == event.teamId) it.copy(isConnected = false) else it },
            readyTeamIds = session.readyTeamIds - event.teamId)
        // The team that paused cannot hold the game up by leaving.
        if (left.pausedByTeamId == event.teamId) { left = left.resumed(clock()); isTimerPaused = false }
        val remaining = left.teams.count { it.id !in left.quitTeamIds }
        if (remaining < (left.hostless?.minTeams ?: HostlessSetup.MIN_TEAMS) && left.state != GameState.LOBBY) {
            stopTimer(); stopAnswerTimer()
            left = left.copy(state = GameState.GAME_ENDED)
        }
        _gameSession.value = left
        broadcastState()
    }

    @Synchronized private fun handlePauseGame(event: GameEvent.PauseGame) {
        val session = _gameSession.value
        if (!session.canPause(event.teamId)) return
        isTimerPaused = true
        _gameSession.value = session.pausedBy(event.teamId, clock())
        broadcastState()
    }

    @Synchronized private fun handleResumeGame(event: GameEvent.ResumeGame) {
        val session = _gameSession.value
        if (!session.paused) return
        val next = session.resumeRequestedBy(event.teamId, clock())
        if (!next.paused) isTimerPaused = false
        _gameSession.value = next
        broadcastState()
    }

    /** The reveal opens the contest window, and sends every near miss straight to a vote. */
    private fun openReview(session: GameSession): GameSession {
        val now = clock()
        // Only typed answers can be contested, so only they keep the reveal waiting for a dispute.
        val typed = session.teams.any { session.typedAnswer(it.id) != null }
        var result = session.copy(contestWindowEndsMs = if (typed) now + HostlessTiming.CONTEST_WINDOW_MS else null)
        val question = result.currentQuestion ?: return result
        for (team in result.teams) {
            val text = result.typedAnswer(team.id) ?: continue
            if (result.submissions[team.id]?.isCorrect == false && AnswerGrading.match(question, text) == AnswerMatch.NEAR_MISS)
                result = result.openContest(UUID.randomUUID().toString(), ContestKind.NEAR_MISS, null, team.id, now)
        }
        return result
    }

    @Synchronized private fun handleContestAnswer(event: GameEvent.ContestAnswer) {
        val session = _gameSession.value
        if (session.currentQuestion?.id != event.questionId || !session.canContest(event.teamId, event.targetTeamId, clock())) return
        _gameSession.value = session.openContest(UUID.randomUUID().toString(), ContestKind.CONTEST, event.teamId, event.targetTeamId, clock())
        broadcastState()
    }

    /** Where the players' opinions of questions are kept; read by the host to review the bank. */
    internal var feedbackLog: FeedbackLog? = importedPackagesDirectory?.parentFile?.let { FeedbackLog(File(it, "feedback-log.jsonl")) }
    private val feedbackCounts = ConcurrentHashMap<String, Int>()

    fun feedbackLogText(): String = feedbackLog?.readText().orEmpty()

    @Synchronized private fun handleSubmitFeedback(playerId: String, event: GameEvent.SubmitFeedback) {
        val log = feedbackLog ?: return
        val entry = _gameSession.value.feedbackEntry(event.teamId, playerId, event.questionId, event.tag, event.on, event.text, clock()) ?: return
        val key = playerId + "|" + event.questionId
        val count = feedbackCounts.merge(key, 1, Int::plus) ?: 1
        if (count > FeedbackTags.MAX_PER_PLAYER_QUESTION) return
        log.append(json.encodeToString(FeedbackLogEntry.serializer(), entry))
    }

    @Synchronized private fun handleCastContestVote(event: GameEvent.CastContestVote) {
        val voted = _gameSession.value.castContestVote(event.teamId, event.contestId, event.approve) ?: return
        _gameSession.value = voted
        broadcastState()
        hostlessTick()
    }

    /** Settles the disputes that are decided or out of time, then gives the teams a moment to read the result. */
    private fun resolveContests() {
        val before = _gameSession.value
        val after = before.resolveDueContests(clock())
        val pause = clock() + HostlessTiming.RESULT_PAUSE_MS
        _gameSession.value = after.copy(phaseDeadlineMs = maxOf(after.phaseDeadlineMs ?: 0L, pause))
        broadcastState()
        val logFile = importedPackagesDirectory?.parentFile?.let { File(it, "contest-log.jsonl") } ?: return
        val settled = after.contests.filter { c -> !c.open && before.contests.any { it.id == c.id && it.open } }
        runCatching {
            settled.mapNotNull { after.logEntryFor(it) }.forEach {
                logFile.appendText(json.encodeToString(ContestLogEntry.serializer(), it) + "\n")
            }
        }
    }

    /** After a question: the next one in the category, otherwise the next category (or the end of the game). */
    private fun hostlessAdvance() {
        if (showWagerResultsBeforeContinuing()) return
        val current = _gameSession.value
        val moreInCategory = current.currentCategory?.let { unplayedQuestionsInCategory(current, it).isNotEmpty() } == true
        if (moreInCategory && current.playedQuestionIds.size < current.totalRounds) handleHostNextQuestion(GameEvent.HostNextQuestion())
        else handleHostBeginCategorySelect()
    }

    /** Returns false once the lobby is over and there is nothing left to watch. */
    @Synchronized private fun hostlessLobbyTick(): Boolean {
        val current = _gameSession.value
        if (current.hostless == null || current.state != GameState.LOBBY) return false
        when (current.lobbyDecision(clock())) {
            LobbyDecision.WAIT -> {}
            LobbyDecision.EXTEND -> {
                _gameSession.value = current.copy(lobbyDeadlineMs = clock() + HostlessTiming.LOBBY_TIMEOUT_MS)
                broadcastState()
            }
            LobbyDecision.START -> { startHostlessGame(); return false }
        }
        return true
    }

    /** Closes the lobby (dropping empty slots) and moves on to the first category, as the host would. */
    @Synchronized private fun startHostlessGame() {
        val current = _gameSession.value
        val setup = current.hostless ?: return
        _gameSession.value = current.copy(
            hostless = setup.copy(teamSlots = current.teams.size),
            lobbyDeadlineMs = null, readyTeamIds = emptyList())
        if (current.subjectVoting != null) {
            _gameSession.value = _gameSession.value.copy(state = GameState.SUBJECT_VOTING)
            broadcastState()
        } else handleHostBeginCategorySelect()
    }

    @Synchronized private fun handleSetLobbyReady(event: GameEvent.SetLobbyReady) {
        val first = _gameSession.value
        if (first.hostless == null || first.state != GameState.LOBBY && first.state !in READY_GATE_STATES ||
            first.teams.none { it.id == event.teamId }) return
        if (first.state in READY_GATE_STATES) beginPhaseIfNew()
        val current = _gameSession.value
        val ready = if (event.ready) (current.readyTeamIds + event.teamId).distinct() else current.readyTeamIds - event.teamId
        _gameSession.value = current.copy(readyTeamIds = ready)
        broadcastState()
        hostlessTick()
    }

    @Synchronized private fun handleSubjectVote(event: GameEvent.SubmitSubjectVote) {
        val current=_gameSession.value
        val vote=current.subjectVoting ?: return
        if(current.state!=GameState.SUBJECT_VOTING || vote.hostTieBreak || vote.completed || event.round!=vote.round) return
        if(current.teams.none { it.id==event.teamId && it.isConnected }) return
        if(event.subjects.isEmpty() || event.subjects.size>vote.remainingSlots || event.subjects.distinct().size!=event.subjects.size ||
            event.subjects.any { it !in vote.candidates }) return
        _gameSession.value=current.copy(subjectVoting=vote.copy(ballots=vote.ballots + (event.teamId to event.subjects)))
        broadcastState()
    }

    @Synchronized private fun closeSubjectVote() {
        val current=_gameSession.value
        val vote=current.subjectVoting ?: return
        if(current.state!=GameState.SUBJECT_VOTING || vote.hostTieBreak || vote.completed) return
        val next=vote.closeSingleRound()
        _gameSession.value=current.copy(subjectVoting=next)
        if(next.completed) finishSubjectVote(next) else broadcastState()
    }

    @Synchronized private fun breakSubjectTie(event: GameEvent.HostBreakSubjectTie) {
        val current=_gameSession.value
        val vote=current.subjectVoting ?: return
        if(current.state!=GameState.SUBJECT_VOTING || !vote.hostTieBreak || event.subjects.size!=vote.remainingSlots ||
            event.subjects.distinct().size!=event.subjects.size || event.subjects.any { it !in vote.candidates }) return
        finishSubjectVote(vote.copy(selected=vote.selected+event.subjects,completed=true,hostTieBreak=false))
    }

    private fun finishSubjectVote(vote: SubjectVoting) {
        val reviewFile=importedPackagesDirectory?.parentFile?.let { File(it,"host-review.json") }
        val difficulties=reviewFile?.let { HostReviewStore(it).read().reviews.mapValues { entry -> entry.value.difficulty } }.orEmpty()
        // Test only: any game (hosted, hostless or solo) plays from the generated pool when kb-pool-test.json sits in the app's files folder; otherwise the classic bank.
        val pool=com.example.triviaparty.data.KbPoolSource.loadFrom(importedPackagesDirectory?.parentFile)
        val plan=QuestionBankRepository.generatePackages(vote.selected,vote.settings.setsPerCategory,questionsPerGeneratedPackage,
            difficultyForQuestionId={ difficulties[it] ?: pool?.difficulties?.get(it) },playCountForQuestionId={ playHistory.count(it) },
            source=pool?.files, entitiesForQuestionId={ pool?.entities?.get(it).orEmpty() }, hubEntities=pool?.hubs.orEmpty())
        val categories=balancedCategoryOrder(plan.categories,::categoryProfileFor)
        val categoryRules=plan.packages.associate { generated ->
            val source=votePackages.firstOrNull { it.browseGroup()==generated.subject }
            generated.category to CategoryGameRules(source?.timingConfig ?: HourglassConfig(),source?.answerTimeSeconds ?: 10)
        }
        _gameSession.value=_gameSession.value.copy(state=GameState.LOBBY,subjectVoting=vote,
            masterCategories=categories,availableCategories=categories,totalRounds=plan.totalQuestions,categoryRules=categoryRules)
        if (specialRoundsOn) _gameSession.value = withSpecialRound(_gameSession.value, pool)
        broadcastState()
        // Without a host nobody presses "begin": the first category comes straight after the vote.
        if(_gameSession.value.hostless!=null) handleHostBeginCategorySelect()
    }

    /** Whether this game was set up with a Ronde hématophage (kept for the subject-vote path, which plans later). */
    private var specialRoundsOn = false

    /**
     * Adds the special round: three questions as an extra package, somewhere after the first and before the last.
     * A game gets the Ronde hématophage or, with at least three teams, possibly the Ronde Délégation.
     */
    private fun withSpecialRound(session: GameSession, pool: com.example.triviaparty.data.KbPool?): GameSession {
        val position = specialRoundPosition(session.masterCategories.size) ?: return session
        val sources = pool?.files?.flatMap { it.questions } ?: QuestionBankRepository.allClassicQuestions()
        val fileOf = pool?.files?.flatMap { f -> f.questions.map { it.id to f.category } }?.toMap().orEmpty()
        val groupOf: (Question) -> String = { fileOf[it.id] ?: it.category }
        val inGame = session.masterCategories.flatMap { QuestionBankRepository.getQuestionsForCategory(it) }.map { it.id }.toSet()
        val excluded = inGame + session.playedQuestionIds
        val kinds = listOfNotNull(SpecialKind.HEMATOPHAGE,
            SpecialKind.DELEGATION.takeIf { session.teams.count { it.id !in session.quitTeamIds } >= DelegationRules.MIN_TEAMS })
        // A kind the pool cannot supply is dropped from the draw.
        val picks = kinds.shuffled().firstNotNullOfOrNull { kind ->
            val questions = if (kind == SpecialKind.DELEGATION) pickDelegationQuestions(sources, excluded, groupOf = groupOf)
                .ifEmpty { pickDelegationQuestions(QuestionBankRepository.allClassicQuestions(), excluded) }
            else pickSpecialQuestions(sources, excluded, groupOf = groupOf)
                .ifEmpty { pickSpecialQuestions(QuestionBankRepository.allClassicQuestions(), excluded) }
            questions.takeIf { it.isNotEmpty() }?.let { kind to it }
        } ?: return session
        val (kind, questions) = picks
        val delegation = kind == SpecialKind.DELEGATION
        val name = if (delegation) DelegationRules.NAME else SpecialRoundRules.NAME
        QuestionBankRepository.setSpecialPackage(CategoryQuestionFile(category = name,
            answerMode = if (delegation) CategoryAnswerMode.BUZZER else CategoryAnswerMode.SIMULTANEOUS,
            questionTypes = listOf(if (delegation) "Choix multiples" else "Vrai ou faux"),
            questions = questions.map { it.withCategory(name) }, subject = name))
        val order = session.masterCategories.toMutableList().apply { add(position, name) }
        return session.copy(masterCategories = order, availableCategories = order,
            totalRounds = session.totalRounds + questions.size,
            categoryRules = session.categoryRules + (name to CategoryGameRules(HourglassConfig(), if (delegation) DelegationRules.ANSWER_SECONDS else 10)),
            specialRound = SpecialRound(name, questionIds = questions.map { it.id }, kind = kind))
    }

    /** The first team to buzz takes the floor; the answering team then picks an option on its phone. */
    private fun handleDelegationLock(socket: WebSocketSession, event: GameEvent.LockAnswer) {
        val current = _gameSession.value
        val question = current.currentQuestion ?: return
        val delegation = current.specialRound?.delegation
        if (delegation == null) {
            if ((event.answer as? AnswerValue.TextSelection)?.text != "BUZZ" || current.teams.none { it.id == event.teamId && it.isConnected }) return
            if (!current.mayAnswer(event.teamId) || !claimTeamAnswer(socket, event.teamId)) return
            val begun = _gameSession.value.beginDelegation(event.teamId)
            if (begun == _gameSession.value) return
            val buzz = AnswerSubmission(event.teamId, question.id, AnswerValue.TextSelection("BUZZ"), true,
                System.currentTimeMillis(), begun.currentFlipNumber, begun.elapsedSecondsInFlip)
            _gameSession.value = begun.copy(submissions = begun.submissions + (event.teamId to buzz), buzzerSoundId = begun.buzzerSoundId + 1)
            broadcastBuzzerCue(_gameSession.value)
            startDelegationClock(event.teamId, DelegationRules.CHOOSE_SECONDS, DelegationPhase.CHOOSING)
            return
        }
        val choice = event.answer as? AnswerValue.MultipleChoiceSelection ?: return
        if (delegation.phase != DelegationPhase.ANSWERING || delegation.correct != null || event.teamId != delegation.answererId) return
        if (!claimTeamAnswer(socket, event.teamId)) return
        val answered = AnswerSubmission(event.teamId, question.id, choice, true, System.currentTimeMillis(),
            current.currentFlipNumber, current.elapsedSecondsInFlip)
        _gameSession.value = _gameSession.value.copy(submissions = _gameSession.value.submissions + (event.teamId to answered))
        finishDelegation(evaluateAnswer(question, choice))
    }

    /** Same event for tests and direct calls: it stands in for the team's own connection. */
    @Synchronized private fun handleChooseDelegate(event: GameEvent.ChooseDelegate) {
        val socket = clientSessions.keys.find { clientSessions[it] == event.teamId }
            ?: DummyWebSocketSession.also { clientSessions[it] = event.teamId; clientPlayerIds[it] = event.teamId }
        handleChooseDelegate(socket, event)
    }

    @Synchronized private fun handleChooseDelegate(socket: WebSocketSession, event: GameEvent.ChooseDelegate) {
        val current = _gameSession.value
        val delegation = current.specialRound?.takeIf { current.inDelegationRound }?.delegation ?: return
        if (current.state != GameState.QUESTION_ACTIVE || delegation.phase != DelegationPhase.CHOOSING || delegation.buzzerId != event.teamId) return
        if (!claimTeamAnswer(socket, event.teamId)) return
        val next = _gameSession.value.chooseDelegate(event.teamId, event.delegateId)
        if (next == _gameSession.value) return
        _gameSession.value = next
        val answering = next.specialRound?.delegation ?: return
        startDelegationClock(answering.answererId, DelegationRules.ANSWER_SECONDS, DelegationPhase.ANSWERING)
    }

    /** The answer is in (or time ran out): score the question and show the answer. */
    private fun finishDelegation(correct: Boolean) {
        var next = _gameSession.value.recordDelegationAnswer(correct)
        val delegation = next.specialRound?.delegation
        // The buzzer's own tile follows the verdict even when its delegate answered.
        if (delegation != null) next.submissions[delegation.buzzerId]?.let { buzz ->
            if (buzz.isBuzz()) next = next.copy(submissions = next.submissions + (delegation.buzzerId to buzz.copy(isCorrect = correct)))
        }
        _gameSession.value = next
        evaluateQuestionScoresAndReveal()
    }

    /** Counts down the time of the team on the floor; when it ends the buzzer answers itself or the answer is wrong. */
    private fun startDelegationClock(teamId: String, seconds: Int, phase: DelegationPhase) {
        stopAnswerTimer()
        _gameSession.value = _gameSession.value.copy(answerTimerTeamId = teamId, answerTimerRemainingSeconds = seconds, answerTimerRunning = true)
        broadcastState()
        val questionId = _gameSession.value.currentQuestion?.id
        answerTimerJob = serverScope.launch {
            repeat(seconds) {
                delay(1000)
                synchronized(this@GameServer) {
                    val current = _gameSession.value
                    val delegation = current.specialRound?.delegation
                    if (current.state != GameState.QUESTION_ACTIVE || current.currentQuestion?.id != questionId ||
                        delegation == null || delegation.phase != phase || !current.answerTimerRunning) return@launch
                    val remaining = (current.answerTimerRemainingSeconds ?: return@launch) - 1
                    if (remaining > 0) {
                        _gameSession.value = current.copy(answerTimerRemainingSeconds = remaining)
                        broadcastState()
                    } else {
                        if (phase == DelegationPhase.CHOOSING) {
                            val alone = current.chooseDelegate(delegation.buzzerId, null)
                            _gameSession.value = alone
                            startDelegationClock(delegation.buzzerId, DelegationRules.ANSWER_SECONDS, DelegationPhase.ANSWERING)
                        } else finishDelegation(false)
                        return@launch
                    }
                }
            }
        }
    }

    @Synchronized private fun handleSpecialVolunteer(event: GameEvent.SpecialVolunteer, playerId: String? = null) {
        val current = _gameSession.value
        val stance = if (event.volunteering) true else if (event.declining) false else null
        val updated = current.answerSpecialRound(event.teamId, playerId, stance)
        if (updated == current) return
        _gameSession.value = updated
        broadcastState()
        hostlessTick()
    }

    private fun unplayedQuestionsInCategory(session: GameSession, category: String): List<Question> {
        // The special round needs at least two teams still in the game.
        if (session.specialRound?.let { it.category == category && session.teams.count { team -> team.id !in session.quitTeamIds } < it.minTeams } == true) return emptyList()
        val categoryQuestions = QuestionBankRepository.getQuestionsForCategory(category)
        val alreadyPlayed = categoryQuestions.count { it.id in session.playedQuestionIds }
        val slotsRemaining = session.categoryQuestionLimit?.minus(alreadyPlayed)?.coerceAtLeast(0) ?: Int.MAX_VALUE
        // Fixed order meant every game replayed the same first questions of a category. Shuffle per
        // game (stable within it) and prefer the questions played least in earlier games.
        val unplayed = categoryQuestions.filterNot { it.id in session.playedQuestionIds }
        if (!rotateQuestions) return unplayed.take(slotsRemaining)
        val seed = session.roomId.hashCode().toLong() * 31 + category.hashCode()
        return com.example.triviaparty.data.orderForPlay(unplayed, seed) { playHistory.count(it.id) }
            .take(slotsRemaining)
    }

    @Synchronized private fun handleHostSkipCategory(event: GameEvent.HostSkipCategory) {
        val current=_gameSession.value
        if(current.currentCategory!=event.category || current.state !in setOf(GameState.CATEGORY_INTRO,GameState.WAGER_OPEN,GameState.QUESTION_ACTIVE,GameState.ANSWER_REVIEW,GameState.REVEAL_ANSWER,GameState.ROUND_SUMMARY,GameState.WAGER_RESULTS)) return
        stopTimer();stopAnswerTimer();isTimerPaused=false
        val remaining=unplayedQuestionsInCategory(current,event.category).size
        _gameSession.value=current.copy(state=GameState.CATEGORY_SELECT,currentCategory=null,currentQuestion=null,
            retiredCategories=(current.retiredCategories+event.category).distinct(),totalRounds=(current.totalRounds-remaining).coerceAtLeast(current.playedQuestionIds.size),
            submissions=emptyMap(),answeringPlayerIds=emptyMap(),validatedWrittenTeamId=null,questionReading=false,readyTeamIds=emptyList(),timerPaused=false,
            answerTimerTeamId=null,answerTimerRemainingSeconds=null,answerTimerRunning=false,textBuzzedTeamIds=emptyList(),buzzQueue=emptyList(),
            categoryWagerQuestionId=null,categoryWagers=emptyMap(),categoryWagerProposals=emptyMap(),categoryWagerLimits=emptyMap(),categoryWagerResults=emptyList(),categoryWagerSettled=false,categoryWagerResultsShown=false)
        handleHostBeginCategorySelect()
    }

    @Synchronized private fun handleHostBeginCategorySelect() {
        if(_gameSession.value.subjectVoting?.completed==false) return
        val session = _gameSession.value
        if (showWagerResultsBeforeContinuing()) return
        if (session.state !in setOf(GameState.LOBBY, GameState.REVEAL_ANSWER,
                GameState.ROUND_SUMMARY, GameState.CATEGORY_SELECT, GameState.WAGER_RESULTS)) return
        val next = session.masterCategories.asSequence()
            .filterNot { it in session.retiredCategories }
            .flatMap { unplayedQuestionsInCategory(session,it).asSequence() }
            .firstOrNull()
        if (next != null && session.playedQuestionIds.size < session.totalRounds) {
            introduceCategory(next, next.category)
        } else {
            _gameSession.value = session.copy(state = GameState.GAME_ENDED)
            broadcastState()
        }
    }

    private fun handleHostSelectCategory(socket: WebSocketSession, event: GameEvent.HostSelectCategory) {
        val currentSession = _gameSession.value
        if (currentSession.state != GameState.CATEGORY_SELECT) return
        val requestingTeamId = clientSessions[socket]
        val teamId = requestingTeamId
        val highestScore = currentSession.teams.maxOfOrNull { it.score } ?: return
        if (teamId != null && teamId != currentSession.pickerTeamId) return
        if (teamId != null && currentSession.teams.find { it.id == teamId }?.score != highestScore) return
        if (event.category !in currentSession.availableCategories) return

        val newlyRetired = currentSession.availableCategories.filter { it != event.category }
        val retiredQuestionCount = newlyRetired.sumOf { unplayedQuestionsInCategory(currentSession,it).size }

        if (currentSession.playedQuestionIds.size >= currentSession.totalRounds) {
            _gameSession.value = currentSession.copy(state = GameState.GAME_ENDED)
            broadcastState()
            return
        }

        val unplayedInCategory = unplayedQuestionsInCategory(currentSession,event.category)

        val question = unplayedInCategory.firstOrNull()

        if (question != null) {
            _gameSession.value = currentSession.copy(
                retiredCategories = (currentSession.retiredCategories + newlyRetired).distinct(),
                totalRounds = (currentSession.totalRounds - retiredQuestionCount).coerceAtLeast(currentSession.playedQuestionIds.size + 1)
            )
            introduceCategory(question, event.category)
        } else {
            _gameSession.value = currentSession.copy(state = GameState.GAME_ENDED)
            broadcastState()
        }
    }

    @Synchronized
    private fun handleHostNextQuestion(event: GameEvent.HostNextQuestion) {
        if(_gameSession.value.subjectVoting?.completed==false) return
        val currentSession = _gameSession.value
        if (showWagerResultsBeforeContinuing()) return

        if (currentSession.state in setOf(GameState.CATEGORY_INTRO, GameState.WAGER_OPEN)) {
            val question = currentSession.currentQuestion ?: return
            startQuestion(question, currentSession.currentCategory ?: question.category)
            return
        }

        if (currentSession.playedQuestionIds.size >= currentSession.totalRounds) {
            _gameSession.value = currentSession.copy(state = GameState.GAME_ENDED)
            broadcastState()
            return
        }

        val allowedCategories = if (currentSession.masterCategories.isNotEmpty()) currentSession.masterCategories else QuestionBankRepository.sampleCategories
        val nextInCurrentCategory = currentSession.currentCategory?.let { category ->
            unplayedQuestionsInCategory(currentSession,category).firstOrNull()
        }
        val nextQuestion = nextInCurrentCategory ?: allowedCategories.asSequence()
            .filterNot { it in currentSession.retiredCategories }
            .flatMap { unplayedQuestionsInCategory(currentSession,it).asSequence() }
            .firstOrNull()

        if (nextQuestion != null) {
            startQuestion(nextQuestion, nextQuestion.category)
        } else {
            _gameSession.value = currentSession.copy(state = GameState.GAME_ENDED)
            broadcastState()
        }
    }

    private fun startQuestion(question: Question, category: String) {
        stopTimer()
        stopAnswerTimer()
        val currentSession = _gameSession.value.let { if (it.inSpecialRound) it.fixSpecialParticipants().withoutDelegation() else it }
        val wagerApplies = currentSession.categoryWagerQuestionId == question.id && !currentSession.categoryWagerSettled
        val updatedPlayedIds = currentSession.playedQuestionIds + question.id
        if (question.id !in currentSession.playedQuestionIds) playHistory.record(question.id)
        val newRoundNumber = updatedPlayedIds.size

        val categoryRules = currentSession.categoryRules[category]
        val baseQuestion = question.withRandomVariant().withChronologyCards()
        val pictureOrText = if (baseQuestion is Question.GuessWho && !baseQuestion.imageUrl.isNullOrBlank()) {
            try {
                val mode = ImageRevealMode.valueOf(currentSession.sessionImageRevealMode)
                baseQuestion.copy(imageRevealMode = mode)
            } catch (_: Exception) { baseQuestion }
        } else baseQuestion
        // A text-clue question has at most four clues: the reward falls by 5 with each one.
        val activeQuestion = if (pictureOrText is Question.GuessWho && pictureOrText.imageRevealMode == ImageRevealMode.NONE &&
            pictureOrText.clues.size > Scoring.MAX_CLUES) pictureOrText.copy(clues = pictureOrText.clues.take(Scoring.MAX_CLUES)) else pictureOrText
        val reading = activeQuestion.isChronologyQuestion()
        val categoryAnswerMode = when {
            activeQuestion is Question.GuessWho && activeQuestion.imageRevealMode != ImageRevealMode.NONE -> CategoryAnswerMode.BUZZER
            else -> QuestionBankRepository.getCategoryPackage(category)?.answerMode ?: currentSession.currentCategoryAnswerMode
        }
        // Every question lines up with a soundtrack: a text clue is 14 s of music (4.125 s of Anitra then the
        // 9.874 s cat theme) plus a short answering gap; anything else runs the 32 s Anitra track.
        val effectiveConfig = when {
            activeQuestion is Question.GuessWho && activeQuestion.imageRevealMode != ImageRevealMode.NONE ->
                HourglassConfig(secondsPerFlip = Scoring.QUESTION_SECONDS, maxFlips = 0)
            activeQuestion is Question.GuessWho ->
                HourglassConfig(secondsPerFlip = Scoring.CLUE_SECONDS, maxFlips = activeQuestion.clues.size - 1)
            else -> HourglassConfig(secondsPerFlip = Scoring.QUESTION_SECONDS, maxFlips = 0)
        }
        isTimerPaused = false

        _gameSession.value = currentSession.copy(
            state = GameState.QUESTION_ACTIVE,
            timingConfig = effectiveConfig,
            answerTimeSeconds = categoryRules?.answerTimeSeconds ?: currentSession.answerTimeSeconds,
            currentCategory = category,
            currentCategoryAnswerMode = categoryAnswerMode,
            currentQuestion = activeQuestion,
            questionReading = reading,
            readyTeamIds = emptyList(),
            validatedWrittenTeamId = null,
            timerPaused = false,
            categoryWagerQuestionId = currentSession.categoryWagerQuestionId.takeIf { wagerApplies },
            categoryWagerLimits = if (wagerApplies) currentSession.categoryWagerLimits else emptyMap(),
            categoryWagers = if (wagerApplies) currentSession.categoryWagers else emptyMap(),
            categoryWagerProposals=emptyMap(),
            categoryWagerResults = emptyList(),
            categoryWagerSettled = false,
            categoryWagerResultsShown = false,
            potClaim = null,
            contests = emptyList(), contestWindowEndsMs = null, voteBanners = emptyMap(), wagerForfeitTeamIds = emptyList(), answerLog = emptyList(),
            currentFlipNumber = 0,
            elapsedSecondsInFlip = 0,
            submissions = emptyMap(),
            answeringPlayerIds=emptyMap(),
            textBuzzedTeamIds = emptyList(), buzzQueue = emptyList(),
            answerTimerTeamId = null,
            answerTimerRemainingSeconds = null,
            answerTimerRunning = false,
            playedQuestionIds = updatedPlayedIds,
            roundNumber = newRoundNumber
        )
        broadcastState()
        if (!reading) startTimer(effectiveConfig)
    }

    private fun startTimer(config: HourglassConfig) {
        timerJob?.cancel()
        isTimerPaused = false
        timerJob = serverScope.launch {
            while (isActive) {
                delay(1000)
                if (!advanceQuestionTimer(config)) break
            }
        }
    }

    @Synchronized
    private fun advanceQuestionTimer(config: HourglassConfig): Boolean {
        val session = _gameSession.value
        if (session.state != GameState.QUESTION_ACTIVE) return false
        if (session.questionReading || isTimerPaused || session.currentCategoryAnswerMode!=CategoryAnswerMode.WRITTEN && session.submissions.values.any {
                it.isLocked && it.isCorrect != false && it.isBuzz()
            }) return true
        var newElapsed = session.elapsedSecondsInFlip + 1
        var newFlip = session.currentFlipNumber
        if (newElapsed >= config.secondsPerFlip) {
            newElapsed = 0
            newFlip += 1
        }
        if(session.currentCategoryAnswerMode==CategoryAnswerMode.WRITTEN && (session.currentQuestion is Question.GuessWho && newFlip!=session.currentFlipNumber || newFlip>config.maxFlips)) {
            _gameSession.value=session.copy(elapsedSecondsInFlip=config.secondsPerFlip)
            beginWrittenReview()
            return false
        }
        if (newFlip > config.maxFlips) {
            _gameSession.value = session.copy(currentFlipNumber = config.maxFlips,
                elapsedSecondsInFlip = config.secondsPerFlip)
            evaluateQuestionScoresAndReveal()
            return false
        }
        val nextClue = session.currentQuestion is Question.GuessWho && newFlip != session.currentFlipNumber
        val retainedSubmissions=if(nextClue)session.submissions.filterValues { it.isCorrect != false }else session.submissions
        _gameSession.value = session.copy(currentFlipNumber = newFlip, elapsedSecondsInFlip = newElapsed,
            speedUpMusicForClueTransition=false,
            questionReading = false,
            readyTeamIds = if(nextClue) emptyList() else session.readyTeamIds,
            submissions = retainedSubmissions,
            answeringPlayerIds=if(nextClue)session.answeringPlayerIds.filterKeys { it in retainedSubmissions.keys }else session.answeringPlayerIds,
            textBuzzedTeamIds = if (nextClue) emptyList() else session.textBuzzedTeamIds,
            buzzQueue = if (nextClue) emptyList() else session.buzzQueue)
        broadcastState()
        return true
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    @Synchronized
    private fun handleHostStartQuestionTimer() {
        val current = _gameSession.value
        if(current.state!=GameState.QUESTION_ACTIVE || !current.questionReading) return
        _gameSession.value=current.copy(questionReading=false,timerPaused=false)
        startTimer(current.timingConfig)
        broadcastState()
    }

    @Synchronized
    private fun handleHostAdvanceClue() {
        val current=_gameSession.value
        val question=current.currentQuestion as? Question.GuessWho ?: return
        if(current.state!=GameState.QUESTION_ACTIVE || current.questionReading || current.timerPaused ||
            current.answerTimerRunning || current.currentFlipNumber>=current.timingConfig.maxFlips) return
        val next=current.currentFlipNumber+1
        if(current.currentCategoryAnswerMode==CategoryAnswerMode.WRITTEN) {
            // Written answers are reviewed at each clue boundary; keep that behavior intact.
            _gameSession.value=current.copy(elapsedSecondsInFlip=current.timingConfig.secondsPerFlip)
            beginWrittenReview()
            return
        }
        val retainedSubmissions=current.submissions.filterValues { it.isCorrect!=false }
        _gameSession.value=current.copy(currentFlipNumber=next,elapsedSecondsInFlip=0,questionReading=false,
            readyTeamIds=emptyList(),submissions=retainedSubmissions,
            answeringPlayerIds=current.answeringPlayerIds.filterKeys { it in retainedSubmissions.keys },
            textBuzzedTeamIds=emptyList(),buzzQueue=emptyList(),speedUpMusicForClueTransition=true)
        broadcastState()
    }

    @Synchronized
    private fun handlePlayerReady(event: GameEvent.PlayerReady) {
        val current=_gameSession.value
        if(current.state!=GameState.QUESTION_ACTIVE || !current.questionReading || current.currentQuestion?.isChronologyQuestion()!=true ||
            current.currentQuestion.id!=event.questionId || current.currentFlipNumber!=event.clueIndex ||
            current.teams.none { it.id==event.teamId && it.isConnected }) return
        _gameSession.value=current.copy(readyTeamIds=(current.readyTeamIds+event.teamId).distinct())
        broadcastState()
    }

    @Synchronized
    private fun beginWrittenReview() {
        val current=_gameSession.value
        if(current.state!=GameState.QUESTION_ACTIVE || current.currentCategoryAnswerMode!=CategoryAnswerMode.WRITTEN) return
        stopTimer();stopAnswerTimer()
        _gameSession.value=current.copy(state=GameState.ANSWER_REVIEW,questionReading=false,timerPaused=false,validatedWrittenTeamId=null)
        if(_gameSession.value.pendingWrittenAnswers().isEmpty()) finishWrittenReview() else broadcastState()
    }

    @Synchronized
    private fun handleWrittenJudgement(event: GameEvent.HostJudgeWrittenAnswer) {
        val current=_gameSession.value
        val question=current.currentQuestion ?: return
        if(current.state!=GameState.ANSWER_REVIEW || current.currentCategoryAnswerMode!=CategoryAnswerMode.WRITTEN || question.id!=event.questionId || current.validatedWrittenTeamId!=null) return
        val submission=current.pendingWrittenAnswers().firstOrNull { it.teamId==event.teamId } ?: return
        // A refused written answer costs nothing, except for "Qui suis-je ?", which charges the buzzer penalty
        // into the pot like an oral one. A pass costs nothing. The pot is shared once the whole review is done.
        val penalty=if(!event.correct && !submission.declined) question.refusedAnswerPenalty(written=true) else 0
        val reward=if(event.correct) question.reward(submission.flipNumberWhenLocked,submission.elapsedSecondsInFlipWhenLocked) else -penalty
        _gameSession.value=current.withPenaltyInPot(penalty).copy(teams=current.teams.map { if(it.id==event.teamId) it.copy(score=it.score+reward) else it },
            wagerForfeitTeamIds=if(event.correct) current.wagerForfeitTeamIds else (current.wagerForfeitTeamIds+event.teamId).distinct(),
            submissions=current.submissions+(event.teamId to submission.copy(isCorrect=event.correct)),validatedWrittenTeamId=event.teamId,
            lastJudgement=LastJudgement(event.teamId,question.id,event.correct,reward,potDelta=penalty,written=true))
            .logAnswer(event.teamId,(submission.answer as? AnswerValue.TextSelection)?.text.takeUnless { submission.declined },event.correct)
        if(event.playSound) triggerAnswerSound(if(event.correct) "good" else "bad",true)
        broadcastState()
    }

    @Synchronized
    private fun handleContinueWrittenReview(event: GameEvent.HostContinueWrittenReview) {
        val current=_gameSession.value
        if(current.state!=GameState.ANSWER_REVIEW || current.currentQuestion?.id!=event.questionId || current.validatedWrittenTeamId==null) return
        _gameSession.value=current.copy(validatedWrittenTeamId=null)
        if(_gameSession.value.pendingWrittenAnswers().isEmpty()) finishWrittenReview() else broadcastState()
    }

    private fun finishWrittenReview() {
        val current=_gameSession.value
        val question=current.currentQuestion ?: return
        val correct=current.submissions.values.any { it.questionId==question.id && it.isCorrect==true }
        if(question is Question.GuessWho && !correct && current.currentFlipNumber<current.timingConfig.maxFlips) {
            _gameSession.value=current.copy(state=GameState.QUESTION_ACTIVE,currentFlipNumber=current.currentFlipNumber+1,
                elapsedSecondsInFlip=0,questionReading=false,readyTeamIds=emptyList(),submissions=emptyMap(),answeringPlayerIds=emptyMap(),textBuzzedTeamIds=emptyList(),buzzQueue=emptyList())
            startTimer(current.timingConfig)
        } else _gameSession.value=current.copy(state=GameState.REVEAL_ANSWER).let { it.claimPot(it.correctTeamIds()) }.settleCategoryWagers()
        broadcastState()
    }

    private fun stopAnswerTimer() {
        answerTimerJob?.cancel()
        answerTimerJob = null
        val session = _gameSession.value
        if (session.answerTimerRunning || session.answerTimerTeamId != null || session.answerTimerRemainingSeconds != null) {
            _gameSession.value = session.copy(
                answerTimerRunning = false,
                answerTimerTeamId = null,
                answerTimerRemainingSeconds = null
            )
        }
    }

    @Synchronized
    private fun startTextAnswerTimer() {
        val session = _gameSession.value
        val question = session.currentQuestion ?: return
        if (session.state != GameState.QUESTION_ACTIVE || session.answerTimerRunning) return
        // Typing takes longer than saying: a game without a host gives at least HostlessTiming.MIN_TYPED_ANSWER_SECONDS.
        val seconds = session.answerTimeSeconds.let { if (session.hostless != null && it > 0) maxOf(it, HostlessTiming.MIN_TYPED_ANSWER_SECONDS) else it }
        if (seconds <= 0) return
        val selected = session.submissions.values.firstOrNull {
            it.isLocked && it.questionId == question.id && it.isCorrect != false && it.isBuzz()
        } ?: return
        stopAnswerTimer()
        _gameSession.value = session.copy(
            answerTimerTeamId = selected.teamId,
            answerTimerRemainingSeconds = seconds,
            answerTimerRunning = true
        )
        broadcastState()
        answerTimerJob = serverScope.launch {
            repeat(seconds) {
                delay(1000)
                synchronized(this@GameServer) {
                    val current = _gameSession.value
                    if (current.state != GameState.QUESTION_ACTIVE || !current.answerTimerRunning ||
                        current.answerTimerTeamId != selected.teamId || current.currentQuestion?.id != question.id) return@launch
                    val remaining = (current.answerTimerRemainingSeconds ?: return@launch) - 1
                    if (remaining > 0) {
                        _gameSession.value = current.copy(answerTimerRemainingSeconds = remaining)
                        broadcastState()
                    } else {
                        val submission = current.submissions[selected.teamId]
                            ?.takeIf { it.isLocked && it.questionId == question.id && it.isCorrect != false && it.isBuzz() }
                            ?: return@launch
                        _gameSession.value = current.rejectOralAnswer(selected.teamId).withAnswerGrace().advanceBuzzQueue().let {
                            if (it.answerTimerTeamId == null) it.copy(answerTimerRemainingSeconds = 0) else it
                        }
                        startTextAnswerTimer()
                        broadcastState()
                        if (!_gameSession.value.answerTimerRunning && hasPointsTimerExpired(_gameSession.value)) evaluateQuestionScoresAndReveal()
                        return@launch
                    }
                }
            }
        }
    }

    /**
     * The points clock stands still while a team answers. If it was nearly out when that team failed, the
     * teams that have not tried yet still get a fair window instead of an instant end.
     */
    private val ANSWER_GRACE_SECONDS = 10

    private fun GameSession.withAnswerGrace(): GameSession {
        if (currentCategoryAnswerMode == CategoryAnswerMode.WRITTEN || currentQuestion is Question.GuessWho) return this
        val flipSeconds = timingConfig.secondsPerFlip
        if (flipSeconds <= 0) return this
        // Flips are numbered from 0, so the clock covers maxFlips + 1 stretches.
        val total = (timingConfig.maxFlips + 1) * flipSeconds
        val used = currentFlipNumber * flipSeconds + elapsedSecondsInFlip
        if (total - used >= ANSWER_GRACE_SECONDS) return this
        val target = (total - ANSWER_GRACE_SECONDS).coerceAtLeast(0)
        return copy(currentFlipNumber = (target / flipSeconds).coerceAtMost(timingConfig.maxFlips), elapsedSecondsInFlip = target % flipSeconds)
    }

    private fun hasPointsTimerExpired(session: GameSession): Boolean =
        session.currentFlipNumber >= session.timingConfig.maxFlips &&
            session.elapsedSecondsInFlip >= session.timingConfig.secondsPerFlip

    @Synchronized
    private fun evaluateQuestionScoresAndReveal() {
        val session = _gameSession.value
        if (session.state != GameState.QUESTION_ACTIVE) return
        val question = session.currentQuestion ?: return
        if(session.currentCategoryAnswerMode==CategoryAnswerMode.WRITTEN) { beginWrittenReview();return }
        stopAnswerTimer()

        val updatedSubmissions = session.submissions.mapValues { (_, sub) ->
            if (!sub.isLocked || sub.questionId != question.id) sub
            else if ((sub.answer as? AnswerValue.TextSelection)?.text == "BUZZ") sub.copy(isCorrect = sub.isCorrect ?: false)
            else sub.copy(isCorrect = evaluateAnswer(question, sub.answer))
        }
        val updatedTeams = if (session.inSpecialRound) session.teams else session.teams.map { team ->
            val sub = updatedSubmissions[team.id]
            if (sub != null && sub.isLocked && sub.questionId == question.id) {
                if (question.isOralBuzzerQuestion() || (sub.answer as? AnswerValue.TextSelection)?.text == "BUZZ") return@map team
                // Nobody loses points for a wrong choice or written answer; only a refused buzzer answer costs.
                if (evaluateAnswer(question, sub.answer)) team.copy(score = team.score + question.reward(sub.flipNumberWhenLocked, sub.elapsedSecondsInFlipWhenLocked))
                else team
            } else {
                team
            }
        }

        _gameSession.value = session.copy(
            state = GameState.REVEAL_ANSWER,
            teams = updatedTeams,
            submissions = updatedSubmissions,
            answerTimerTeamId = null,
            answerTimerRemainingSeconds = null,
            answerTimerRunning = false
        ).let { if (it.inDelegationRound) it.settleDelegationQuestion() else if (it.inSpecialRound) it.settleSpecialQuestion() else it.claimPot(it.correctTeamIds()).settleCategoryWagers() }
        broadcastState()
    }

    private fun evaluateAnswer(question: Question, answer: AnswerValue): Boolean {
        return when (question) {
            is Question.MultipleChoice -> {
                question.choiceVerdict(answer) == true
            }
            is Question.Ordering -> {
                val userOrder = (answer as? AnswerValue.OrderingSelection)?.orderedItemIds ?: emptyList()
                userOrder == question.correctOrderIds
            }
            is Question.TextAnswer -> {
                val userText = (answer as? AnswerValue.TextSelection)?.text?.trim()?.lowercase() ?: ""
                if (userText.isBlank()) false else {
                    question.acceptableAnswers.any { acc ->
                        val cleanAcc = acc.trim().lowercase()
                        userText == cleanAcc || (question.allowFuzzyMatch && (userText.contains(cleanAcc) || cleanAcc.contains(userText)))
                    }
                }
            }
            is Question.GuessWho -> false // Oral answer is judged by the host, never auto-scored.
            is Question.MapPin -> {
                val mapPin = answer as? AnswerValue.MapPinSelection ?: return false
                if (question.options.isNotEmpty()) {
                    return question.choiceVerdict(answer) == true
                }
                when (val target = question.target) {
                    is Question.MapTarget.CenterRadius -> {
                        val dist = hypot(mapPin.xRatio - target.xRatio, mapPin.yRatio - target.yRatio)
                        dist <= target.maxDistanceRatio
                    }
                    is Question.MapTarget.BoundingBox -> {
                        mapPin.xRatio in target.minXRatio..target.maxXRatio && mapPin.yRatio in target.minYRatio..target.maxYRatio
                    }
                    null -> false
                }
            }
            is Question.SpeedRace -> {
                question.choiceVerdict(answer) == true
            }
        }
    }

    private fun handleHostRevealAnswer() {
        val session = _gameSession.value
        if (session.state != GameState.QUESTION_ACTIVE) return
        if (session.currentCategoryAnswerMode!=CategoryAnswerMode.WRITTEN && session.currentQuestion?.isOralBuzzerQuestion() == true && session.submissions.values.any { it.isLocked && it.isCorrect != false && it.isBuzz() }) return
        if (session.questionReading || session.currentCategoryAnswerMode==CategoryAnswerMode.WRITTEN) return
        stopTimer()
        evaluateQuestionScoresAndReveal()
    }

    private fun introduceCategory(question: Question, category: String) {
        categoryHistory.record(category)
        stopTimer()
        stopAnswerTimer()
        val currentSession = _gameSession.value
        val categoryPackage = QuestionBankRepository.getCategoryPackage(category)
        val rules = currentSession.categoryRules[category]
        val answerSeconds = rules?.answerTimeSeconds ?: currentSession.answerTimeSeconds
        val remainingInCategory = unplayedQuestionsInCategory(currentSession,category).size
        val remainingInGame = (currentSession.totalRounds - currentSession.playedQuestionIds.size).coerceAtLeast(0)
        val questionCount = remainingInCategory.coerceAtMost(remainingInGame)
        _gameSession.value = currentSession.copy(
            state = GameState.CATEGORY_INTRO,
            contests = emptyList(), contestWindowEndsMs = null, voteBanners = emptyMap(), wagerForfeitTeamIds = emptyList(),
            categoryBuzzerSound = CategoryBuzzerSounds.choose(currentSession.categoryBuzzerSound),
            categoryWagerQuestionId = null,
            categoryWagerLimits = emptyMap(),
            categoryWagers = emptyMap(),
            categoryWagerProposals=emptyMap(),
            categoryWagerResults = emptyList(),
            categoryWagerSettled = false,
            categoryWagerResultsShown = false,
            timingConfig = rules?.timingConfig ?: currentSession.timingConfig,
            answerTimeSeconds = answerSeconds,
            currentCategory = category,
            currentCategoryAnswerMode = categoryPackage?.answerMode ?: CategoryAnswerMode.SIMULTANEOUS,
            currentCategoryAnswerTimeSeconds = answerSeconds,
            currentCategoryQuestionTypes = QuestionBankRepository.getQuestionsForCategory(category)
                .ifEmpty { listOf(question) }.map { it.publicFormatLabel(categoryPackage?.answerMode) }.distinct(),
            currentCategoryQuestionCount = questionCount,
            currentQuestion = question,
            currentFlipNumber = 0,
            elapsedSecondsInFlip = 0,
            submissions = emptyMap(),
            answeringPlayerIds=emptyMap(),
            textBuzzedTeamIds = emptyList(), buzzQueue = emptyList(),
            answerTimerTeamId = null,
            answerTimerRemainingSeconds = null,
            answerTimerRunning = false
        )
        broadcastState()
    }

    @Synchronized
    private fun offerCategoryWager() {
        val session = _gameSession.value
        if (session.state != GameState.CATEGORY_INTRO || session.inSpecialRound) return
        // Nobody has points yet in the very first category, so there is nothing to wager against.
        if (session.playedQuestionIds.isEmpty()) return
        val question = session.currentQuestion ?: return
        _gameSession.value = session.copy(state = GameState.WAGER_OPEN,
            categoryWagerQuestionId = question.id,
            categoryWagerLimits = session.teams.associate { it.id to categoryWagerLimit() },
            categoryWagers = emptyMap(),categoryWagerProposals=emptyMap())
        broadcastState()
    }

    private fun handleCategoryWager(event: GameEvent.SubmitCategoryWager) {
        runBlocking {
            val session = clientSessions.keys.find { clientSessions[it] == event.teamId } ?: DummyWebSocketSession
            clientSessions[session] = event.teamId
            clientPlayerIds[session] = event.teamId
            handleCategoryWager(session, event)
        }
    }

    private suspend fun handleCategoryWager(socket:WebSocketSession,event: GameEvent.SubmitCategoryWager) {
        val session = _gameSession.value
        if (session.state != GameState.WAGER_OPEN || event.questionId != session.categoryWagerQuestionId || event.teamId in session.categoryWagers) return
        if (session.categoryWagerLimits[event.teamId] == null || !Scoring.isValidStake(event.amount)) return
        if(!session.teamMode) {
            _gameSession.value = session.copy(categoryWagers = session.categoryWagers + (event.teamId to event.amount))
            broadcastState();return
        }
        val playerId=clientPlayerIds[socket] ?: return
        if(session.categoryWagerProposals[event.teamId]?.status==CategoryWagerStatus.PENDING)return
        val eligible=session.players.filter { it.teamId==event.teamId && it.isConnected && it.id!=playerId }.map { it.id }
        val proposal=CategoryWagerProposal(UUID.randomUUID().toString(),event.amount,playerId,eligible)
        // Alone in the team: nobody to ask, the stake stands.
        _gameSession.value=if(eligible.isEmpty())session.resolveWagerProposal(event.teamId,proposal)
            else session.copy(categoryWagerProposals=session.categoryWagerProposals+(event.teamId to proposal))
        broadcastState()
    }

    @Synchronized
    private fun handleVoteCategoryWager(socket:WebSocketSession,event:GameEvent.VoteCategoryWager) {
        val session=_gameSession.value
        if(!session.teamMode || session.state!=GameState.WAGER_OPEN || event.questionId!=session.categoryWagerQuestionId ||
            event.teamId in session.categoryWagers)return
        val playerId=clientPlayerIds[socket] ?: return
        val proposal=session.categoryWagerProposals[event.teamId] ?: return
        if(proposal.id!=event.proposalId || proposal.status!=CategoryWagerStatus.PENDING || playerId !in proposal.eligiblePlayerIds ||
            playerId in proposal.approvedPlayerIds || playerId in proposal.rejectedPlayerIds)return
        val updated=if(event.approve)proposal.copy(approvedPlayerIds=proposal.approvedPlayerIds+playerId)
            else proposal.copy(rejectedPlayerIds=proposal.rejectedPlayerIds+playerId)
        _gameSession.value=session.resolveWagerProposal(event.teamId,updated)
        broadcastState()
    }

    private fun showWagerResultsBeforeContinuing(): Boolean {
        val session = _gameSession.value
        if (session.state !in setOf(GameState.REVEAL_ANSWER, GameState.ROUND_SUMMARY) ||
            !session.categoryWagerSettled || session.categoryWagerResultsShown) return false
        _gameSession.value = session.copy(state = GameState.WAGER_RESULTS, categoryWagerResultsShown = true)
        broadcastState()
        return true
    }

    @Synchronized
    private fun handleHostJudgeTextBuzz(socket: WebSocketSession, event: GameEvent.HostJudgeTextBuzz) {
        if (clientSessions.containsKey(socket)) return
        judgeTextBuzz(event)
    }

    /** The oral verdict itself, given by the host or, in a hostless game, by the answer grading. */
    @Synchronized
    private fun judgeTextBuzz(event: GameEvent.HostJudgeTextBuzz) {
        val session = _gameSession.value
        if(session.currentCategoryAnswerMode==CategoryAnswerMode.WRITTEN) return
        val question = session.currentQuestion ?: return
        if (session.state != GameState.QUESTION_ACTIVE) return
        if (session.answerTimerTeamId != event.teamId) return
        val submission = session.submissions[event.teamId]?.takeIf { it.isLocked && it.questionId == question.id && it.isCorrect != false && it.isBuzz() } ?: return

        if (event.correct) {
            val points = question.reward(submission.flipNumberWhenLocked, submission.elapsedSecondsInFlipWhenLocked)
            val teams = session.teams.map { team ->
                if (team.id == event.teamId) team.copy(score = team.score + points) else team
            }
            stopTimer()
            stopAnswerTimer()
            _gameSession.value = session.copy(
                state = GameState.REVEAL_ANSWER,
                teams = teams,
                submissions = session.submissions + (event.teamId to submission.copy(isCorrect = true)),
                lastJudgement = LastJudgement(event.teamId, question.id, true, points, written = false),
                answerTimerTeamId = null,
                answerTimerRemainingSeconds = null,
                answerTimerRunning = false
            ).logAnswer(event.teamId, submission.typedText, true).let { it.claimPot(listOf(event.teamId)) }.settleCategoryWagers()
        } else {
            stopAnswerTimer()
            val rejected = session.rejectOralAnswer(event.teamId).withAnswerGrace().advanceBuzzQueue()
                .logAnswer(event.teamId, submission.typedText, false)
                .copy(lastJudgement = LastJudgement(event.teamId, question.id, false, -Scoring.BUZZER_PENALTY,
                    potDelta = Scoring.BUZZER_PENALTY, written = false))
            _gameSession.value = rejected
            startTextAnswerTimer()
            if (rejected.answerTimerTeamId != null) { broadcastState(); return }
            // Everyone connected has already answered wrongly: nobody is left to buzz, so the question ends now.
            val everyoneFailed = question !is Question.GuessWho && rejected.teams.filter { it.isConnected }.let { active ->
                active.isNotEmpty() && active.all { team -> rejected.submissions[team.id]?.isCorrect == false }
            }
            if (everyoneFailed || hasPointsTimerExpired(rejected)) {
                evaluateQuestionScoresAndReveal()
                return
            }
        }
        if(event.playSound) triggerAnswerSound(if(event.correct) "good" else "bad",true)
        broadcastState()
    }

    private fun markTeamDisconnected(teamId: String) {
        if (clientSessions.containsValue(teamId)) return
        val currentSession = _gameSession.value
        val updatedTeams = currentSession.teams.map { team ->
            if (team.id == teamId) team.copy(isConnected = false) else team
        }
        if (updatedTeams != currentSession.teams) {
            // A hostless game keeps waiting for a team that just dropped; the clock starts now.
            val away = if (currentSession.hostless != null && teamId !in currentSession.awaySince)
                currentSession.awaySince + (teamId to clock()) else currentSession.awaySince
            _gameSession.value = currentSession.copy(teams = updatedTeams, awaySince = away)
            broadcastState()
        }
    }

    @Synchronized
    private fun handleHostReverseLastJudgement() {
        val before = _gameSession.value
        val reversed = before.reverseLastJudgement() ?: return
        if (reversed.state != before.state) { stopTimer(); stopAnswerTimer() }
        _gameSession.value = reversed
        broadcastState()
    }

    private fun handleHostAdjustScore(event: GameEvent.HostAdjustScore) {
        val currentSession = _gameSession.value
        val updatedTeams = currentSession.teams.map { team ->
            if (team.id == event.teamId) {
                team.copy(score = team.score + event.deltaPoints)
            } else team
        }
        _gameSession.value = currentSession.copy(teams = updatedTeams)
        broadcastState()
    }

    private fun handleHostSetScore(event: GameEvent.HostSetScore) {
        val currentSession = _gameSession.value
        val updatedTeams = currentSession.teams.map { team ->
            if (team.id == event.teamId) {
                team.copy(score = event.newScore)
            } else team
        }
        _gameSession.value = currentSession.copy(teams = updatedTeams)
        broadcastState()
    }

    private fun handleHostApproveRejoin(event: GameEvent.HostApproveRejoin) {
        val currentSession = _gameSession.value
        val updatedTeams = currentSession.teams.map { team ->
            if (team.name.equals(event.teamName, ignoreCase = true)) {
                team.copy(sessionToken = event.newSessionToken, isConnected = true)
            } else team
        }
        _gameSession.value = currentSession.copy(teams = updatedTeams)
        broadcastState()
    }

    private fun handleHostSetValidationMode(event: GameEvent.HostSetValidationMode) {
        _gameSession.value = _gameSession.value.copy(requireHostValidation = event.requireValidation)
        broadcastState()
    }

    private suspend fun handleHostValidateTeam(session: WebSocketSession, event: GameEvent.HostValidateTeam) {
        if (clientSessions.containsKey(session)) return
        val currentSession = _gameSession.value
        val request = pendingPlayers.entries.firstOrNull {
            pendingLabel(it.value,currentSession.teamMode).equals(event.teamName,ignoreCase=true)
        } ?: run {
            // A row left over from a request that is gone: clear it instead of leaving it on the host's list.
            val remaining=currentSession.pendingJoinRequests.filter { !it.equals(event.teamName,ignoreCase=true) }
            if(remaining.size!=currentSession.pendingJoinRequests.size) {
                _gameSession.value=currentSession.copy(pendingJoinRequests=remaining);broadcastState()
            }
            return
        }
        pendingPlayers.remove(request.key)
        val updatedPending = currentSession.pendingJoinRequests.filter { !it.equals(event.teamName, ignoreCase = true) }

        if(currentSession.teamMode) {
            _gameSession.value=currentSession.copy(pendingJoinRequests=updatedPending)
            if(event.approve)addTeamPlayer(request.key,request.value)
            else sendToSession(request.key,GameEvent.JoinResponse(false,"The host declined your request."))
            broadcastState();return
        }

        if (event.approve) {
            val existing = currentSession.teams.find { it.name.equals(event.teamName, ignoreCase = true) }
            val newTeamId = existing?.id ?: UUID.randomUUID().toString()
            val newTeam = Team(id = newTeamId, name = request.value.teamName, score = existing?.score ?: 0, sessionToken = request.value.sessionToken)
            val updatedTeams = currentSession.teams.filterNot { it.id == newTeamId } + newTeam
            _gameSession.value = currentSession.copy(teams = updatedTeams, pendingJoinRequests = updatedPending)
            clientSessions[request.key] = newTeamId
            sendToSession(request.key, GameEvent.JoinResponse(success = true, message = "L’hôte a accepté votre demande", teamId = newTeamId))
        } else {
            _gameSession.value = currentSession.copy(pendingJoinRequests = updatedPending)
            sendToSession(request.key, GameEvent.JoinResponse(success = false, message = "L’hôte a refusé votre demande."))
        }
        broadcastState()
    }

    /** Accepted buzzes bypass queued full snapshots; only public cue identifiers leave the server. */
    private fun broadcastBuzzerCue(state: GameSession) {
        val cue=JsonObject(mapOf("type" to JsonPrimitive("buzzer"),"version" to JsonPrimitive(1),
            "roomId" to JsonPrimitive(state.roomId),"buzzerSoundId" to JsonPrimitive(state.buzzerSoundId))).toString()
        tvSubscribers.forEach { viewer ->
            serverScope.launch { runCatching { withTimeout(1000) { viewer.send(Frame.Text(cue)) } } }
        }
    }

    @Synchronized
    private fun broadcastState() {
        val readiness=_gameSession.value
        val connectedReady=readiness.teams.filter { it.isConnected }
        if(readiness.state==GameState.QUESTION_ACTIVE && readiness.questionReading && readiness.currentQuestion?.isChronologyQuestion()==true &&
            connectedReady.isNotEmpty() && connectedReady.all { it.id in readiness.readyTeamIds }) {
            _gameSession.value=readiness.copy(questionReading=false,timerPaused=false)
            startTimer(readiness.timingConfig)
        }
        val soundState=_gameSession.value
        val qid=soundState.currentQuestion?.id
        if(qid!=soundQuestionId) { soundQuestionId=qid; soundedResults=emptyMap();questionHasSound=false }
        val results=soundState.submissions.filterValues { it.questionId==qid && it.isLocked }.mapValues { it.value.isCorrect }
        val changes=results.filter { (id,result) -> result!=null && soundedResults[id]!=result }.values
        val firstReveal=soundState.state==GameState.REVEAL_ANSWER && qid!=null && qid!=revealedSoundQuestionId
        if(firstReveal) revealedSoundQuestionId=qid
        val forcedOutcome=pendingForcedAnswerSoundOutcome
        if(forcedOutcome!=null || changes.isNotEmpty() || firstReveal && !questionHasSound) {
            questionHasSound=true
            val outcome=forcedOutcome ?: if(changes.any { it==true }) "good" else "bad"
            val playSpoken = forcedOutcome != null || soundState.answerSoundsEnabled
            val clip = if (playSpoken) {
                reactionPicker.chooseOrNull(outcome, soundState.answerSoundClip) ?: classicalAnswerClip(outcome)
            } else {
                classicalAnswerClip(outcome)
            }
            _gameSession.value=soundState.copy(answerSoundId=soundState.answerSoundId+1,answerSound=outcome,
                answerSoundClip=clip,answerSoundPlaybackEnabled=playSpoken)
            pendingForcedAnswerSoundOutcome=null
        }
        soundedResults=results
        val current = _gameSession.value
        if (current.state == GameState.WAGER_OPEN) {
            val limits = current.teams.associate { it.id to categoryWagerLimit() }
            _gameSession.value = current.copy(categoryWagerLimits = limits,
                categoryWagers = current.categoryWagers.filterKeys { it in limits }
                    .mapValues { (id, amount) -> amount.coerceIn(0, limits.getValue(id)) })
        }
        val networkSession = LocalMediaUrls.networkSession(_gameSession.value, port)
        val broadcastEvent: GameEvent = GameEvent.RoomStateBroadcast(networkSession)
        val text = json.encodeToString(broadcastEvent)
        // Chain delivery jobs so an older validation snapshot cannot overwrite its next phase.
        val previousBroadcast = broadcastJob
        broadcastJob = serverScope.launch {
            previousBroadcast?.join()
            judges.forEach { judge ->
                try { judge.send(Frame.Text(judgeStateText(networkSession))) } catch (_: Exception) { judges.remove(judge) }
            }
            val safeTvSnapshot = TvState.from(networkSession).encode()
            tvSubscribers.forEach { session ->
                try {
                    session.send(Frame.Text(safeTvSnapshot))
                } catch (_: Exception) {
                    tvSubscribers.remove(session)
                }
            }
            subscribers.forEach { session ->
                try {
                    session.send(Frame.Text(if (session in browserPlayers) browserStateText(networkSession, clientSessions[session]) else text))
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    @Synchronized
    private fun triggerAnswerSound(outcome:String,force:Boolean) {
        val current=_gameSession.value
        if(!force && !current.answerSoundsEnabled) return
        pendingForcedAnswerSoundOutcome=outcome
    }

    private fun classicalAnswerClip(outcome:String)=if(outcome=="good") "aria-correct.wav" else "variation15-incorrect.wav"

    private suspend fun sendToSession(session: WebSocketSession, event: GameEvent) {
        try {
            val text = if (session in browserPlayers && event is GameEvent.RoomStateBroadcast)
                browserStateText(event.session, clientSessions[session]) else json.encodeToString(event)
            session.send(Frame.Text(text))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun judgeStateText(state: GameSession): String {
        val question = state.currentQuestion
        val active = state.state == GameState.QUESTION_ACTIVE
        val team = state.answerTimerTeamId?.let { id -> state.teams.find { it.id == id } }
        val solution = if (!active) "" else when (question) {
            is Question.GuessWho -> question.acceptableAnswers.joinToString(" / ")
            is Question.TextAnswer -> question.acceptableAnswers.joinToString(" / ")
            else -> ""
        }
        return JsonObject(mapOf(
            "questionId" to JsonPrimitive(question?.id.orEmpty()),
            "phase" to JsonPrimitive(state.state.name),
            "answer" to JsonPrimitive(solution),
            "teamId" to JsonPrimitive(team?.id.orEmpty()),
            "teamName" to JsonPrimitive(team?.name.orEmpty()),
            "answering" to JsonPrimitive(active && state.answerTimerRunning),
            "reading" to JsonPrimitive(state.questionReading),
            "paused" to JsonPrimitive(state.timerPaused),
            "seconds" to JsonPrimitive(if (state.answerTimerRunning) state.answerTimerRemainingSeconds ?: state.answerTimeSeconds else state.timingConfig.secondsPerFlip-state.elapsedSecondsInFlip),
            "penalty" to JsonPrimitive(if (state.currentCategoryAnswerMode == CategoryAnswerMode.WRITTEN) 0 else Scoring.BUZZER_PENALTY)
        )).toString()
    }

    private fun browserStateText(state: GameSession, teamId: String?): String {
        val stateJson = json.encodeToJsonElement(GameSession.serializer(), state).jsonObject.toMutableMap()
        if(state.questionReading && state.currentQuestion?.isChronologyQuestion()==true) stateJson["readingQuestionId"]=JsonPrimitive(state.currentQuestion.id)
        stateJson["teams"] = JsonArray(state.teams.map { team ->
            JsonObject(json.encodeToJsonElement(Team.serializer(), team).jsonObject.filterKeys { it != "sessionToken" })
        })
        stateJson["players"] = JsonArray(state.players.map { player ->
            JsonObject(json.encodeToJsonElement(Player.serializer(),player).jsonObject.filterKeys { it!="sessionToken" })
        })
        stateJson["currentQuestion"] = state.currentQuestion?.takeUnless {
            state.questionReading || state.state in setOf(GameState.LOBBY, GameState.SUBJECT_VOTING, GameState.CATEGORY_SELECT, GameState.CATEGORY_INTRO, GameState.WAGER_OPEN, GameState.WAGER_RESULTS)
        }?.let { question ->
            val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>("id" to JsonPrimitive(question.id))
            fields["type"] = JsonPrimitive(when (question) {
                is Question.MultipleChoice -> "multipleChoice"
                is Question.SpeedRace -> "speedRace"
                is Question.TextAnswer -> "textAnswer"
                is Question.GuessWho -> "guessWho"
                is Question.Ordering -> "ordering"
                is Question.MapPin -> "mapChoice"
            })
            val choices = when (question) {
                is Question.MultipleChoice -> question.options
                is Question.SpeedRace -> question.subQuestion.options
                else -> null
            }
            if (choices != null) {
                fields["type"] = JsonPrimitive(if (question is Question.SpeedRace) "speedRace" else "multipleChoice")
                fields["options"] = JsonArray(choices.map { JsonPrimitive(it) })
            }
            if (question is Question.MapPin) {
                fields["options"] = JsonArray(question.options.map { JsonPrimitive(it.label) })
                fields["mapOptions"] = JsonArray(question.options.map { option ->
                    JsonObject(mapOf("xRatio" to JsonPrimitive(option.xRatio), "yRatio" to JsonPrimitive(option.yRatio)))
                })
            }
            if (question is Question.Ordering) {
                // Public event cards only. The chronological answer stays on the host.
                fields["items"] = JsonArray(question.items.map { item ->
                    JsonObject(mapOf("id" to JsonPrimitive(item.id), "text" to JsonPrimitive(item.text)))
                })
            }
            JsonObject(fields)
        } ?: kotlinx.serialization.json.JsonNull
        stateJson["submissions"] = JsonObject(stateJson.getValue("submissions").jsonObject.filterKeys { it == teamId })
        stateJson["categoryWagers"] = JsonObject(stateJson.getValue("categoryWagers").jsonObject.filterKeys { it == teamId })
        stateJson["categoryWagerLimits"] = JsonObject(stateJson.getValue("categoryWagerLimits").jsonObject.filterKeys { it == teamId })
        stateJson["categoryWagerProposals"] = JsonObject(stateJson.getValue("categoryWagerProposals").jsonObject.filterKeys { it == teamId })
        state.subjectVoting?.let { vote ->
            val publicVote=json.encodeToJsonElement(SubjectVoting.serializer(),vote).jsonObject.toMutableMap()
            publicVote["ballots"]=JsonObject(publicVote.getValue("ballots").jsonObject.filterKeys { it==teamId })
            stateJson["subjectVoting"]=JsonObject(publicVote)
        }
        state.submissions.values.firstOrNull { it.isLocked && it.isCorrect != false && it.isBuzz() }?.let {
            stateJson["buzzActiveTeamId"] = JsonPrimitive(it.teamId)
        }
        return JsonObject(mapOf("type" to JsonPrimitive("com.example.triviaparty.network.GameEvent.RoomStateBroadcast"),
            "session" to JsonObject(stateJson))).toString()
    }

    private fun getNextPickerTeamId(teams: List<Team>, currentPickerId: String?): String? {
        if (teams.isEmpty()) return null
        if (currentPickerId == null) return teams.first().id
        val currentIndex = teams.indexOfFirst { it.id == currentPickerId }
        if (currentIndex == -1) return teams.first().id
        val nextIndex = (currentIndex + 1) % teams.size
        return teams[nextIndex].id
    }

    private fun getRemainingCategories(selectedCategories: List<String>, playedIds: List<String>): List<String> {
        val poolCategories = if (selectedCategories.isNotEmpty()) selectedCategories else QuestionBankRepository.sampleCategories
        return poolCategories.filter { cat ->
            QuestionBankRepository.getQuestionsForCategory(cat).any { question -> !playedIds.contains(question.id) }
        }
    }

    private fun generateRoomId(): String {
        return (1000..9999).random().toString()
    }

    private val localTvShell = """
        <!doctype html><html lang="en"><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>Trivia Party TV</title><body style="background:#10101a;color:white;font:24px sans-serif;padding:3rem">
        <h1>Trivia Party TV</h1><p>The local TV display could not load.</p>
        </body></html>
    """.trimIndent()

}

/**
 * Serves TV audio to the Cast receiver, which is hosted on a different (HTTPS)
 * origin: it needs CORS headers for fetch/decodeAudioData and byte-range support
 * for streaming media elements.
 */
private suspend fun respondAudio(call: ApplicationCall, bytes: ByteArray, type: ContentType) {
    call.response.headers.append("Access-Control-Allow-Origin", "*")
    call.response.headers.append("Accept-Ranges", "bytes")
    val range = Regex("""bytes=(\d*)-(\d*)""").matchEntire(call.request.headers["Range"].orEmpty().trim())
    if (range == null || bytes.isEmpty()) { call.respondBytes(bytes, type); return }
    val startText = range.groupValues[1]; val endText = range.groupValues[2]
    val start: Int; val end: Int
    if (startText.isEmpty()) { // suffix range: last N bytes
        val n = endText.toIntOrNull() ?: 0
        start = (bytes.size - n).coerceAtLeast(0); end = bytes.size - 1
    } else {
        start = startText.toIntOrNull() ?: 0
        end = (endText.toIntOrNull() ?: (bytes.size - 1)).coerceAtMost(bytes.size - 1)
    }
    if (start > end || start >= bytes.size) {
        call.response.headers.append("Content-Range", "bytes */${bytes.size}")
        call.respondBytes(ByteArray(0), type, io.ktor.http.HttpStatusCode.RequestedRangeNotSatisfiable)
        return
    }
    call.response.headers.append("Content-Range", "bytes $start-$end/${bytes.size}")
    call.respondBytes(bytes.copyOfRange(start, end + 1), type, io.ktor.http.HttpStatusCode.PartialContent)
}
