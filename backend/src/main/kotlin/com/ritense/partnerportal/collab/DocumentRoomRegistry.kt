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
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Who is connected to which document, in memory. A room is a set of sockets on *this* instance;
 * two instances would need a message bus between them.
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
        // `computeIfPresent` so an empty room is removed under the map's own lock: a join racing a
        // leave cannot be dropped into a set nobody will ever read.
        rooms.computeIfPresent(documentId) { _, sessions ->
            sessions.remove(session)
            sessions.ifEmpty { null }
        }
    }

    fun occupants(documentId: UUID): Set<WebSocketSession> = rooms[documentId].orEmpty()

    /**
     * Copied, because the re-authorization pass closes sockets and so mutates the very sets it
     * walks. A stale snapshot is fine: anything that joined since was authorized at its handshake.
     */
    fun snapshot(): Map<UUID, Set<WebSocketSession>> = rooms.mapValues { (_, sessions) -> sessions.toSet() }

    /**
     * [except] is the sender on a relayed frame (Yjs clients already applied their own update) and
     * `null` on a frame the server originated. A failed send drops that one socket, nothing else.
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

    /** A normal close, not [YRelayHandler.DENIED]: the client should reconnect and find itself read-only. */
    fun closeAll(
        documentId: UUID,
        status: CloseStatus,
    ) {
        occupants(documentId).forEach { session ->
            runCatching { session.close(status) }
                .onFailure { logger.debug(it) { "Socket ${session.id} was already gone" } }
        }
    }

    private companion object {
        private val logger = KotlinLogging.logger {}
    }
}
