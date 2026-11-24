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
 * **The bytes come from the browser**, because the server never parses document content — which
 * is what lets a Kotlin backend relay a CRDT it cannot read. The editor serializes itself and
 * converts the result back out to the document's own file type on the way here. The caller is
 * trusted for the content of a document they can already type into freely, and for nothing else.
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
) {
    /**
     * The names come from Valtimo's file list for the case, joined on each version's resource id —
     * one `caseFiles` call, the join the Documenten tab already performs in the other direction.
     * No column and no migration: the registry holds the name, so the portal asks it.
     */
    @Transactional(readOnly = true)
    fun list(documentId: UUID): DocumentVersionListDto {
        val document = document(documentId)
        val caseId = document.caseId.toString()
        caseDetail.requireVisible(caseId)
        val names = documentList.names(caseId)
        return DocumentVersionListDto(
            versions =
                versions
                    .findAllByDocumentIdOrderByVersionAsc(documentId)
                    .map { it.toDto(names[it.valtimoResourceId].orEmpty()) },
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
        bytes: ByteArray,
    ): DocumentVersionDto {
        val document = document(documentId)
        val caseId = document.caseId.toString()
        caseDetail.requireVisible(caseId)

        val next = document.committedVersion + 1
        val liveFile = documentList.row(caseId, checkNotNull(document.valtimoResourceId))
        val committedBy = currentUsername()
        val committedOn = Instant.now()

        val name = snapshotName(liveFile.naam, next)
        val resourceId = uploads.store(caseId, name, bytes)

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
        // The name is the one just registered rather than one read back: Valtimo has it under
        // exactly this name, and re-reading `relatedFiles` for a string we chose would be a
        // third call for nothing.
        return saved.toDto(name)
    }

    /**
     * `Risicoprofiel medicijn X.docx` → `Risicoprofiel medicijn X v1.docx`. The live file's own
     * extension, because the browser converted the editor back out to exactly that type: the
     * dossier's permanent record of a Word document has to be openable as a Word document.
     *
     * The extension-less branch is unreachable in practice — a file with no extension is never
     * editable, so it can never be opened in the editor and never committed — but Valtimo rejects
     * a key with no extension at registration, so it stays defensive rather than leaning on that.
     */
    private fun snapshotName(
        liveName: String,
        version: Int,
    ): String {
        val base = liveName.substringBeforeLast('.', liveName)
        val extension = liveName.substringAfterLast('.', "")
        return if (extension.isEmpty()) "$base v$version" else "$base v$version.$extension"
    }

    /** A compartment room is refused like an invisible case: telling them apart confirms which ids exist. */
    private fun document(documentId: UUID): PpRoom =
        documents
            .findById(documentId)
            .orElse(null)
            ?.takeIf { it.kind == PpRoom.KIND_DOCUMENT }
            ?: throw AccessDeniedException("Document $documentId does not exist")

    /**
     * [fileName] is the snapshot's own name in Valtimo, which is what tells a reader the format of
     * the bytes it is about to fetch — the live document's name would mislabel every version
     * committed before a version kept its document's type. Empty when the resource has left the
     * case, which is the honest answer rather than a guess.
     */
    private fun PpDocumentVersion.toDto(fileName: String) =
        DocumentVersionDto(
            version = version.toLong(),
            resourceId = valtimoResourceId,
            fileName = fileName,
            createdBy = createdBy,
            createdOn = createdOn.toString(),
        )

    private fun currentUsername(): String = CurrentUser.username()

    companion object {
        private val logger = KotlinLogging.logger {}
    }
}
