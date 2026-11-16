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

import com.ritense.partnerportal.api.generated.model.DocumentVersionDto
import com.ritense.partnerportal.api.generated.model.DocumentVersionListDto
import com.ritense.partnerportal.cases.CaseDetailService
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.documents.persistence.PpDocument
import com.ritense.partnerportal.documents.persistence.PpDocumentRepository
import com.ritense.partnerportal.documents.persistence.PpDocumentVersion
import com.ritense.partnerportal.documents.persistence.PpDocumentVersionRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/**
 * `Versie vastleggen`: the one moment a live document becomes something Valtimo holds.
 *
 * Everything else about an editing session is portal-private — the CRDT log, the room, the
 * presence — and that is the price of having collaborative editing at all, since Valtimo has no
 * CRDT at any version. A committed version is how the agreed text leaves that private space: it
 * is registered and attached exactly as an upload is, so it appears in `relatedFiles`, in the
 * Documenten tab, and to an internal user reading the case through Valtimo's own API.
 *
 * Two properties are worth naming because they are the design rather than the implementation.
 *
 * **The HTML comes from the browser.** The server never parses document content — that is what
 * lets a Kotlin backend relay a CRDT it cannot read — so it cannot serialize one either. The
 * editor posts what it rendered. The cost is that this endpoint trusts the caller for the
 * *content* of a snapshot of a document they can already type into freely, which is no new
 * authority; it does not trust them for anything else.
 *
 * **The register and the attach happen under the committing user's own token**, through the same
 * [DocumentUploadService] the upload uses. So Valtimo applies the same PBAC to a commit as to any
 * other write: somebody taken off the case can still be typing in a room that has not yet been
 * re-checked, and their commit dies here with a 403. That is the backstop the socket's periodic
 * re-authorization leans on, and the reason this is not done with a service account.
 */
@Service
class DocumentVersionService(
    private val documents: PpDocumentRepository,
    private val versions: PpDocumentVersionRepository,
    private val caseDetail: CaseDetailService,
    private val documentList: DocumentListService,
    private val uploads: DocumentUploadService,
) {
    @Transactional(readOnly = true)
    fun list(documentId: UUID): DocumentVersionListDto {
        val document = document(documentId)
        caseDetail.requireVisible(document.caseId.toString())
        return DocumentVersionListDto(
            versions = versions.findAllByDocumentIdOrderByVersionAsc(documentId).map { it.toDto() },
        )
    }

    /**
     * Valtimo first, this database second, and the order is the contract.
     *
     * A refusal from Valtimo — the lapsed-user case above, or a case that has gone — has to leave
     * no row behind, or the portal would show a version number pointing at a snapshot nobody can
     * read. Writing the registry first means the only thing a failure can leave is an orphaned
     * resource, which is the garbage the upload path already documents and which is invisible in
     * both UIs. The reverse order would leave a lie in a table instead.
     */
    @Transactional
    fun commit(
        documentId: UUID,
        html: String,
    ): DocumentVersionDto {
        val document = document(documentId)
        val caseId = document.caseId.toString()
        caseDetail.requireVisible(caseId)

        val next = document.committedVersion + 1
        val liveFile = documentList.row(caseId, document.valtimoResourceId)
        val committedBy = currentUsername()
        val committedOn = Instant.now()

        val resourceId = uploads.store(caseId, snapshotName(liveFile.naam, next), html.toByteArray(Charsets.UTF_8))

        if (documents.commitVersion(documentId, next, committedBy, committedOn) == 0) {
            throw VersionAlreadyCommittedException(documentId, next)
        }

        val saved =
            versions.saveAndFlush(
                PpDocumentVersion(
                    id = UUID.randomUUID(),
                    documentId = documentId,
                    version = next,
                    valtimoResourceId = resourceId,
                    createdBy = committedBy,
                    createdOn = committedOn,
                ),
            )

        logger.info { "Committed version $next of document $documentId as resource $resourceId" }
        return saved.toDto()
    }

    /**
     * `Risicoprofiel medicijn X.docx` → `Risicoprofiel medicijn X v1.html`.
     *
     * HTML rather than the original extension because that is genuinely what the bytes are: the
     * editor's own serialization, which mammoth's import has already flattened out of Word's
     * shape. Writing a `.docx` back would need an HTML→OOXML converter on the JVM for a file
     * nobody asked to round-trip — see the design discussion's "no .docx export".
     */
    private fun snapshotName(
        liveName: String,
        version: Int,
    ): String = "${liveName.substringBeforeLast('.', liveName)} v$version.html"

    private fun document(documentId: UUID): PpDocument =
        documents.findById(documentId).orElse(null)
            // The same answer a document on a case they cannot see gets: there is nothing here
            // for you. Distinguishing the two would confirm which document ids exist.
            ?: throw AccessDeniedException("Document $documentId does not exist")

    private fun PpDocumentVersion.toDto() =
        DocumentVersionDto(
            version = version.toLong(),
            resourceId = valtimoResourceId,
            createdBy = createdBy,
            createdOn = createdOn.toString(),
        )

    private fun currentUsername(): String = CurrentUser.username()

    companion object {
        private val logger = KotlinLogging.logger {}
    }
}
