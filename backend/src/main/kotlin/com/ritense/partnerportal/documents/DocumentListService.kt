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

import com.ritense.partnerportal.api.generated.model.CaseDocumentDto
import com.ritense.partnerportal.api.generated.model.CaseDocumentListDto
import com.ritense.partnerportal.cases.CaseDetailService
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.documents.persistence.PpDocumentRepository
import com.ritense.partnerportal.documents.persistence.PpDocumentVersionRepository
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoRelatedFile
import com.ritense.partnerportal.valtimo.ValtimoResourceContent
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import java.util.UUID

/**
 * The Documenten tab's list, which is Valtimo's `relatedFiles` and nothing else. There is no
 * second source to merge: a file put on the case through Valtimo and a file uploaded in the
 * portal are the same row in the same registry, which is the whole point of the arrangement.
 *
 * What the portal adds on top is the only thing Valtimo has no word for: which of those files is
 * a live document somebody is typing into, which version it has reached, and which are the
 * immutable snapshots of it. Both come out of `pp_document` / `pp_document_version` — two
 * queries per listing — and neither changes who may see what. `editable` is still decided by the
 * file's extension, because extension is all `relatedFiles` carries, with one subtraction: a
 * committed snapshot is never editable, whatever it is called.
 */
@Service
class DocumentListService(
    private val valtimo: ValtimoClient,
    private val caseDetail: CaseDetailService,
    private val props: PartnerPortalProperties,
    private val documents: PpDocumentRepository,
    private val versions: PpDocumentVersionRepository,
) {
    fun list(caseId: String): CaseDocumentListDto {
        caseDetail.requireVisible(caseId)
        return CaseDocumentListDto(documents = rows(caseId))
    }

    /**
     * Valtimo's files for one case, annotated with what the portal knows about them.
     *
     * Every caller below goes through here rather than through [ValtimoClient.caseFiles]
     * directly, so there is exactly one answer to "is this file editable" — otherwise a snapshot
     * would be read-only in the table and openable by URL.
     */
    private fun rows(caseId: String): List<CaseDocumentDto> {
        val known = versionsOn(caseId)
        return valtimo
            .caseFiles(caseId)
            .sortedByDescending { it.createdOn }
            .map { it.toDto(known[it.fileId]) }
    }

    /**
     * resource id → what this file is, for every file on the case the portal has an opinion
     * about. Files it has never been asked to open are simply absent, and read as `concept`.
     */
    private fun versionsOn(caseId: String): Map<String, FileVersion> {
        val caseUuid = runCatching { UUID.fromString(caseId) }.getOrNull() ?: return emptyMap()
        val live = documents.findAllByCaseId(caseUuid)
        if (live.isEmpty()) return emptyMap()

        val snapshots =
            versions
                .findAllByDocumentIdIn(live.map { it.id })
                .associate { it.valtimoResourceId to FileVersion(it.version, snapshot = true) }

        return live.associate { it.valtimoResourceId to FileVersion(it.committedVersion, snapshot = false) } +
            snapshots
    }

    /**
     * The bytes, with the case-scoped check Valtimo does not perform.
     *
     * `GET /api/v1/resource/{id}` applies no PBAC: a resource id is enough for any authenticated
     * Valtimo user to resolve it. So this asserts twice — that the caller may see the case, and
     * that the resource is actually one of that case's files — before fetching anything. Without
     * the second assertion the portal would happily serve any file in the system to anyone
     * holding one case id and one guessed resource id. This is a security requirement, not an
     * optimisation.
     */
    fun download(
        caseId: String,
        resourceId: String,
    ): ValtimoResourceContent {
        caseDetail.requireVisible(caseId)
        valtimo.caseFiles(caseId).firstOrNull { it.fileId == resourceId }
            ?: throw AccessDeniedException("Resource $resourceId is not attached to case $caseId")
        return valtimo.resourceBytes(resourceId)
    }

    /**
     * The same two assertions as [download], plus one: the portal can actually open this file.
     *
     * "Editable" is this portal's word, not Valtimo's — it means the live working copy is a CRDT
     * the browser can render, which the extension decides. Asking for an editing session on a PDF
     * is refused rather than quietly answered with an empty document, because an empty document
     * is what the user would then save over their file.
     */
    fun requireEditable(
        caseId: String,
        resourceId: String,
    ): CaseDocumentDto {
        caseDetail.requireVisible(caseId)
        val file =
            rows(caseId).firstOrNull { it.resourceId == resourceId }
                ?: throw AccessDeniedException("Resource $resourceId is not attached to case $caseId")
        if (!file.editable) {
            throw AccessDeniedException("Resource $resourceId is not an editable document")
        }
        return file
    }

    /**
     * One row, re-read from the registry after a write.
     *
     * [DocumentUploadService] could assemble this from what it just sent, but `createdOn` and
     * `createdBy` are Valtimo's to decide, and a row the table shows should be the row the
     * registry holds. No visibility check here: the only caller has already made one, and this
     * is not reachable from a controller.
     */
    internal fun row(
        caseId: String,
        resourceId: String,
    ): CaseDocumentDto =
        rows(caseId).firstOrNull { it.resourceId == resourceId }
            ?: error("Resource $resourceId was attached to case $caseId but is not in its relatedFiles")

    private fun ValtimoRelatedFile.toDto(version: FileVersion?): CaseDocumentDto =
        CaseDocumentDto(
            resourceId = fileId,
            naam = fileName,
            editable =
                version?.snapshot != true &&
                    fileName.substringAfterLast('.', "").lowercase() in props.documents.editableExtensions,
            versie = version?.label ?: CONCEPT_VERSION,
            gewijzigdDoor = createdBy.orEmpty(),
            datum = createdOn.orEmpty(),
        )

    /**
     * What the portal knows about one file: which version it is or has reached, and whether it is
     * a snapshot — because a snapshot is immutable by definition and opening an editing session
     * on one would quietly contradict the word "vastgelegd".
     */
    private data class FileVersion(
        val version: Int,
        val snapshot: Boolean,
    ) {
        /** `1.0`, `2.0` — one integer per commit, as decided; `concept` until the first one. */
        val label: String get() = if (version > 0) "$version.0" else CONCEPT_VERSION
    }

    companion object {
        /** A document nobody has committed yet. The column says so rather than inventing a number. */
        const val CONCEPT_VERSION = "concept"
    }
}
