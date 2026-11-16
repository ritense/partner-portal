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
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/**
 * The append-and-replay half of the relay, kept apart from [YRelayHandler] so the handler is a
 * protocol object and this is a database object — and so a test can drive the protocol with this
 * mocked out.
 *
 * A WebSocket callback runs on a Tomcat container thread with no transaction and no security
 * context, so each call here opens its own short transaction. That is the right granularity
 * anyway: one frame is one durable fact, and a frame that has been fanned out but not yet
 * committed would be a frame some clients have and the next reader does not.
 */
@Service
class DocumentUpdateStore(
    private val updates: PpDocUpdateRepository,
) {
    @Transactional
    fun append(
        documentId: UUID,
        update: ByteArray,
    ) {
        updates.save(
            PpDocUpdate(
                documentId = documentId,
                payload = update,
                createdOn = Instant.now(),
            ),
        )
    }

    /**
     * Every stored update for one document, oldest first.
     *
     * The whole log, every time, because the server cannot compute the difference between what a
     * client has and what it is missing — that needs a CRDT. Replay is correct regardless
     * (`Y.applyUpdate` is idempotent) and this is the cost of a dumb relay: replay time grows with
     * edit history rather than with document size. The outline's compaction endpoint — a client
     * posts `Y.encodeStateAsUpdate(doc)` as a new baseline and the rows behind it are deleted —
     * is the answer when a replay gets slow enough to see. Measure first.
     */
    @Transactional(readOnly = true)
    fun replay(documentId: UUID): List<ByteArray> = updates.payloads(documentId)
}
