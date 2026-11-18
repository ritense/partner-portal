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

package com.ritense.partnerportal.documents

import com.ritense.partnerportal.api.generated.endpoint.ClaimDocumentSeed
import com.ritense.partnerportal.api.generated.endpoint.OpenDocumentSession
import com.ritense.partnerportal.forms.FormAccess
import com.ritense.partnerportal.forms.RoomAccessService
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

interface DocumentSessionApi :
    OpenDocumentSession.Handler,
    ClaimDocumentSeed.Handler

/** Both are bodyless POSTs because both change state: opening creates a row, claiming is a write. */
@RestController
class DocumentSessionController(
    private val sessions: DocumentSessionService,
    private val roomAccess: RoomAccessService,
) : DocumentSessionApi {
    override suspend fun openDocumentSession(request: OpenDocumentSession.Request): OpenDocumentSession.Response<*> =
        OpenDocumentSession.Response200(
            body = sessions.open(request.path.caseId, request.path.resourceId),
        )

    override suspend fun claimDocumentSeed(request: ClaimDocumentSeed.Request): ClaimDocumentSeed.Response<*> {
        val roomId = documentId(request.path.documentId)
        // Seeding is a write. A READ holder that claims spends the lease delivering frames the
        // relay then drops, which leaves the room empty and claimed — blank for everyone else.
        if (roomAccess.forRoom(roomId) != FormAccess.WRITE) {
            throw AccessDeniedException("Room $roomId is not writable by this user")
        }
        return ClaimDocumentSeed.Response200(body = sessions.claimSeed(roomId))
    }

    /** A document id that is not a UUID names no document, which is the same answer as a refusal. */
    private fun documentId(raw: String): UUID =
        runCatching { UUID.fromString(raw) }
            .getOrElse { throw AccessDeniedException("Document $raw does not exist") }
}
