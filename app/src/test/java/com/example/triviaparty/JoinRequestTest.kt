package com.example.triviaparty

import com.example.triviaparty.model.*
import com.example.triviaparty.network.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket

class JoinRequestTest {
    private fun join(name: String, team: String) = Json.encodeToString<GameEvent>(GameEvent.JoinRoom("room", team, "token-$name", name))

    @Test fun hostlessTeamModeGathersSeveralPhonesInOneTeam() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }; val server = GameServer(port)
        val client = HttpClient(CIO) { install(WebSockets) }
        try { server.start(); withTimeout(15000) {
            @Suppress("UNCHECKED_CAST")
            val state = GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(server) as MutableStateFlow<GameSession>
            state.value = GameSession("room", teamMode = true, hostless = HostlessSetup(2), state = GameState.LOBBY, requireHostValidation = true)
            val ann = client.webSocketSession(host = "127.0.0.1", port = port, path = "/ws")
            ann.send(Frame.Text(join("Ann", "Bleus")))
            state.first { it.players.size == 1 }
            val bob = client.webSocketSession(host = "127.0.0.1", port = port, path = "/ws")
            bob.send(Frame.Text(join("Bob", "Bleus")))
            state.first { it.players.size == 2 }
            // No host to approve anyone, and the second phone joins the same team rather than a new one.
            assertEquals(1, state.value.teams.size)
            assertTrue(state.value.pendingJoinRequests.isEmpty())
            ann.close()
            state.first { s -> s.players.count { it.isConnected } == 1 }
            assertTrue(state.value.teams.single().isConnected)
            assertTrue(state.value.awaySince.isEmpty())
            // The last phone leaves: the game starts waiting for the team.
            bob.close()
            state.first { it.awaySince.isNotEmpty() }
            assertFalse(state.value.teams.single().isConnected)
        } } finally { client.close(); server.stop() }
    }

    @Test fun aPlayerCanLeaveAHostlessTeamWithoutTheTeam() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }; val server = GameServer(port)
        val client = HttpClient(CIO) { install(WebSockets) }
        try { server.start(); withTimeout(15000) {
            @Suppress("UNCHECKED_CAST")
            val state = GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(server) as MutableStateFlow<GameSession>
            state.value = GameSession("room", teamMode = true, hostless = HostlessSetup(2), state = GameState.LOBBY)
            val ann = client.webSocketSession(host = "127.0.0.1", port = port, path = "/ws")
            ann.send(Frame.Text(join("Ann", "Bleus")))
            state.first { it.players.size == 1 }
            val bob = client.webSocketSession(host = "127.0.0.1", port = port, path = "/ws")
            bob.send(Frame.Text(join("Bob", "Bleus")))
            state.first { it.players.size == 2 }
            val teamId = state.value.teams.single().id
            ann.send(Frame.Text(Json.encodeToString<GameEvent>(GameEvent.QuitGame(teamId))))
            state.first { it.players.size == 1 }
            assertEquals(listOf("Bob"), state.value.players.map { it.name })
            assertEquals(1, state.value.teams.size)
            assertTrue(state.value.teams.single().isConnected)
            // The last player leaving takes the team with them (a team that leaves the lobby frees its slot).
            bob.send(Frame.Text(Json.encodeToString<GameEvent>(GameEvent.QuitGame(teamId))))
            state.first { it.teams.isEmpty() }
            assertTrue(state.value.players.isEmpty())
            ann.close(); bob.close()
        } } finally { client.close(); server.stop() }
    }

    @Test fun aJoinRequestLeavesTheHostListWhenItsPlayerDisconnects() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }; val server = GameServer(port)
        val client = HttpClient(CIO) { install(WebSockets) }
        try { server.start(); withTimeout(15000) {
            @Suppress("UNCHECKED_CAST")
            val state = GameServer::class.java.getDeclaredField("_gameSession").apply { isAccessible = true }.get(server) as MutableStateFlow<GameSession>
            state.value = GameSession("room", teamMode = true, requireHostValidation = true)
            val first = client.webSocketSession(host = "127.0.0.1", port = port, path = "/ws")
            first.send(Frame.Text(join("Ann", "Bleus")))
            state.first { it.pendingJoinRequests.isNotEmpty() }
            assertEquals(listOf("Ann — Bleus"), state.value.pendingJoinRequests)
            // The page reconnects and asks again: still one row, not two.
            first.close()
            state.first { it.pendingJoinRequests.isEmpty() }
            val second = client.webSocketSession(host = "127.0.0.1", port = port, path = "/ws")
            second.send(Frame.Text(join("Ann", "Bleus")))
            state.first { it.pendingJoinRequests.isNotEmpty() }
            assertEquals(listOf("Ann — Bleus"), state.value.pendingJoinRequests)
            // Another player asks too; one leaves, the other's row stays.
            val third = client.webSocketSession(host = "127.0.0.1", port = port, path = "/ws")
            third.send(Frame.Text(join("Bob", "Bleus")))
            state.first { it.pendingJoinRequests.size == 2 }
            second.close()
            state.first { it.pendingJoinRequests.size == 1 }
            assertEquals(listOf("Bob — Bleus"), state.value.pendingJoinRequests)
            third.close()
        } } finally { client.close(); server.stop() }
    }
}
