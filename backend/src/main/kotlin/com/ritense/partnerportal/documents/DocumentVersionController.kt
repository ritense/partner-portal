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

import com.ritense.partnerportal.api.generated.endpoint.ListDocumentVersions
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

interface DocumentVersionApi : ListDocumentVersions.Handler

/**
 * Only the list fits in the contract. The commit carries the snapshot's bytes, which Wirespec
 * cannot express, so it is hand-written in [DocumentVersionBinaryController] on this same path one
 * method along — Spring resolves the two by method. A snapshot's bytes are read back through the
 * download endpoint either way, because a committed version is a file on the case like any other.
 */
@RestController
class DocumentVersionController(
    private val versions: DocumentVersionService,
) : DocumentVersionApi {
    override suspend fun listDocumentVersions(request: ListDocumentVersions.Request): ListDocumentVersions.Response<*> =
        ListDocumentVersions.Response200(body = versions.list(documentId(request.path.documentId)))
}

/**
 * A document id that is not a UUID names no document, which is the same answer as a refusal.
 * Shared with the commit, which parses the same path variable out of a hand-written mapping.
 */
internal fun documentId(raw: String): UUID =
    runCatching { UUID.fromString(raw) }
        .getOrElse { throw AccessDeniedException("Document $raw does not exist") }
