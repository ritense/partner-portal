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
import com.ritense.partnerportal.cases.CaseDetailService
import com.ritense.partnerportal.documents.persistence.PpDocumentVersion
import com.ritense.partnerportal.documents.persistence.PpDocumentVersionRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.exceptions.AppExceptionHandler
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClientResponseException
import java.time.Instant
import java.util.Optional
import java.util.UUID

/**
 * `Versie vastleggen`, with Valtimo and the database mocked out. The ordering is what is under
 * test: the snapshot reaches Valtimo first and the portal's own rows are written only once it
 * has, so a refusal there leaves no version number pointing at a file that was never registered.
 */
class DocumentVersionServiceTest {
    private val documents: PpRoomRepository = mock()
    private val versions: PpDocumentVersionRepository = mock()
    private val caseDetail: CaseDetailService = mock()
    private val documentList: DocumentListService = mock()
    private val uploads: DocumentUploadService = mock()
    private val exceptionHandler = AppExceptionHandler()
    private lateinit var service: DocumentVersionService

    private val caseId = UUID.fromString("a93c63fa-a9f4-4f48-b7ac-63d03a046ee5")
    private val resourceId = "44d42c58-c5e2-47e1-bc20-858b91442571"
    private val documentId = UUID.fromString("2c1e3b8a-1f8a-4f52-9c5f-6e2f0a31bb11")
    private val snapshotId = "5f0a9a1e-1d2b-4c3d-8e4f-7a6b5c4d3e2f"
    private val html = "<h1>Risicoprofiel</h1><p>Eerste bevinding.</p>"

    private val liveFile =
        CaseDocumentDto(
            resourceId = resourceId,
            naam = "Risicoprofiel medicijn X.docx",
            editable = true,
            versie = "concept",
            gewijzigdDoor = "j.jansen@farmabv.nl",
            datum = "2026-11-16T15:39:46.840Z",
        )

    private fun snapshot(version: Int = 1) =
        PpDocumentVersion(
            id = UUID.fromString("3b9f4c21-6de8-4a7b-9f3c-2d1e8a7b6c5d"),
            documentId = documentId,
            version = version,
            valtimoResourceId = snapshotId,
            createdBy = "j.jansen@farmabv.nl",
            createdOn = Instant.parse("2026-11-16T15:41:02.117Z"),
        )

    private fun document(committedVersion: Int = 0) =
        PpRoom(
            id = documentId,
            caseId = caseId,
            kind = PpRoom.KIND_DOCUMENT,
            valtimoResourceId = resourceId,
            createdBy = "j.jansen@farmabv.nl",
            createdOn = Instant.parse("2026-11-16T15:39:46.840Z"),
            committedVersion = committedVersion,
        )

    @BeforeEach
    fun setUp() {
        service = DocumentVersionService(documents, versions, caseDetail, documentList, uploads)
        whenever(caseDetail.requireVisible(caseId.toString())).thenReturn(ValtimoCaseRow(id = caseId.toString()))
        whenever(documentList.row(caseId.toString(), resourceId)).thenReturn(liveFile)
        whenever(uploads.store(eq(caseId.toString()), any(), any())).thenReturn(snapshotId)
        whenever(documents.commitVersion(eq(documentId), any(), any(), any())).thenReturn(1)
        whenever(versions.saveAndFlush(any())).thenAnswer { it.arguments[0] }
    }

    @Test
    fun `the first commit is version 1, registered on the case as its own file`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.of(document(committedVersion = 0)))

        val committed = service.commit(documentId, html)

        committed.version shouldBe 1L
        // A file on the case, which is what makes a committed version visible to an internal user
        // reading the case through Valtimo rather than through the portal.
        committed.resourceId shouldBe snapshotId
        // The name it was just registered under, so the version is readable without a second list.
        committed.fileName shouldBe "Risicoprofiel medicijn X v1.html"

        argumentCaptor<String>().apply {
            verify(uploads).store(eq(caseId.toString()), capture(), eq(html.toByteArray()))
            firstValue shouldBe "Risicoprofiel medicijn X v1.html"
        }
    }

    @Test
    fun `the second commit is version 2`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.of(document(committedVersion = 1)))

        service.commit(documentId, html).version shouldBe 2L

        verify(documents).commitVersion(eq(documentId), eq(2), any(), any())
        argumentCaptor<PpDocumentVersion>().apply {
            verify(versions).saveAndFlush(capture())
            firstValue.version shouldBe 2
            firstValue.valtimoResourceId shouldBe snapshotId
        }
    }

    @Test
    fun `Valtimo refusing the snapshot is a 403 here, and leaves no version behind`() {
        // The lapsed partner: still in a room that has not been re-checked, typing into a case
        // they are no longer on. Valtimo's PBAC on the attach is the backstop.
        whenever(documents.findById(documentId)).thenReturn(Optional.of(document()))
        doThrow(
            HttpClientErrorException.create(
                HttpStatus.FORBIDDEN,
                HttpStatus.FORBIDDEN.reasonPhrase,
                HttpHeaders.EMPTY,
                """{"detail":"Unauthorized: Reason: Permission denied"}""".toByteArray(),
                null,
            ),
        ).whenever(uploads).store(any(), any(), any())

        val thrown = shouldThrow<RestClientResponseException> { service.commit(documentId, html) }

        exceptionHandler.handleValtimoFailure(thrown).statusCode shouldBe HttpStatus.FORBIDDEN
        verify(documents, never()).commitVersion(any(), any(), any(), any())
        verify(versions, never()).saveAndFlush(any())
    }

    @Test
    fun `losing the race for a version number is a conflict rather than a second version 1`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.of(document()))
        whenever(documents.commitVersion(eq(documentId), any(), any(), any())).thenReturn(0)

        val thrown = shouldThrow<VersionAlreadyCommittedException> { service.commit(documentId, html) }

        exceptionHandler.handleVersionConflict(thrown).statusCode shouldBe HttpStatus.CONFLICT
        verify(versions, never()).saveAndFlush(any())
    }

    @Test
    fun `committing on a case the user cannot see is refused before anything is registered`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.of(document()))
        whenever(caseDetail.requireVisible(caseId.toString())).thenThrow(AccessDeniedException("denied"))

        shouldThrow<AccessDeniedException> { service.commit(documentId, html) }

        verify(uploads, never()).store(any(), any(), any())
    }

    @Test
    fun `a version reports the name of the file it was committed as`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.of(document(committedVersion = 1)))
        whenever(versions.findAllByDocumentIdOrderByVersionAsc(documentId)).thenReturn(listOf(snapshot()))
        whenever(documentList.names(caseId.toString())).thenReturn(
            mapOf(
                resourceId to "Risicoprofiel medicijn X.docx",
                snapshotId to "Risicoprofiel medicijn X v1.html",
            ),
        )

        // The snapshot's own name, not the live document's. The two differ in extension for every
        // version committed before a version kept its document's type, and the reader needs the
        // format of the bytes it is about to fetch rather than of the file they came from.
        val listed = service.list(documentId).versions
        listed.single().fileName shouldBe "Risicoprofiel medicijn X v1.html"
    }

    @Test
    fun `a version whose resource has left the case reports no name`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.of(document(committedVersion = 1)))
        whenever(versions.findAllByDocumentIdOrderByVersionAsc(documentId)).thenReturn(listOf(snapshot()))
        whenever(documentList.names(caseId.toString()))
            .thenReturn(mapOf(resourceId to "Risicoprofiel medicijn X.docx"))

        // An empty name rather than an invented one: the download that would follow it already
        // refuses, because the resource is not among the case's files.
        val listed = service.list(documentId).versions
        listed.single().fileName shouldBe ""
    }

    @Test
    fun `the version list is refused for a document on a case the user cannot see`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.of(document()))
        whenever(caseDetail.requireVisible(caseId.toString())).thenThrow(AccessDeniedException("denied"))

        shouldThrow<AccessDeniedException> { service.list(documentId) }

        verify(versions, never()).findAllByDocumentIdOrderByVersionAsc(any())
    }

    @Test
    fun `a document that does not exist is a refusal, not a 404 that confirms it`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.empty())

        shouldThrow<AccessDeniedException> { service.list(documentId) }
    }
}
