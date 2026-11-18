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
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.access.AccessDeniedException
import java.time.Duration
import java.time.Instant
import java.util.Optional
import java.util.UUID

class DocumentSessionServiceTest {
    private val documents: PpRoomRepository = mock()
    private val updates: PpDocUpdateRepository = mock()
    private val caseDetail: CaseDetailService = mock()
    private val documentList: DocumentListService = mock()
    private lateinit var service: DocumentSessionService

    private val caseId = UUID.fromString("a93c63fa-a9f4-4f48-b7ac-63d03a046ee5")
    private val resourceId = "44d42c58-c5e2-47e1-bc20-858b91442571"
    private val documentId = UUID.fromString("2c1e3b8a-1f8a-4f52-9c5f-6e2f0a31bb11")

    private val docx =
        CaseDocumentDto(
            resourceId = resourceId,
            naam = "Risicoprofiel medicijn X.docx",
            editable = true,
            versie = "concept",
            gewijzigdDoor = "j.jansen@farmabv.nl",
            datum = "2026-11-16T15:39:46.840Z",
        )

    private fun row(seededOn: Instant? = null) =
        PpRoom(
            id = documentId,
            caseId = caseId,
            kind = PpRoom.KIND_DOCUMENT,
            valtimoResourceId = resourceId,
            createdBy = "j.jansen@farmabv.nl",
            createdOn = Instant.parse("2026-11-16T15:39:46.840Z"),
            seededOn = seededOn,
        )

    @BeforeEach
    fun setUp() {
        service = DocumentSessionService(documents, updates, caseDetail, documentList)
        whenever(documentList.requireEditable(caseId.toString(), resourceId)).thenReturn(docx)
        whenever(caseDetail.requireVisible(caseId.toString())).thenReturn(ValtimoCaseRow(id = caseId.toString()))
    }

    @Test
    fun `opening the same file twice hands back the same document`() {
        whenever(documents.findByCaseIdAndValtimoResourceId(caseId, resourceId)).thenReturn(row())

        val session = service.open(caseId.toString(), resourceId)

        session.documentId shouldBe documentId.toString()
        session.seeded shouldBe false
        // Two people clicking the same row must not end up in two rooms with one filename.
        verify(documents, never()).saveAndFlush(any())
    }

    @Test
    fun `the first opener creates the session`() {
        whenever(documents.findByCaseIdAndValtimoResourceId(caseId, resourceId)).thenReturn(null)
        whenever(documents.saveAndFlush(any())).thenAnswer { it.arguments[0] }

        val session = service.open(caseId.toString(), resourceId)

        session.seeded shouldBe false
        verify(documents).saveAndFlush(any())
    }

    @Test
    fun `losing the create race reads the winner's row rather than failing`() {
        // Both callers found nothing and both inserted; the unique constraint on
        // (case_id, valtimo_resource_id) rejected this one.
        whenever(documents.findByCaseIdAndValtimoResourceId(caseId, resourceId))
            .thenReturn(null)
            .thenReturn(row())
        whenever(documents.saveAndFlush(any())).thenThrow(DataIntegrityViolationException("duplicate key"))

        service.open(caseId.toString(), resourceId).documentId shouldBe documentId.toString()
    }

    @Test
    fun `a session on a file that is not editable is refused`() {
        whenever(documentList.requireEditable(caseId.toString(), resourceId))
            .thenThrow(AccessDeniedException("not editable"))

        shouldThrow<AccessDeniedException> { service.open(caseId.toString(), resourceId) }
        verify(documents, never()).findByCaseIdAndValtimoResourceId(any(), any())
    }

    @Test
    fun `an already-seeded session tells the client not to import`() {
        whenever(documents.findByCaseIdAndValtimoResourceId(caseId, resourceId))
            .thenReturn(row(seededOn = Instant.parse("2026-11-16T16:00:00Z")))
        whenever(updates.hasUpdates(documentId)).thenReturn(true)

        service.open(caseId.toString(), resourceId).seeded shouldBe true
    }

    @Test
    fun `a claimed document that stored nothing reports unseeded, so the next opener imports it`() {
        // The shape every document is left in when an import is claimed and then never arrives:
        // seeded_on set, pp_doc_update empty. Answering `true` here is what turned a dropped
        // socket into a permanently blank document — nobody is ever told to import it again.
        whenever(documents.findByCaseIdAndValtimoResourceId(caseId, resourceId))
            .thenReturn(row(seededOn = Instant.parse("2026-11-16T16:00:00Z")))
        whenever(updates.hasUpdates(documentId)).thenReturn(false)

        service.open(caseId.toString(), resourceId).seeded shouldBe false
    }

    @Test
    fun `an unclaimed document does not ask the log whether it was seeded`() {
        whenever(documents.findByCaseIdAndValtimoResourceId(caseId, resourceId)).thenReturn(row())

        service.open(caseId.toString(), resourceId).seeded shouldBe false

        // Every first open takes this path; there is nothing to count.
        verify(updates, never()).hasUpdates(any())
    }

    @Test
    fun `the first claim wins and every later one is a conflict`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.of(row()))
        whenever(documents.claimSeed(eq(documentId), any(), any(), any())).thenReturn(1).thenReturn(0)

        service.claimSeed(documentId).documentId shouldBe documentId.toString()

        // Zero rows updated means somebody else's UPDATE got there first — and got there within
        // the lease, since the statement would have granted a stale one. Answering with a success
        // would have the loser import the .docx a second time, and a CRDT merges rather than
        // overwrites, so the document would hold its own contents twice, permanently.
        shouldThrow<SeedAlreadyClaimedException> { service.claimSeed(documentId) }
    }

    @Test
    fun `a stale claim on a document that stored nothing can be retaken`() {
        whenever(documents.findById(documentId))
            .thenReturn(Optional.of(row(seededOn = Instant.parse("2026-11-16T16:00:00Z"))))
        whenever(updates.hasUpdates(documentId)).thenReturn(false)
        whenever(documents.claimSeed(eq(documentId), any(), any(), any())).thenReturn(1)

        service.claimSeed(documentId).documentId shouldBe documentId.toString()

        // The claim the statement is allowed to overwrite is one older than the lease — not any
        // claim, or the second opener of a .docx would take it from the first mid-import.
        val takenAt = argumentCaptor<Instant>()
        val staleBefore = argumentCaptor<Instant>()
        verify(documents).claimSeed(eq(documentId), any(), takenAt.capture(), staleBefore.capture())
        Duration.between(staleBefore.firstValue, takenAt.firstValue) shouldBe Duration.ofSeconds(30)
    }

    @Test
    fun `a document that has stored updates can never be reclaimed, however old the claim`() {
        whenever(documents.findById(documentId))
            .thenReturn(Optional.of(row(seededOn = Instant.parse("2020-01-01T00:00:00Z"))))
        // One stored update is a real document. Importing over it would merge, not replace.
        whenever(updates.hasUpdates(documentId)).thenReturn(true)
        // Even if the statement would have granted it, the claim is refused before it runs.
        whenever(documents.claimSeed(eq(documentId), any(), any(), any())).thenReturn(1)

        shouldThrow<SeedAlreadyClaimedException> { service.claimSeed(documentId) }
        verify(documents, never()).claimSeed(any(), any(), any(), any())
    }

    @Test
    fun `claiming a document on a case the user cannot see is refused before anything is written`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.of(row()))
        whenever(caseDetail.requireVisible(caseId.toString())).thenThrow(AccessDeniedException("denied"))

        shouldThrow<AccessDeniedException> { service.claimSeed(documentId) }
        verify(documents, never()).claimSeed(any(), any(), any(), any())
    }

    @Test
    fun `the handshake answers false rather than throwing`() {
        // A WebSocket upgrade has no exception handler behind it: a thrown denial would surface
        // as a 500 on the handshake, which tells the browser nothing it can act on.
        whenever(documents.findById(documentId)).thenReturn(Optional.of(row()))
        whenever(caseDetail.requireVisible(caseId.toString())).thenThrow(AccessDeniedException("denied"))

        service.mayEdit(documentId) shouldBe false
    }

    @Test
    fun `the handshake refuses a document that does not exist`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.empty())

        service.mayEdit(documentId) shouldBe false
        verify(caseDetail, never()).requireVisible(any())
    }
}
