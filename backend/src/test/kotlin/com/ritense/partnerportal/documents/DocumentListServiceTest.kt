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

import com.ritense.partnerportal.cases.CaseDetailService
import com.ritense.partnerportal.cases.testProperties
import com.ritense.partnerportal.documents.persistence.PpDocumentVersion
import com.ritense.partnerportal.documents.persistence.PpDocumentVersionRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoRelatedFile
import com.ritense.partnerportal.valtimo.ValtimoResourceContent
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.security.access.AccessDeniedException
import java.time.Instant
import java.util.UUID

class DocumentListServiceTest {
    private val valtimo: ValtimoClient = mock()
    private val caseDetail: CaseDetailService = mock()
    private val documents: PpRoomRepository = mock()
    private val versions: PpDocumentVersionRepository = mock()
    private lateinit var service: DocumentListService

    private val caseId = "a93c63fa-a9f4-4f48-b7ac-63d03a046ee5"
    private val documentId = UUID.fromString("2c1e3b8a-1f8a-4f52-9c5f-6e2f0a31bb11")

    /**
     * Recorded from the running stack by `scripts/check-files.sh` — these are the only five
     * fields a `relatedFiles` entry has.
     */
    private val docx =
        ValtimoRelatedFile(
            fileId = "44d42c58-c5e2-47e1-bc20-858b91442571",
            fileName = "Risicoprofiel medicijn X.docx",
            sizeInBytes = 3321,
            createdOn = "2026-11-16T15:39:46.840Z",
            createdBy = "j.jansen@farmabv.nl",
        )
    private val pdf =
        ValtimoRelatedFile(
            fileId = "b267b532-ed92-4258-94c0-5f3306f47c1b",
            fileName = "Ontvangstbevestiging.pdf",
            sizeInBytes = 1786,
            createdOn = "2026-11-16T15:39:46.622Z",
            createdBy = "admin@example.com",
        )

    private val snapshot =
        ValtimoRelatedFile(
            fileId = "5f0a9a1e-1d2b-4c3d-8e4f-7a6b5c4d3e2f",
            fileName = "Risicoprofiel medicijn X v1.html",
            sizeInBytes = 812,
            createdOn = "2026-11-16T16:02:11.004Z",
            createdBy = "j.jansen@farmabv.nl",
        )

    private fun live(committedVersion: Int) =
        PpRoom(
            id = documentId,
            caseId = UUID.fromString(caseId),
            kind = PpRoom.KIND_DOCUMENT,
            valtimoResourceId = docx.fileId,
            createdBy = "j.jansen@farmabv.nl",
            createdOn = Instant.parse("2026-11-16T15:39:46.840Z"),
            committedVersion = committedVersion,
        )

    @BeforeEach
    fun setUp() {
        service = DocumentListService(valtimo, caseDetail, testProperties(), documents, versions)
        whenever(caseDetail.requireVisible(caseId)).thenReturn(ValtimoCaseRow(id = caseId))
    }

    @Test
    fun `maps a recorded relatedFiles payload onto the tab's columns`() {
        whenever(valtimo.caseFiles(caseId)).thenReturn(listOf(pdf, docx))

        val documents = service.list(caseId).documents

        // Newest first, so an upload appears at the top of the table.
        documents.map { it.naam } shouldContainExactly
            listOf("Risicoprofiel medicijn X.docx", "Ontvangstbevestiging.pdf")

        val first = documents.first()
        first.resourceId shouldBe docx.fileId
        first.editable shouldBe true
        first.versie shouldBe "concept"
        // There is no modifiedBy/modifiedOn in the payload: these columns read the created pair.
        first.gewijzigdDoor shouldBe "j.jansen@farmabv.nl"
        first.datum shouldBe "2026-11-16T15:39:46.840Z"
    }

    @Test
    fun `editability is decided by extension, case-insensitively`() {
        whenever(valtimo.caseFiles(caseId)).thenReturn(
            listOf(
                docx.copy(fileName = "Dossier.DOCX"),
                pdf,
                pdf.copy(fileId = "no-extension", fileName = "Leesmij"),
            ),
        )

        service.list(caseId).documents.map { it.editable } shouldContainExactly listOf(true, false, false)
    }

    /**
     * The types that came off the editable list. `doc`, `odt` and `rtf` were never readable — a
     * binary file was UTF-8-decoded into paragraphs of mojibake — and `md` reads fine but cannot
     * be written back. A committed version keeps its document's own file type, so a type the
     * browser cannot write is a type nobody may edit.
     */
    @Test
    fun `a type the portal cannot write back is read-only`() {
        whenever(valtimo.caseFiles(caseId)).thenReturn(
            listOf(
                docx,
                pdf.copy(fileId = "text", fileName = "Notitie.txt"),
                pdf.copy(fileId = "markdown", fileName = "Leesmij.md"),
                pdf.copy(fileId = "word97", fileName = "Oud.doc"),
                pdf.copy(fileId = "opendocument", fileName = "Rapport.odt"),
                pdf.copy(fileId = "richtext", fileName = "Brief.rtf"),
            ),
        )

        service.list(caseId).documents.associate { it.naam to it.editable } shouldBe
            mapOf(
                "Risicoprofiel medicijn X.docx" to true,
                "Notitie.txt" to true,
                "Leesmij.md" to false,
                "Oud.doc" to false,
                "Rapport.odt" to false,
                "Brief.rtf" to false,
            )
    }

    @Test
    fun `a case the user cannot see never reaches Valtimo's file list`() {
        whenever(caseDetail.requireVisible(caseId)).thenThrow(AccessDeniedException("denied"))

        shouldThrow<AccessDeniedException> { service.list(caseId) }
        verify(valtimo, never()).caseFiles(caseId)
    }

    @Test
    fun `downloading a resource that is not attached to this case is denied`() {
        whenever(valtimo.caseFiles(caseId)).thenReturn(listOf(docx))

        // A real resource id, just not this case's — exactly the request Valtimo's
        // GET /api/v1/resource/{id} would happily serve, since it applies no PBAC of its own.
        shouldThrow<AccessDeniedException> { service.download(caseId, pdf.fileId) }
        verify(valtimo, never()).resourceBytes(pdf.fileId)
    }

    @Test
    fun `a document with a committed version reports it, and the concept label is gone`() {
        whenever(valtimo.caseFiles(caseId)).thenReturn(listOf(docx))
        whenever(
            documents.findAllByCaseIdAndKind(UUID.fromString(caseId), PpRoom.KIND_DOCUMENT),
        ).thenReturn(listOf(live(committedVersion = 2)))

        service
            .list(caseId)
            .documents
            .single()
            .versie shouldBe "2.0"
    }

    @Test
    fun `a committed snapshot is listed as its own version and is never editable`() {
        // A snapshot is an .html file and html is an editable extension, so without the portal's
        // own record of what it is, clicking it would open an editing session on something
        // "vastgelegd" promises will not change.
        whenever(valtimo.caseFiles(caseId)).thenReturn(listOf(docx, snapshot))
        whenever(
            documents.findAllByCaseIdAndKind(UUID.fromString(caseId), PpRoom.KIND_DOCUMENT),
        ).thenReturn(listOf(live(committedVersion = 1)))
        whenever(versions.findAllByDocumentIdIn(listOf(documentId))).thenReturn(
            listOf(
                PpDocumentVersion(
                    id = UUID.randomUUID(),
                    documentId = documentId,
                    version = 1,
                    valtimoResourceId = snapshot.fileId,
                    createdBy = "j.jansen@farmabv.nl",
                    createdOn = Instant.parse("2026-11-16T16:02:11.004Z"),
                ),
            ),
        )

        val rows = service.list(caseId).documents.associateBy { it.resourceId }

        rows.getValue(snapshot.fileId).editable shouldBe false
        rows.getValue(snapshot.fileId).versie shouldBe "1.0"
        rows.getValue(docx.fileId).editable shouldBe true

        // And the same answer through the editor's own door, not just in the table.
        shouldThrow<AccessDeniedException> { service.requireEditable(caseId, snapshot.fileId) }
    }

    @Test
    fun `downloading a resource attached to this case fetches it`() {
        whenever(valtimo.caseFiles(caseId)).thenReturn(listOf(docx))
        whenever(valtimo.resourceBytes(docx.fileId))
            .thenReturn(ValtimoResourceContent(fileName = docx.fileName, bytes = byteArrayOf(1, 2, 3)))

        val content = service.download(caseId, docx.fileId)

        content.fileName shouldBe "Risicoprofiel medicijn X.docx"
        content.bytes.size shouldBe 3
    }
}
