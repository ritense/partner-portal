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
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoRelatedFile
import com.ritense.partnerportal.valtimo.ValtimoResourceContent
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service

/**
 * The Documenten tab's list, which is Valtimo's `relatedFiles` and nothing else. There is no
 * second source to merge: a file put on the case through Valtimo and a file uploaded in the
 * portal are the same row in the same registry, which is the whole point of the arrangement.
 *
 * Two fields are placeholders by design, not oversights. `versie` reads `concept` for every file
 * until Phase 6 gives a document a committed version to report, and `editable` is decided by the
 * file's extension, because extension is all `relatedFiles` carries.
 */
@Service
class DocumentListService(
    private val valtimo: ValtimoClient,
    private val caseDetail: CaseDetailService,
    private val props: PartnerPortalProperties,
) {
    fun list(caseId: String): CaseDocumentListDto {
        caseDetail.requireVisible(caseId)
        return CaseDocumentListDto(
            documents =
                valtimo
                    .caseFiles(caseId)
                    .sortedByDescending { it.createdOn }
                    .map { it.toDto() },
        )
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
            valtimo.caseFiles(caseId).firstOrNull { it.fileId == resourceId }?.toDto()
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
        valtimo.caseFiles(caseId).firstOrNull { it.fileId == resourceId }?.toDto()
            ?: error("Resource $resourceId was attached to case $caseId but is not in its relatedFiles")

    private fun ValtimoRelatedFile.toDto(): CaseDocumentDto =
        CaseDocumentDto(
            resourceId = fileId,
            naam = fileName,
            editable = fileName.substringAfterLast('.', "").lowercase() in props.documents.editableExtensions,
            versie = CONCEPT_VERSION,
            gewijzigdDoor = createdBy.orEmpty(),
            datum = createdOn.orEmpty(),
        )

    companion object {
        /** No document has a committed version before Phase 6; the column says so rather than lying. */
        const val CONCEPT_VERSION = "concept"
    }
}
