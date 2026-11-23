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

package com.ritense.partnerportal.collab

import com.ritense.partnerportal.documents.persistence.PpDocUpdate
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/**
 * The append-and-replay half of the relay. A WebSocket callback runs on a container thread with no
 * transaction, so each call here opens its own short one — which is the right granularity anyway,
 * since one frame is one durable fact.
 */
@Service
class DocumentUpdateStore(
    private val updates: PpDocUpdateRepository,
) {
    /** Returns the update's `seq`, which a polling client passes back to ask for what came after. */
    @Transactional
    fun append(
        documentId: UUID,
        update: ByteArray,
    ): Long =
        updates
            .save(
                PpDocUpdate(
                    documentId = documentId,
                    payload = update,
                    createdOn = Instant.now(),
                ),
            ).seq

    /**
     * Every stored update for one document, oldest first. The whole log every time, because
     * computing the difference needs a CRDT; replay is correct regardless (`Y.applyUpdate` is
     * idempotent) but grows with edit history rather than document size.
     */
    @Transactional(readOnly = true)
    fun replay(documentId: UUID): List<ByteArray> = updates.payloads(documentId)

    /**
     * [baseline] must be a full `Y.encodeStateAsUpdate`, never a diff. A frame appended between
     * the browser serialising it and this insert goes with the rest of the log, and comes back
     * from the client that still holds it on its next sync — the protocol's own repair.
     */
    @Transactional
    fun compact(
        documentId: UUID,
        baseline: ByteArray,
    ) {
        if (baseline.isEmpty()) {
            logger.warn { "Refusing to compact document $documentId against an empty baseline" }
            return
        }

        val row = updates.saveAndFlush(PpDocUpdate(documentId = documentId, payload = baseline, createdOn = Instant.now()))
        val removed = updates.deleteBelow(documentId, row.seq)
        logger.debug { "Compacted document $documentId: $removed update(s) replaced by ${baseline.size} bytes" }
    }

    private companion object {
        private val logger = KotlinLogging.logger {}
    }
}
