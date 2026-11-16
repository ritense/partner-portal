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

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import org.springframework.web.socket.BinaryMessage
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.handler.BinaryWebSocketHandler
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator
import java.util.UUID

/**
 * The whole backend collaboration surface: a relay that reads the first two varints of a frame
 * and nothing else.
 *
 * It can be this small because Yjs convergence is a property of the data structure rather than of
 * a negotiated transform — a server that never merges anything is still correct, as long as every
 * frame reaches every peer and the log survives a restart. What that buys is the thing this whole
 * design rests on: a Kotlin backend hosting collaborative editing with no CRDT implementation, no
 * JavaScript runtime and no second deployable. What it costs is stated in [DocumentUpdateStore]
 * and in the version-commit path: the server can never render the document, so serialising to
 * HTML happens in the browser.
 *
 * Authorization is not here. It happens once, at the handshake, inside the servlet filter chain
 * where there is still a security context to ask with — see [CollabHandshakeInterceptor]. This
 * handler only enforces the verdict the interceptor recorded.
 */
@Component
class YRelayHandler(
    private val rooms: DocumentRoomRegistry,
    private val updates: DocumentUpdateStore,
) : BinaryWebSocketHandler() {
    override fun afterConnectionEstablished(session: WebSocketSession) {
        val documentId = session.documentId()
        if (documentId == null || session.attributes[CollabHandshakeInterceptor.ATTR_AUTHORIZED] != true) {
            // 1008 ("policy violation") rather than refusing the handshake outright, so the
            // browser is told *why* it was turned away instead of watching an upgrade fail. The
            // same close code is what Phase 5's scheduled re-check will use when access lapses
            // mid-session, so the front end learns one rule rather than two.
            session.close(DENIED)
            return
        }
        // A raw WebSocketSession is not safe for concurrent sends: two people typing at once are
        // two container threads fanning out to the same third socket, and Tomcat answers the
        // second one with "the remote endpoint was in state [BINARY_PARTIAL_WRITING]". Everything
        // downstream therefore sends through this decorator, which serialises and buffers — and
        // gives up on a peer that has stopped reading rather than blocking the typist.
        val sender = ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES)
        session.attributes[ATTR_SENDER] = sender
        rooms.join(documentId, sender)
        logger.debug { "Socket ${session.id} joined document $documentId" }
    }

    override fun handleBinaryMessage(
        session: WebSocketSession,
        message: BinaryMessage,
    ) {
        val documentId = session.documentId() ?: return
        val sender = session.sender()
        val bytes = ByteArray(message.payload.remaining()).also { message.payload.get(it) }

        when (val frame = YFrames.parse(bytes)) {
            // Presence. Fanned out and never written down: awareness is ephemeral by protocol —
            // a heartbeat and a timeout — so persisting it would only resurrect people who left.
            is YFrames.Frame.Ephemeral -> rooms.broadcast(documentId, bytes, except = sender)

            is YFrames.Frame.Sync ->
                when (frame.syncType) {
                    YFrames.SYNC_STEP_1 -> replay(sender, documentId)
                    // A step 2 and an update are the same thing on the wire and the same thing
                    // here: someone's edits, to be kept and passed on.
                    YFrames.SYNC_STEP_2, YFrames.SYNC_UPDATE -> {
                        updates.append(documentId, frame.payload)
                        rooms.broadcast(documentId, YFrames.updateFrame(frame.payload), except = sender)
                    }
                    else -> logger.debug { "Ignoring sync type ${frame.syncType} on ${session.id}" }
                }

            is YFrames.Frame.Unreadable -> logger.debug { "Ignoring a frame on ${session.id}: ${frame.reason}" }
        }
    }

    override fun afterConnectionClosed(
        session: WebSocketSession,
        status: CloseStatus,
    ) {
        session.documentId()?.let { rooms.leave(it, session.sender()) }
    }

    /**
     * The answer to `syncStep1`, and the one place a dumb relay can look correct and quietly
     * never finish syncing.
     *
     * The client asks by offering its state vector; a real Yjs server would reply with just the
     * difference. This one has no CRDT to compute a difference with, so it replays the entire log
     * as update frames — correct, because applying updates is idempotent and commutative, just
     * not minimal.
     *
     * Then the part that is easy to leave out: a `syncStep2` frame, last. `y-websocket` flips to
     * `synced` on receiving a step 2 and on nothing else, and Tiptap's Collaboration extension
     * will not let anyone type until it does. With an empty log there is nothing to send, so an
     * empty update goes instead — the alternative is a socket that connects, exchanges frames,
     * and leaves the user looking at an editor that silently refuses input.
     *
     * What this deliberately does not do is send a `syncStep1` of its own. It could: an empty
     * state vector would make every client answer with its whole document. But that would append
     * a full snapshot to the log on every single connection, and the log is already the thing
     * that grows. The price is that edits made while a socket is down are lost rather than
     * resynced on reconnect, which is why nginx holds the connection open for an hour rather
     * than cutting it at its usual minute.
     */
    private fun replay(
        session: WebSocketSession,
        documentId: UUID,
    ) {
        val log = updates.replay(documentId)
        log.forEach { session.sendMessage(BinaryMessage(YFrames.updateFrame(it))) }
        session.sendMessage(BinaryMessage(YFrames.syncStep2Frame(YFrames.EMPTY_UPDATE)))
        logger.debug { "Replayed ${log.size} update(s) of document $documentId to ${session.id}" }
    }

    private fun WebSocketSession.documentId(): UUID? = attributes[CollabHandshakeInterceptor.ATTR_DOCUMENT_ID] as? UUID

    /** The serialising wrapper put in place at connect; the raw session itself if it is missing. */
    private fun WebSocketSession.sender(): WebSocketSession = attributes[ATTR_SENDER] as? WebSocketSession ?: this

    companion object {
        /** RFC 6455 "policy violation" — the close the front end reads as "you may not be here". */
        val DENIED: CloseStatus = CloseStatus.POLICY_VIOLATION

        /**
         * "Your session ended; go and sign in again" — the socket's version of a 401.
         *
         * A private code (RFC 6455 reserves 4000-4999) rather than reusing [DENIED], because the
         * two mean opposite things to the person reading the screen: one is a refusal to act on,
         * the other is a round trip through Keycloak that puts them straight back where they
         * were. 4401 echoes the HTTP status deliberately, and it sits in the 4400-4499 band
         * `y-websocket` already treats as permanent, so its client stops reconnecting into it and
         * lets the page decide.
         */
        val EXPIRED: CloseStatus = CloseStatus(4401, "authorization expired")

        private const val ATTR_SENDER = "pp.sender"

        /** A peer that cannot absorb a frame in a second is a peer the typists wait on. */
        private const val SEND_TIME_LIMIT_MS = 1_000

        /** Roughly a document's worth of backlog before a stalled socket is given up on. */
        private const val SEND_BUFFER_LIMIT_BYTES = 512 * 1024

        private val logger = KotlinLogging.logger {}
    }
}
