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

import com.ritense.partnerportal.api.generated.endpoint.CommitDocumentVersion
import com.ritense.partnerportal.api.generated.endpoint.ListDocumentVersions
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

interface DocumentVersionApi :
    ListDocumentVersions.Handler,
    CommitDocumentVersion.Handler

/**
 * The version dropdown's read, and the button that fills it.
 *
 * Unlike the upload, both of these fit in the contract: the body is HTML in a JSON field rather
 * than bytes on the wire, so Wirespec's hard-coded `application/json` is the right content type
 * for once. A snapshot's *bytes* are read back through the ordinary download endpoint, because a
 * committed version is a file on the case like any other.
 */
@RestController
class DocumentVersionController(
    private val versions: DocumentVersionService,
) : DocumentVersionApi {
    override suspend fun listDocumentVersions(request: ListDocumentVersions.Request): ListDocumentVersions.Response<*> =
        ListDocumentVersions.Response200(body = versions.list(documentId(request.path.documentId)))

    override suspend fun commitDocumentVersion(request: CommitDocumentVersion.Request): CommitDocumentVersion.Response<*> =
        CommitDocumentVersion.Response201(
            body = versions.commit(documentId(request.path.documentId), request.body.html),
        )

    /** A document id that is not a UUID names no document, which is the same answer as a refusal. */
    private fun documentId(raw: String): UUID =
        runCatching { UUID.fromString(raw) }
            .getOrElse { throw AccessDeniedException("Document $raw does not exist") }
}
