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
 * The whole backend collaboration surface: a relay that reads the first two varints of a frame and
 * nothing else. Yjs convergence is a property of the data structure, so a server that never merges
 * anything is still correct as long as every frame reaches every peer and the log survives a
 * restart. The cost is that the server can never render the document, so serialising to HTML
 * happens in the browser.
 *
 * Authorization is not here: it happens once at the handshake, inside the filter chain where there
 * is still a security context to ask with (see [CollabHandshakeInterceptor]). This handler only
 * enforces the verdict the interceptor recorded.
 */
@Component
class YRelayHandler(
    private val rooms: DocumentRoomRegistry,
    private val updates: DocumentUpdateStore,
) : BinaryWebSocketHandler() {
    override fun afterConnectionEstablished(session: WebSocketSession) {
        val documentId = session.documentId()
        if (documentId == null || session.attributes[CollabHandshakeInterceptor.ATTR_AUTHORIZED] != true) {
            // A close code rather than a refused handshake, which is opaque to a browser.
            session.close(DENIED)
            return
        }
        // A raw WebSocketSession is not safe for concurrent sends: two people typing at once are
        // two container threads writing one socket, and Tomcat answers the second with "the remote
        // endpoint was in state [BINARY_PARTIAL_WRITING]".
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
            // Awareness is ephemeral by protocol — a heartbeat and a timeout — so persisting it
            // would only resurrect people who left.
            is YFrames.Frame.Ephemeral -> rooms.broadcast(documentId, bytes, except = sender)

            is YFrames.Frame.Sync ->
                when (frame.syncType) {
                    YFrames.SYNC_STEP_1 -> replay(sender, documentId)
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
     * The answer to `syncStep1`. With no CRDT to compute a difference with, the entire log is
     * replayed as update frames — correct, because applying updates is idempotent and commutative,
     * just not minimal — followed by a `syncStep2`, which is the only frame that flips
     * `y-websocket` to `synced` and lets Tiptap accept input.
     *
     * No `syncStep1` is sent back: an empty state vector would make every client answer with its
     * whole document, appending a full snapshot to the log on every connection. The price is that
     * edits made while a socket is down are lost rather than resynced, which is why nginx holds
     * the connection open for an hour.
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
        /** RFC 6455 "policy violation" — the front end reads this as "you are off this case". */
        val DENIED: CloseStatus = CloseStatus.POLICY_VIOLATION

        /**
         * The socket's version of a 401: the portal can no longer prove who you are, so sign in
         * again. Distinct from [DENIED] because the two ask the reader for opposite things. 4401
         * sits in the 4400-4499 band `y-websocket` treats as permanent, so its client stops
         * reconnecting and lets the page decide.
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
