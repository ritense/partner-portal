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

import com.ritense.partnerportal.api.generated.model.DocumentSeedClaimDto
import com.ritense.partnerportal.api.generated.model.DocumentSessionDto
import com.ritense.partnerportal.cases.CaseDetailService
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Opening a document for editing: the REST half that has to happen before a socket can.
 *
 * The socket is keyed on a portal-local document id, so a "session" is a row pairing a case and a
 * Valtimo resource with the identity of the CRDT log that belongs to them. Every entry point
 * re-asks the one predicate the rest of the app uses: if `searchCases()` does not return the case,
 * the user may not open it, list its files, download them or type into them.
 */
@Service
class DocumentSessionService(
    private val documents: PpRoomRepository,
    private val updates: PpDocUpdateRepository,
    private val caseDetail: CaseDetailService,
    private val documentList: DocumentListService,
) {
    /**
     * Get-or-create, with the unique constraint settling the race rather than a read-then-write.
     * Two document ids for one file would be two CRDT logs: two people typing into the same
     * filename and never seeing each other.
     */
    @Transactional
    fun open(
        caseId: String,
        resourceId: String,
    ): DocumentSessionDto {
        documentList.requireEditable(caseId, resourceId)

        val caseUuid = caseUuid(caseId)
        val existing = documents.findByCaseIdAndValtimoResourceId(caseUuid, resourceId)
        if (existing != null) return existing.toDto()

        val created =
            try {
                documents.saveAndFlush(
                    PpRoom(
                        id = UUID.randomUUID(),
                        caseId = caseUuid,
                        kind = PpRoom.KIND_DOCUMENT,
                        valtimoResourceId = resourceId,
                        createdBy = currentUsername(),
                        createdOn = Instant.now(),
                    ),
                )
            } catch (conflict: DataIntegrityViolationException) {
                logger.debug(conflict) { "Lost the create race for $caseId/$resourceId; reading the winner" }
                documents.findByCaseIdAndValtimoResourceId(caseUuid, resourceId)
                    ?: throw conflict
            }

        return created.toDto()
    }

    /**
     * The claim on importing the Valtimo file into an empty document. The server has no CRDT, so
     * the first client to open an un-seeded document converts the `.docx` and types the result in;
     * deciding "first" in one statement is what stops two simultaneous openers from both importing
     * and leaving the document holding its own contents twice. The loser gets a 409 and receives
     * the winner's import over the socket like any other edit.
     *
     * The claim is a lease, so a winner that never delivers does not leave the document blank
     * forever — see [PpRoomRepository.claimSeed].
     */
    @Transactional
    fun claimSeed(documentId: UUID): DocumentSeedClaimDto {
        val document = documents.findById(documentId).orElse(null) ?: denied(documentId)
        caseDetail.requireVisible(document.caseId.toString())

        // A document with content cannot be imported into: Yjs would merge rather than replace,
        // leaving it holding its own contents twice. Asked again inside the UPDATE below, where it
        // is what settles the race.
        if (updates.hasUpdates(documentId)) throw SeedAlreadyClaimedException(documentId)

        val seededOn = Instant.now()
        val claimed =
            documents.claimSeed(documentId, currentUsername(), seededOn, seededOn.minus(SEED_LEASE))
        if (claimed == 0) throw SeedAlreadyClaimedException(documentId)

        logger.info { "Seed claim for document $documentId won by ${currentUsername()}" }
        return DocumentSeedClaimDto(documentId = documentId.toString(), seededOn = seededOn.toString())
    }

    /**
     * The handshake's question, answered without throwing: a WebSocket upgrade has no exception
     * handler behind it, so a thrown `AccessDeniedException` would become a 500 the browser
     * cannot read.
     *
     * Kind-agnostic by construction, which is what lets a compartment room use the same relay: the
     * question is about the case, and a compartment room has no file to ask a second question
     * about. Phase 2 narrows this to three access levels; until then every room on a visible case
     * is writable by everyone on it.
     */
    @Transactional(readOnly = true)
    fun mayEdit(documentId: UUID): Boolean {
        val room = documents.findById(documentId).orElse(null) ?: return false
        return runCatching { caseDetail.requireVisible(room.caseId.toString()) }
            .onFailure { logger.info { "Refusing a socket on room $documentId: ${it.message}" } }
            .isSuccess
    }

    private fun PpRoom.toDto() =
        DocumentSessionDto(
            documentId = id.toString(),
            // A claim is not an import: `seeded_on` is set before the content is sent and stays
            // set if the send fails, so the log is the evidence rather than the column. Answering
            // `true` for a claimed-but-empty document would make a transient failure permanent.
            seeded = seededOn != null && updates.hasUpdates(id),
        )

    /** A case id that is not a UUID is a case that does not exist, which is the same 403. */
    private fun caseUuid(caseId: String): UUID =
        runCatching { UUID.fromString(caseId) }
            .getOrElse { throw AccessDeniedException("Case $caseId is not a known case") }

    private fun currentUsername(): String = CurrentUser.username()

    private fun denied(documentId: UUID): Nothing = throw AccessDeniedException("Document $documentId does not exist")

    companion object {
        private val logger = KotlinLogging.logger {}

        /** How long a claim holds before an empty document may be imported by somebody else. */
        private val SEED_LEASE: Duration = Duration.ofSeconds(30)
    }
}
