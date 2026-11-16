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

class DocumentListServiceTest {
    private val valtimo: ValtimoClient = mock()
    private val caseDetail: CaseDetailService = mock()
    private lateinit var service: DocumentListService

    private val caseId = "a93c63fa-a9f4-4f48-b7ac-63d03a046ee5"

    /**
     * Recorded from the running stack by `scripts/check-files.sh` — these are the only five
     * fields a `relatedFiles` entry has. Note the absence of any `modified*` pair.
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

    @BeforeEach
    fun setUp() {
        service = DocumentListService(valtimo, caseDetail, testProperties())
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

    @Test
    fun `a case the user cannot see never reaches Valtimo's file list`() {
        whenever(caseDetail.requireVisible(caseId)).thenThrow(AccessDeniedException("denied"))

        shouldThrow<AccessDeniedException> { service.list(caseId) }
        verify(valtimo, never()).caseFiles(caseId)
    }

    @Test
    fun `downloading a resource that is not attached to this case is denied`() {
        whenever(valtimo.caseFiles(caseId)).thenReturn(listOf(docx))

        // The resource id is a real one, just not this case's — which is exactly the request
        // GET /api/v1/resource/{id} would happily serve, since it applies no PBAC of its own.
        shouldThrow<AccessDeniedException> { service.download(caseId, pdf.fileId) }
        verify(valtimo, never()).resourceBytes(pdf.fileId)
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
