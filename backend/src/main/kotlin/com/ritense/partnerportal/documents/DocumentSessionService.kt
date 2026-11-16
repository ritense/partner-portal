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
import com.ritense.partnerportal.documents.persistence.PpDocument
import com.ritense.partnerportal.documents.persistence.PpDocumentRepository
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
 * The socket is keyed on a portal-local document id, not on a Valtimo resource id, so something
 * has to mint that id and it has to be the same id for everyone who opens the same file. That is
 * all a "session" is here — a row pairing a case and a Valtimo resource with the identity of the
 * CRDT log that belongs to them.
 *
 * Every entry point re-asks the Phase 2 predicate. There is no second authorization mechanism in
 * this app and there should not be: if `searchCases()` does not return the case, the user may not
 * open it, may not list its files, may not download them and may not type into them.
 */
@Service
class DocumentSessionService(
    private val documents: PpDocumentRepository,
    private val updates: PpDocUpdateRepository,
    private val caseDetail: CaseDetailService,
    private val documentList: DocumentListService,
) {
    /**
     * Get-or-create, with the database settling the race rather than a read-then-write.
     *
     * Two partners clicking the same row at the same moment both find no row and both insert; the
     * unique constraint on `(case_id, valtimo_resource_id)` fails one of them, and that one reads
     * the winner's row. Letting both inserts succeed would be worse than it sounds — two document
     * ids means two CRDT logs means two people typing into the same filename and never seeing
     * each other.
     */
    @Transactional
    fun open(
        caseId: String,
        resourceId: String,
    ): DocumentSessionDto {
        // Throws 403 unless the caller may see the case, the file is actually attached to it, and
        // the portal can open that file type at all.
        documentList.requireEditable(caseId, resourceId)

        val caseUuid = caseUuid(caseId)
        val existing = documents.findByCaseIdAndValtimoResourceId(caseUuid, resourceId)
        if (existing != null) return existing.toDto()

        val created =
            try {
                documents.saveAndFlush(
                    PpDocument(
                        id = UUID.randomUUID(),
                        caseId = caseUuid,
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
     * The claim on importing the Valtimo file into an empty document.
     *
     * The relay cannot do this itself — it has no CRDT and cannot build a Yjs update — so the
     * first client to open an un-seeded document converts the `.docx` in the browser and types the
     * result in. "First" has to be decided somewhere, and it is decided here, in one statement, so
     * that two simultaneous openers do not both import and leave the document holding its own
     * contents twice.
     *
     * The loser is not an error worth apologising for, but it must not look like a win: it gets a
     * 409 and does nothing, and the winner's import reaches it over the socket like any other edit.
     *
     * The claim is a lease rather than a one-time brand: a winner that never delivers its import
     * must not leave the document blank forever. See [PpDocumentRepository.claimSeed] for the
     * two conditions under which a claim can be retaken, and why both are needed.
     */
    @Transactional
    fun claimSeed(documentId: UUID): DocumentSeedClaimDto {
        val document = documents.findById(documentId).orElse(null) ?: denied(documentId)
        caseDetail.requireVisible(document.caseId.toString())

        // One stored update and the question is closed: this document has real content, and an
        // import on top of it would merge rather than replace — the document would hold its own
        // contents twice, irreversibly. Asked here, where it reads as the rule it is, and asked
        // again inside the UPDATE below, where it is the thing that settles a race.
        if (updates.hasUpdates(documentId)) throw SeedAlreadyClaimedException(documentId)

        val seededOn = Instant.now()
        // A claim older than this on a document that still has nothing stored is a claim whose
        // import never arrived, and may be taken over. Long enough that an import in progress is
        // never interrupted — converting a file and sending the first update is a second or two
        // — and short enough that somebody who reopens the document after a failure does not
        // wait for it. The second opener of a `.docx` is well inside it and still loses.
        val claimed =
            documents.claimSeed(documentId, currentUsername(), seededOn, seededOn.minus(SEED_LEASE))
        if (claimed == 0) throw SeedAlreadyClaimedException(documentId)

        logger.info { "Seed claim for document $documentId won by ${currentUsername()}" }
        return DocumentSeedClaimDto(documentId = documentId.toString(), seededOn = seededOn.toString())
    }

    /**
     * The handshake's question, answered without throwing.
     *
     * The WebSocket upgrade has no exception handler behind it — a thrown `AccessDeniedException`
     * would become a 500 on an upgrade request, which tells the browser nothing — so this returns
     * a verdict the interceptor can record and the handler can act on. It runs inside the servlet
     * filter chain, which is the only place a Valtimo call can still borrow the user's token.
     */
    @Transactional(readOnly = true)
    fun mayEdit(documentId: UUID): Boolean {
        val document = documents.findById(documentId).orElse(null) ?: return false
        return runCatching { caseDetail.requireVisible(document.caseId.toString()) }
            .onFailure { logger.info { "Refusing a socket on document $documentId: ${it.message}" } }
            .isSuccess
    }

    private fun PpDocument.toDto() =
        DocumentSessionDto(
            documentId = id.toString(),
            // False means "nobody has imported the Valtimo file yet", which is the client's cue
            // to try the claim once it has synced and found the document empty.
            //
            // A claim is not an import. `seeded_on` is set before the content is sent and stays
            // set if the sending fails, so a document can be marked seeded and be empty — and
            // answering `true` for one of those is what makes a transient failure permanent:
            // every client is told not to import, forever, and nothing ever writes the file's
            // contents. The log is the evidence; only a document that has actually stored
            // something is seeded. The read is skipped entirely for the unclaimed case, which is
            // every first open.
            seeded = seededOn != null && updates.hasUpdates(id),
        )

    /**
     * A Valtimo case id is a UUID, and `pp_document.case_id` stores it as one. A caller that sends
     * something else is a caller asking about a case that does not exist, which is the same answer
     * as a case they may not see — and [DocumentListService.requireEditable] has already run, so
     * in practice this is unreachable.
     */
    private fun caseUuid(caseId: String): UUID =
        runCatching { UUID.fromString(caseId) }
            .getOrElse { throw AccessDeniedException("Case $caseId is not a known case") }

    private fun currentUsername(): String = CurrentUser.username()

    private fun denied(documentId: UUID): Nothing = throw AccessDeniedException("Document $documentId does not exist")

    companion object {
        private val logger = KotlinLogging.logger {}

        /**
         * How long a seed claim holds before an empty document may be imported by somebody else.
         * See [PpDocumentRepository.claimSeed] for why a claim expires at all.
         */
        private val SEED_LEASE: Duration = Duration.ofSeconds(30)
    }
}
