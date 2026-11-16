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
import org.springframework.web.socket.WebSocketSession
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Who is connected to which document, in memory.
 *
 * It is deliberately not persisted and deliberately not shared: a room is a set of sockets on
 * *this* instance, and the portal runs as one. Two instances would need a message bus between
 * them, which is a scaling decision this POC has not had to make and should not pretend to have
 * made.
 *
 * [CollabReauthorizer] re-reads this registry on a schedule to re-ask Valtimo whether each
 * distinct user may still see the case, which is why [occupants] and [snapshot] expose the
 * sessions rather than just a count.
 */
@Component
class DocumentRoomRegistry {
    private val rooms = ConcurrentHashMap<UUID, MutableSet<WebSocketSession>>()

    fun join(
        documentId: UUID,
        session: WebSocketSession,
    ) {
        rooms.computeIfAbsent(documentId) { ConcurrentHashMap.newKeySet() }.add(session)
    }

    fun leave(
        documentId: UUID,
        session: WebSocketSession,
    ) {
        // `computeIfPresent` rather than get-then-remove: an empty room is removed under the map's
        // own lock, so a join racing a leave cannot be dropped into a set nobody will ever read.
        rooms.computeIfPresent(documentId) { _, sessions ->
            sessions.remove(session)
            sessions.ifEmpty { null }
        }
    }

    fun occupants(documentId: UUID): Set<WebSocketSession> = rooms[documentId].orEmpty()

    /**
     * Every room as it stands right now, copied.
     *
     * The scheduled re-authorization pass makes a Valtimo call per distinct user and then closes
     * sockets, which is far too long to hold a view onto a live concurrent map: a room that
     * emptied while Valtimo was answering would otherwise be iterated into a
     * `ConcurrentModificationException`, and closing a socket mutates the very set being walked.
     * A snapshot can be stale — someone may have joined or left since — and that is correct: the
     * next pass is five minutes away, and a socket that opened in between was authorized at its
     * own handshake.
     */
    fun snapshot(): Map<UUID, Set<WebSocketSession>> = rooms.mapValues { (_, sessions) -> sessions.toSet() }

    /**
     * Sends to everyone in the room except [except], which for a relayed frame is always the
     * sender: Yjs clients already have their own update applied locally, and echoing it back is
     * pure noise.
     *
     * [except] is `null` for a frame the *server* originated — the comments nudge, which nobody
     * in the room sent and which everybody in it wants, the author included: their own panel is
     * then showing the thread the database holds rather than what their POST returned.
     *
     * A send that fails takes that one socket out of the fan-out and nothing else. A browser that
     * walked away mid-frame must not stop the people still typing from seeing each other.
     */
    fun broadcast(
        documentId: UUID,
        frame: ByteArray,
        except: WebSocketSession? = null,
    ) {
        occupants(documentId)
            .asSequence()
            .filter { it !== except && it.isOpen }
            .forEach { session ->
                runCatching { session.sendMessage(BinaryMessage(frame)) }
                    .onFailure { logger.debug(it) { "Dropping a frame for socket ${session.id}" } }
            }
    }

    private companion object {
        private val logger = KotlinLogging.logger {}
    }
}
