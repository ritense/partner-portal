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

import com.ritense.partnerportal.documents.persistence.PpDocumentRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.WebSocketSession
import java.util.UUID

/**
 * The socket that keeps proving itself.
 *
 * Every request under `/api` re-proves the session, and an expired one produces the 401 the SPA
 * acts on. A WebSocket has no equivalent: it is authorized once, during the upgrade, and
 * then lives for as long as somebody leaves the editor open. That is the one place this design is
 * weaker than the request/response app it grew out of, and this is the thing that bounds it — a
 * user removed from a case's `participants` keeps seeing live edits and presence for at most one
 * interval, rather than until they close the tab.
 *
 * The budget it has to respect is the reason this is a scheduled sweep and not a check in the
 * typing path: Valtimo is touched **zero times per update frame**, and a room of three people
 * typing costs three calls every five minutes, not three per keystroke. One call per distinct
 * user, not per socket — two tabs are one person.
 *
 * It is a bound, not a guarantee, and the backstop is unchanged: `Versie vastleggen` registers
 * through Valtimo, where PBAC is applied in SQL, so nothing a lapsed user typed inside the window
 * can reach the system of record.
 *
 * Two close codes, not one, because the pass can fail for two unrelated reasons. 1008 means "you
 * are off this case"; 4401 means "we can no longer prove who you are", which the browser answers
 * by signing in again — see [SocketVerdict]. Conflating them would tell someone whose session
 * merely expired that they had lost access to the document, and leave them reading that sentence
 * instead of logging back in.
 */
@Component
class CollabReauthorizer(
    private val rooms: DocumentRoomRegistry,
    private val documents: PpDocumentRepository,
    private val authorization: SocketAuthorization,
) {
    /**
     * `fixedDelay`, not `fixedRate`: a pass that runs long because Valtimo is slow must not have
     * the next one queued up behind it.
     */
    @Scheduled(
        fixedDelayString = "\${partnerportal.collab.reauthorize-interval}",
        initialDelayString = "\${partnerportal.collab.reauthorize-interval}",
    )
    fun reauthorizeOpenSockets() {
        val snapshot = rooms.snapshot()
        if (snapshot.isEmpty()) return

        logger.debug { "Re-authorizing ${snapshot.values.sumOf { it.size }} socket(s) in ${snapshot.size} room(s)" }
        snapshot.forEach { (documentId, sessions) -> reauthorize(documentId, sessions) }
    }

    private fun reauthorize(
        documentId: UUID,
        sessions: Set<WebSocketSession>,
    ) {
        val caseId =
            documents
                .findById(documentId)
                .orElse(null)
                ?.caseId
                ?.toString()
        if (caseId == null) {
            // The document row is gone — the demo reset truncates these — so there is no case to
            // ask about and nothing left to authorize against.
            close(sessions, YRelayHandler.DENIED, "document $documentId no longer exists")
            return
        }

        sessions.groupBy { it.identity()?.username }.forEach { (username, theirSockets) ->
            val identity = theirSockets.firstNotNullOfOrNull { it.identity() }
            if (identity == null) {
                // No credential was captured at the handshake, so this user cannot be re-asked
                // about. Not a denial — nothing here says they are off the case — but not a free
                // pass either: signing in again produces a session this *can* ask with.
                close(theirSockets, YRelayHandler.EXPIRED, "no credential for ${username ?: "an unnamed socket"}")
                return@forEach
            }

            when (authorization.check(identity, caseId)) {
                SocketVerdict.ALLOWED -> Unit
                SocketVerdict.DENIED ->
                    close(theirSockets, YRelayHandler.DENIED, "${identity.username} may no longer see case $caseId")
                SocketVerdict.UNPROVABLE ->
                    close(theirSockets, YRelayHandler.EXPIRED, "${identity.username}'s authorization has lapsed")
            }
        }
    }

    private fun close(
        sessions: Collection<WebSocketSession>,
        status: CloseStatus,
        reason: String,
    ) {
        logger.info { "Closing ${sessions.size} socket(s) with ${status.code}: $reason" }
        sessions.forEach { session ->
            runCatching { session.close(status) }
                .onFailure { logger.debug(it) { "Socket ${session.id} was already gone" } }
        }
    }

    private fun WebSocketSession.identity(): SocketIdentity? = attributes[CollabHandshakeInterceptor.ATTR_IDENTITY] as? SocketIdentity

    private companion object {
        private val logger = KotlinLogging.logger {}
    }
}
