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
import com.ritense.partnerportal.documents.persistence.PpDocumentVersionRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoRelatedFile
import com.ritense.partnerportal.valtimo.ValtimoResourceContent
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import java.util.UUID

/**
 * The Documenten tab's list, which is Valtimo's `relatedFiles` and nothing else: a file put on the
 * case through Valtimo and a file uploaded in the portal are the same row in the same registry.
 *
 * What the portal adds is what Valtimo has no word for — which files are live documents, which
 * version they have reached, and which are immutable snapshots. None of it changes who may see
 * what. `editable` is decided by extension, with one subtraction: a snapshot is never editable.
 */
@Service
class DocumentListService(
    private val valtimo: ValtimoClient,
    private val caseDetail: CaseDetailService,
    private val props: PartnerPortalProperties,
    private val documents: PpRoomRepository,
    private val versions: PpDocumentVersionRepository,
) {
    fun list(caseId: String): CaseDocumentListDto {
        caseDetail.requireVisible(caseId)
        return CaseDocumentListDto(documents = rows(caseId))
    }

    /**
     * Valtimo's files for one case, annotated with what the portal knows about them. Callers go
     * through here rather than [ValtimoClient.caseFiles] so there is one answer to "is this
     * editable" — otherwise a snapshot would be read-only in the table and openable by URL.
     */
    private fun rows(caseId: String): List<CaseDocumentDto> {
        val known = versionsOn(caseId)
        return valtimo
            .caseFiles(caseId)
            .sortedByDescending { it.createdOn }
            .map { it.toDto(known[it.fileId]) }
    }

    /** Files the portal has never been asked to open are absent, and read as `concept`. */
    private fun versionsOn(caseId: String): Map<String, FileVersion> {
        val caseUuid = runCatching { UUID.fromString(caseId) }.getOrNull() ?: return emptyMap()
        // Document rooms only: a compartment room is on the same case but has no file behind it.
        val live = documents.findAllByCaseIdAndKind(caseUuid, PpRoom.KIND_DOCUMENT)
        if (live.isEmpty()) return emptyMap()

        val snapshots =
            versions
                .findAllByDocumentIdIn(live.map { it.id })
                .associate { it.valtimoResourceId to FileVersion(it.version, snapshot = true) }

        return live
            .mapNotNull { room ->
                room.valtimoResourceId?.let { it to FileVersion(room.committedVersion, snapshot = false) }
            }.toMap() + snapshots
    }

    /**
     * The bytes, with the case-scoped check Valtimo does not perform. `GET /api/v1/resource/{id}`
     * applies no PBAC, so without the second assertion here the portal would serve any file in the
     * system to anyone holding one case id and one guessed resource id.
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
     * The same two assertions as [download], plus one: the portal can open this file type. An
     * editing session on a PDF is refused rather than answered with an empty document, which is
     * what the user would then commit over their file.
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
     * The case's file names by resource id, for a caller that holds ids and needs names — the
     * same `relatedFiles` call [rows] makes, without the portal's annotations, because a snapshot
     * needs only its own name. A resource that has left the case is simply absent: its download
     * already refuses, so an answer for it would be a promise nothing else keeps.
     *
     * Visibility is the caller's to assert, as with [row]; this is not reachable from a controller.
     */
    internal fun names(caseId: String): Map<String, String> = valtimo.caseFiles(caseId).associate { it.fileId to it.fileName }

    /**
     * One row, re-read from the registry after a write rather than assembled from what was sent:
     * `createdOn` and `createdBy` are Valtimo's to decide. The only caller has already checked
     * visibility, and this is not reachable from a controller.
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
     * Which version a file is or has reached, and whether it is a snapshot — snapshots are
     * immutable, so opening an editing session on one would contradict the word "vastgelegd".
     */
    private data class FileVersion(
        val version: Int,
        val snapshot: Boolean,
    ) {
        /** One integer per commit, displayed `1.0`, `2.0`. */
        val label: String get() = if (version > 0) "$version.0" else CONCEPT_VERSION
    }

    companion object {
        const val CONCEPT_VERSION = "concept"
    }
}
