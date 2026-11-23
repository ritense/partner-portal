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
import com.ritense.partnerportal.documents.pdf.GotenbergClient
import com.ritense.partnerportal.documents.persistence.PpDocumentVersion
import com.ritense.partnerportal.documents.persistence.PpDocumentVersionRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/**
 * `Versie vastleggen`: the one moment a live document becomes something Valtimo holds. The
 * snapshot is registered and attached exactly as an upload is, so it appears in `relatedFiles`
 * and to an internal user reading the case through Valtimo's own API.
 *
 * **The HTML comes from the browser**, because the server never parses document content — which
 * is what lets a Kotlin backend relay a CRDT it cannot read. The caller is trusted for the
 * content of a document they can already type into freely, and for nothing else.
 *
 * **The register and attach run under the committing user's own token**, so a user taken off the
 * case while typing in a not-yet-re-checked room has their commit refused by Valtimo's PBAC.
 * That is the backstop the socket's periodic re-authorization leans on.
 */
@Service
class DocumentVersionService(
    private val documents: PpRoomRepository,
    private val versions: PpDocumentVersionRepository,
    private val caseDetail: CaseDetailService,
    private val documentList: DocumentListService,
    private val uploads: DocumentUploadService,
    private val gotenberg: GotenbergClient,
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
     * Valtimo first, this database second, and the order is the contract: a refusal must leave no
     * row behind, or the portal shows a version number pointing at a snapshot nobody can read.
     * Failing this way round leaves only the orphaned resource the upload path already documents.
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
        val liveFile = documentList.row(caseId, checkNotNull(document.valtimoResourceId))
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
        storePdfA(caseId, liveFile.naam, next, html)
        return saved.toDto()
    }

    /**
     * The same version as PDF/A, the copy nobody edits (A55). Best effort and after the rows: the
     * HTML is the version, so a Gotenberg that is down or slow costs the PDF and nothing else.
     */
    private fun storePdfA(
        caseId: String,
        liveName: String,
        version: Int,
        html: String,
    ) {
        if (!gotenberg.enabled) return
        runCatching { uploads.store(caseId, snapshotName(liveName, version, "pdf"), gotenberg.htmlToPdfA(html)) }
            .onFailure { logger.warn(it) { "No PDF/A for version $version of '$liveName': ${it.message}" } }
    }

    /**
     * `Risicoprofiel medicijn X.docx` → `Risicoprofiel medicijn X v1.html`. HTML because that is
     * what the bytes are; writing `.docx` back would need an HTML→OOXML converter on the JVM.
     */
    private fun snapshotName(
        liveName: String,
        version: Int,
        extension: String = "html",
    ): String = "${liveName.substringBeforeLast('.', liveName)} v$version.$extension"

    /** A compartment room is refused like an invisible case: telling them apart confirms which ids exist. */
    private fun document(documentId: UUID): PpRoom =
        documents
            .findById(documentId)
            .orElse(null)
            ?.takeIf { it.kind == PpRoom.KIND_DOCUMENT }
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
