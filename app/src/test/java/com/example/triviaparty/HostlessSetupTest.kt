package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.network.GameEvent
import com.example.triviaparty.network.GameServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class HostlessSetupTest {
    private fun start(event: GameEvent.HostStartGame): GameSession {
        val server = GameServer()
        try {
            GameServer::class.java.getDeclaredMethod("handleHostStartGame", GameEvent.HostStartGame::class.java)
                .apply { isAccessible = true }.invoke(server, event)
            return server.gameSession.value
        } finally { server.stop() }
    }

    @Test fun aNormalGameIsNotHostless() {
        assertNull(start(GameEvent.HostStartGame(emptyList())).hostless)
        val decoded = Json.decodeFromString(GameEvent.HostStartGame.serializer(), """{"categories":["Test"]}""")
        assertNull(decoded.hostless)
    }

    @Test fun theSetupIsKeptWithTheGame() {
        assertEquals(HostlessSetup(5), start(GameEvent.HostStartGame(emptyList(), hostless = HostlessSetup(5))).hostless)
    }

    @Test fun theTeamCountStaysWithinTheLimits() {
        assertEquals(2, start(GameEvent.HostStartGame(emptyList(), hostless = HostlessSetup(1))).hostless?.teamSlots)
        assertEquals(16, start(GameEvent.HostStartGame(emptyList(), hostless = HostlessSetup(40))).hostless?.teamSlots)
        assertEquals(HostlessSetup(1, testMode = true), start(GameEvent.HostStartGame(emptyList(), hostless = HostlessSetup(1, testMode = true))).hostless)
    }

    @Test fun theSetupSurvivesSerialisation() {
        val event = GameEvent.HostStartGame(listOf("Test"), hostless = HostlessSetup(6))
        val decoded = Json.decodeFromString(GameEvent.HostStartGame.serializer(), Json.encodeToString(GameEvent.HostStartGame.serializer(), event))
        assertEquals(HostlessSetup(6), decoded.hostless)
    }

    @Test fun teamNamesAreLimitedToTwentyCharactersOnTheJoinPage() {
        assertEquals(20, TeamLimits.MAX_NAME_LENGTH)
        val page = File("src/main/assets/player/index.html").readText()
        assertTrue(page.contains("""id="name" required maxlength="20""""))
    }
}
