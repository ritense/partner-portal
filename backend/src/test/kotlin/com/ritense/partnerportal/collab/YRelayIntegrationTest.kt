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

import com.ritense.partnerportal.forms.FormAccess
import com.ritense.partnerportal.forms.RoomAccessService
import io.kotest.matchers.shouldBe
import jakarta.websocket.ContainerProvider
import jakarta.websocket.WebSocketContainer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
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
 * The relay against a real socket on a real Tomcat. Only the collaboration beans are in this
 * context — no datasource, no Valtimo client, no OIDC registration — and the two boundaries
 * ([RoomAccessService] for "what may this user do here" and [DocumentUpdateStore] for the log)
 * are mocked. The transport deliberately is not: the handshake, the upgrade, the binary frames
 * and the close code all really happen, each being a place a hand-written WebSocket endpoint
 * goes wrong in a way no unit test would show.
 */
@SpringBootTest(
    classes = [YRelayIntegrationTest.RelayTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        // Loads no config file: application.yml would bring an OIDC registration this context has
        // no Keycloak to discover and a datasource it has no Postgres to open.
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
    private lateinit var access: RoomAccessService

    @MockitoBean
    private lateinit var updates: DocumentUpdateStore

    /**
     * Security is excluded from this context, so nothing autoconfigures the store the handshake
     * copies the user's credential out of. The mock answers null — the "no credential captured"
     * case, harmless here because this test never runs the re-check that would act on it.
     */
    @MockitoBean
    private lateinit var authorizedClients: OAuth2AuthorizedClientRepository

    /** The server's own view of who is connected, which is what `connect` waits on. */
    @Autowired
    private lateinit var rooms: DocumentRoomRegistry

    @LocalServerPort
    private var port: Int = 0

    /**
     * A room of its own per test. The context — and with it [DocumentRoomRegistry] — is shared
     * across the methods here, and a socket closed at the end of one test leaves the server's room
     * a moment later, so a fixed id would let one test's departure be counted against the next
     * one's arrival.
     */
    private lateinit var documentId: UUID

    @BeforeEach
    fun setUp() {
        documentId = UUID.randomUUID()
        whenever(access.forRoom(any())).thenReturn(FormAccess.WRITE)
        whenever(updates.replay(any())).thenReturn(emptyList())
    }

    @Test
    fun `a frame from one client reaches the other and is stored once`() {
        val a = Peer()
        val b = Peer()
        connect(a)
        connect(b)

        val payload = byteArrayOf(9, 8, 7)
        a.session!!.sendMessage(BinaryMessage(YFrames.updateFrame(payload)))

        val received = b.take()
        YFrames
            .parse(received)
            .let { it as YFrames.Frame.Sync }
            .payload
            .toList() shouldBe payload.toList()

        // Stored as the raw Yjs update, not the framed bytes, so a replayed row and a compaction
        // baseline are the same kind of thing.
        verify(updates).append(eq(documentId), org.mockito.kotlin.check { it.toList() shouldBe payload.toList() })

        // Never echoed to its own sender: the Yjs client has already applied it locally.
        a.messages.poll(250, TimeUnit.MILLISECONDS) shouldBe null

        a.session!!.close()
        b.session!!.close()
    }

    @Test
    fun `an import-sized frame is relayed and stored instead of closing the socket`() {
        val a = Peer()
        val b = Peer()
        connect(a)
        connect(b)

        // The first update a document ever gets is the whole imported file in one frame: the
        // browser converts the Valtimo file, calls `setContent`, and Yjs emits a single update of
        // roughly 1.5x the source text. Tomcat's default binary buffer is 8 KB, so this used to
        // be answered with a 1009 close — and since the content existed only in that browser's
        // Y.Doc and nothing resends it, the document stayed blank forever.
        val payload = ByteArray(1_500_000) { (it % 251).toByte() }
        a.session!!.sendMessage(BinaryMessage(YFrames.updateFrame(payload)))

        val relayed = (YFrames.parse(b.take()) as YFrames.Frame.Sync).payload
        relayed.size shouldBe payload.size
        relayed.contentEquals(payload) shouldBe true

        verify(updates).append(eq(documentId), org.mockito.kotlin.check { it.size shouldBe payload.size })
        // The point of the test: nobody was closed for sending a document.
        a.closed.poll(250, TimeUnit.MILLISECONDS) shouldBe null
        b.closed.poll(250, TimeUnit.MILLISECONDS) shouldBe null

        a.session!!.close()
        b.session!!.close()
    }

    @Test
    fun `syncStep1 against an empty log is answered with one syncStep2, so the client reaches synced`() {
        val a = Peer()
        connect(a)

        // messageSync, syncStep1, a state vector saying "I have nothing".
        a.session!!.sendMessage(BinaryMessage(byteArrayOf(0, 0, 1, 0)))

        // One frame, and it is the empty syncStep2 that flips `synced`.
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
    fun `a socket joining after compaction is replayed one frame instead of the whole log`() {
        whenever(updates.replay(documentId)).thenReturn(listOf(byteArrayOf(9, 9, 9)))
        val a = Peer()
        connect(a)

        a.session!!.sendMessage(BinaryMessage(byteArrayOf(0, 0, 1, 0)))

        a.take().toList() shouldBe listOf<Byte>(0, 2, 3, 9, 9, 9)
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
    fun `awareness comes back to its sender, which is what keeps an idle socket open`() {
        val a = Peer()
        connect(a)

        val awareness = byteArrayOf(1, 3, 4, 5, 6)
        a.session!!.sendMessage(BinaryMessage(awareness))

        // y-websocket closes a socket that has received nothing for 30s, and in a room whose other
        // members are idle the sender's own heartbeat is the only traffic there is.
        a.take().toList() shouldBe awareness.toList()

        a.session!!.close()
    }

    @Test
    fun `a user who may not see the case is closed with 1008`() {
        whenever(access.forRoom(documentId)).thenReturn(FormAccess.NONE)
        val denied = Peer()
        connect(denied)

        val status = denied.closed.poll(5, TimeUnit.SECONDS)
        status shouldBe CloseStatus.POLICY_VIOLATION.code
    }

    @Test
    fun `a read-only member's update is neither stored nor relayed, while their presence still is`() {
        val writer = Peer()
        connect(writer)

        // The stub is per-room, not per-session, so the reader has to be the second socket.
        whenever(access.forRoom(documentId)).thenReturn(FormAccess.READ)
        val reader = Peer()
        connect(reader)

        reader.session!!.sendMessage(BinaryMessage(YFrames.updateFrame(byteArrayOf(4, 5, 6))))

        val awareness = byteArrayOf(1, 3, 4, 5, 6)
        reader.session!!.sendMessage(BinaryMessage(awareness))

        // Both were sent on one socket in that order, so the awareness frame proves it was no race.
        writer.take().toList() shouldBe awareness.toList()
        verify(updates, never()).append(any(), any())

        reader.session!!.close()
        writer.session!!.close()
    }

    @Test
    fun `a read-only member is still replayed the whole log`() {
        whenever(updates.replay(documentId)).thenReturn(listOf(byteArrayOf(1, 1)))
        whenever(access.forRoom(documentId)).thenReturn(FormAccess.READ)
        val reader = Peer()
        connect(reader)

        reader.session!!.sendMessage(BinaryMessage(byteArrayOf(0, 0, 1, 0)))

        reader.take().toList() shouldBe listOf<Byte>(0, 2, 2, 1, 1)
        reader.take().toList() shouldBe listOf<Byte>(0, 1, 2, 0, 0)
        reader.session!!.close()
    }

    private fun connect(peer: Peer) {
        val before = rooms.occupants(documentId).size
        peer.session =
            StandardWebSocketClient(largeFrameContainer())
                .execute(peer, "ws://localhost:$port/ws/documents/$documentId")
                .get(5, TimeUnit.SECONDS)
        // The client's future completes on the 101, but the server joins the room a moment later,
        // in afterConnectionEstablished. A frame sent in that window is broadcast to a room the
        // recipient is not in yet and is simply gone — which a laptop wins on and a loaded CI
        // runner loses, so the wait is here rather than a sleep at the call site.
        //
        // A socket the server refuses never joins, so a close counts as settled too: that is the
        // denied-user case, and it keeps every call site identical.
        awaitSettled(peer) { rooms.occupants(documentId).size > before }
    }

    /** Polls until the server has acted on the connection, rather than guessing at a duration. */
    private fun awaitSettled(
        peer: Peer,
        joined: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            if (joined() || peer.closed.isNotEmpty()) return
            Thread.sleep(10)
        }
        throw AssertionError("the server neither joined nor closed the socket within 5s")
    }

    /**
     * A client that can *receive* a document-sized frame, so the only limit this test exercises is
     * the server's. A browser has no such setting; this is the test harness standing in for one.
     */
    private fun largeFrameContainer(): WebSocketContainer =
        ContainerProvider.getWebSocketContainer().apply {
            defaultMaxBinaryMessageBufferSize = 4 * 1024 * 1024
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
