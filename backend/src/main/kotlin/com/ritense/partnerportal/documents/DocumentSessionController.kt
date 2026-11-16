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
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

interface DocumentSessionApi :
    OpenDocumentSession.Handler,
    ClaimDocumentSeed.Handler

/**
 * The REST half of opening a document. Both of these are POSTs with no body and both change state,
 * which is why they are POSTs: opening creates a row the first time, and claiming is the write
 * whose whole purpose is that exactly one caller wins it.
 */
@RestController
class DocumentSessionController(
    private val sessions: DocumentSessionService,
) : DocumentSessionApi {
    override suspend fun openDocumentSession(request: OpenDocumentSession.Request): OpenDocumentSession.Response<*> =
        OpenDocumentSession.Response200(
            body = sessions.open(request.path.caseId, request.path.resourceId),
        )

    override suspend fun claimDocumentSeed(request: ClaimDocumentSeed.Request): ClaimDocumentSeed.Response<*> =
        ClaimDocumentSeed.Response200(body = sessions.claimSeed(documentId(request.path.documentId)))

    /** A document id that is not a UUID names no document, which is the same answer as a refusal. */
    private fun documentId(raw: String): UUID =
        runCatching { UUID.fromString(raw) }
            .getOrElse { throw AccessDeniedException("Document $raw does not exist") }
}
