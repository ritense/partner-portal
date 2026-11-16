/*
 * Copyright 2026 Ritense BV, the Netherlands.
 *
 * Licensed under EUPL, Version 1.2 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.ritense.partnerportal.collab

import com.ritense.partnerportal.documents.DocumentSessionService
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.web.socket.BinaryMessage
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.client.standard.StandardWebSocketClient
import org.springframework.web.socket.handler.BinaryWebSocketHandler
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.BlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The relay against a real socket on a real Tomcat.
 *
 * Only the collaboration beans are in this context — no datasource, no Valtimo client, no OIDC
 * registration — because the thing under test is the protocol and the room, and both of the
 * boundaries around them ([DocumentSessionService] for "may this user be here" and
 * [DocumentUpdateStore] for the log) are exactly where a mock belongs. What is deliberately *not*
 * mocked is the transport: the handshake, the upgrade, the binary frames and the close code all
 * really happen, because every one of them is a place a hand-written WebSocket endpoint goes
 * wrong in a way no unit test would show.
 */
@SpringBootTest(
    classes = [YRelayIntegrationTest.RelayTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        // Load no config file at all: application.yml would bring an OIDC registration this
        // context has no Keycloak to discover and a datasource it has no Postgres to open.
        "spring.config.name=relay-test",
        "partnerportal.public-url=http://localhost:3000",
    ],
)
class YRelayIntegrationTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration(
        exclude = [
            DataSourceAutoConfiguration::class,
            SecurityAutoConfiguration::class,
            ServletWebSecurityAutoConfiguration::class,
            ManagementWebSecurityAutoConfiguration::class,
            UserDetailsServiceAutoConfiguration::class,
        ],
    )
    @Import(DocumentRoomRegistry::class, YRelayHandler::class, CollabWebSocketConfig::class)
    class RelayTestApplication

    @MockitoBean
    private lateinit var sessions: DocumentSessionService

    @MockitoBean
    private lateinit var updates: DocumentUpdateStore

    /**
     * Security is excluded from this context, so nothing autoconfigures the store the handshake
     * copies the user's credential out of. A mock satisfies the wiring and answers null, which is
     * the "no credential captured" case — harmless here, because this test never runs the
     * scheduled re-check that would act on it. [CollabReauthorizerTest] covers that.
     */
    @MockitoBean
    private lateinit var authorizedClients: OAuth2AuthorizedClientRepository

    @LocalServerPort
    private var port: Int = 0

    private val documentId: UUID = UUID.fromString("2c1e3b8a-1f8a-4f52-9c5f-6e2f0a31bb11")

    @BeforeEach
    fun setUp() {
        whenever(sessions.mayEdit(any())).thenReturn(true)
        whenever(updates.replay(any())).thenReturn(emptyList())
    }

    @Test
    fun `a frame from one client reaches the other and is stored once`() {
        val a = Peer()
        val b = Peer()
        connect(a)
        connect(b)

        // The shape `y-websocket` sends on every keystroke: messageSync, syncUpdate, the payload.
        val payload = byteArrayOf(9, 8, 7)
        a.session!!.sendMessage(BinaryMessage(YFrames.updateFrame(payload)))

        val received = b.take()
        YFrames
            .parse(received)
            .let { it as YFrames.Frame.Sync }
            .payload
            .toList() shouldBe payload.toList()

        // Stored once — and stored as the raw Yjs update, not the framed bytes, so a replayed row
        // and a compaction baseline are the same kind of thing.
        verify(updates).append(eq(documentId), org.mockito.kotlin.check { it.toList() shouldBe payload.toList() })

        // And never echoed to its own sender: the Yjs client has already applied it locally.
        a.messages.poll(250, TimeUnit.MILLISECONDS) shouldBe null

        a.session!!.close()
        b.session!!.close()
    }

    @Test
    fun `syncStep1 against an empty log is answered with one syncStep2, so the client reaches synced`() {
        val a = Peer()
        connect(a)

        // messageSync, syncStep1, a state vector saying "I have nothing".
        a.session!!.sendMessage(BinaryMessage(byteArrayOf(0, 0, 1, 0)))

        // Exactly one frame, and it is the frame that flips `synced`. An empty log answered with
        // silence is the failure this test exists for: the socket looks healthy and the editor
        // never becomes writable.
        a.take().toList() shouldBe listOf<Byte>(0, 1, 2, 0, 0)
        a.messages.poll(250, TimeUnit.MILLISECONDS) shouldBe null

        verify(updates, never()).append(any(), any())
        a.session!!.close()
    }

    @Test
    fun `a stored log is replayed as update frames before the syncStep2`() {
        whenever(updates.replay(documentId)).thenReturn(listOf(byteArrayOf(1, 1), byteArrayOf(2, 2)))
        val a = Peer()
        connect(a)

        a.session!!.sendMessage(BinaryMessage(byteArrayOf(0, 0, 1, 0)))

        a.take().toList() shouldBe listOf<Byte>(0, 2, 2, 1, 1)
        a.take().toList() shouldBe listOf<Byte>(0, 2, 2, 2, 2)
        a.take().toList() shouldBe listOf<Byte>(0, 1, 2, 0, 0)
        a.session!!.close()
    }

    @Test
    fun `awareness is fanned out and never written down`() {
        val a = Peer()
        val b = Peer()
        connect(a)
        connect(b)

        val awareness = byteArrayOf(1, 3, 4, 5, 6)
        a.session!!.sendMessage(BinaryMessage(awareness))

        b.take().toList() shouldBe awareness.toList()
        verify(updates, never()).append(any(), any())

        a.session!!.close()
        b.session!!.close()
    }

    @Test
    fun `a user who may not see the case is closed with 1008`() {
        whenever(sessions.mayEdit(documentId)).thenReturn(false)
        val denied = Peer()
        connect(denied)

        val status = denied.closed.poll(5, TimeUnit.SECONDS)
        status shouldBe CloseStatus.POLICY_VIOLATION.code
    }

    private fun connect(peer: Peer) {
        peer.session =
            StandardWebSocketClient()
                .execute(peer, "ws://localhost:$port/ws/documents/$documentId")
                .get(5, TimeUnit.SECONDS)
    }

    /** A client that does nothing but record what the server sent it. */
    private class Peer : BinaryWebSocketHandler() {
        var session: WebSocketSession? = null
        val messages: BlockingQueue<ByteArray> = ArrayBlockingQueue(32)
        val closed: BlockingQueue<Int> = ArrayBlockingQueue(4)

        override fun handleBinaryMessage(
            session: WebSocketSession,
            message: BinaryMessage,
        ) {
            messages.add(ByteArray(message.payload.remaining()).also { message.payload.get(it) })
        }

        override fun afterConnectionClosed(
            session: WebSocketSession,
            status: CloseStatus,
        ) {
            closed.add(status.code)
        }

        fun take(): ByteArray = requireNotNull(messages.poll(5, TimeUnit.SECONDS)) { "no frame arrived" }
    }
}
