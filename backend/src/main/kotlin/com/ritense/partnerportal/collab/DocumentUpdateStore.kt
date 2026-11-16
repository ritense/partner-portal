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
 * The append-and-replay half of the relay. A WebSocket callback runs on a container thread with no
 * transaction, so each call here opens its own short one — which is the right granularity anyway,
 * since one frame is one durable fact.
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
     * Every stored update for one document, oldest first. The whole log every time, because
     * computing the difference needs a CRDT; replay is correct regardless (`Y.applyUpdate` is
     * idempotent) but grows with edit history rather than document size.
     */
    @Transactional(readOnly = true)
    fun replay(documentId: UUID): List<ByteArray> = updates.payloads(documentId)
}
