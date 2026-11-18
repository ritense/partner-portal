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
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import org.springframework.web.socket.BinaryMessage
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.handler.BinaryWebSocketHandler
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator
import java.util.UUID

/**
 * A relay that reads the first two varints of a frame and nothing else. Yjs convergence is a
 * property of the data structure, so a server that never merges anything is still correct as long
 * as every frame reaches every peer and the log survives a restart. The cost is that the server
 * can never render the document, so serialising to HTML happens in the browser.
 *
 * Authorization happens once at the handshake, where there is still a security context to ask with
 * (see [CollabHandshakeInterceptor]); this handler only enforces the verdict it recorded.
 */
@Component
class YRelayHandler(
    private val rooms: DocumentRoomRegistry,
    private val updates: DocumentUpdateStore,
) : BinaryWebSocketHandler() {
    override fun afterConnectionEstablished(session: WebSocketSession) {
        val documentId = session.documentId()
        if (documentId == null || session.access() == FormAccess.NONE) {
            // A close code rather than a refused handshake, which is opaque to a browser.
            session.close(DENIED)
            return
        }
        // A raw WebSocketSession is not safe for concurrent sends, and fan-out is exactly that:
        // Tomcat answers the second writer with "state [BINARY_PARTIAL_WRITING]".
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
            // Presence is ephemeral by protocol; persisting it would only resurrect people who left.
            // Echoed to the sender as well, which is what y-websocket's own server does and what
            // its client counts on: it tears the socket down after 30s with nothing received, and
            // its own 15s awareness heartbeat coming back is the only traffic a room with idle
            // peers has. Excluding the sender put every socket in a 30s reconnect loop.
            is YFrames.Frame.Ephemeral -> rooms.broadcast(documentId, bytes)

            is YFrames.Frame.Sync ->
                when (frame.syncType) {
                    YFrames.SYNC_STEP_1 -> replay(sender, documentId)
                    // A read-only member still receives everything and still has presence.
                    YFrames.SYNC_STEP_2, YFrames.SYNC_UPDATE ->
                        if (session.access() == FormAccess.READ) {
                            logger.debug { "Dropping an update from read-only socket ${session.id}" }
                        } else {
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
     * replayed — correct, because applying updates is idempotent and commutative, just not minimal.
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

    private fun WebSocketSession.access(): FormAccess = attributes[CollabHandshakeInterceptor.ATTR_ACCESS] as? FormAccess ?: FormAccess.NONE

    /** The serialising wrapper put in place at connect; the raw session itself if it is missing. */
    private fun WebSocketSession.sender(): WebSocketSession = attributes[ATTR_SENDER] as? WebSocketSession ?: this

    companion object {
        /** The front end reads this as "you are off this case". */
        val DENIED: CloseStatus = CloseStatus.POLICY_VIOLATION

        /**
         * The socket's version of a 401: sign in again, rather than [DENIED]'s "you lost access".
         * 4401 is in the band `y-websocket` treats as permanent, so its client stops reconnecting.
         */
        val EXPIRED: CloseStatus = CloseStatus(4401, "authorization expired")

        private const val ATTR_SENDER = "pp.sender"
        private const val SEND_TIME_LIMIT_MS = 1_000

        /** Roughly a document's worth of backlog before a stalled socket is given up on. */
        private const val SEND_BUFFER_LIMIT_BYTES = 512 * 1024

        private val logger = KotlinLogging.logger {}
    }
}
