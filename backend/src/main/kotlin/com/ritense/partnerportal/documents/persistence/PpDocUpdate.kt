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

package com.ritense.partnerportal.documents.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * One Yjs update frame's payload, in arrival order.
 *
 * [payload] is the raw Yjs update binary with the protocol framing stripped — not the bytes that
 * arrived on the wire. That is deliberate: it is the same shape `Y.encodeStateAsUpdate(doc)`
 * produces, so a compaction baseline and a keystroke are the same kind of row and replay does not
 * have to know which it is reading.
 *
 * Nothing in this backend can interpret it, and nothing needs to. `Y.applyUpdate` is commutative,
 * associative and idempotent, so replaying the whole log in `seq` order converges on exactly the
 * document the last person left behind.
 */
@Entity
@Table(name = "pp_doc_update")
class PpDocUpdate(
    @Column(name = "document_id", nullable = false)
    val documentId: UUID,
    @Column(name = "payload", nullable = false)
    val payload: ByteArray,
    @Column(name = "created_on", nullable = false)
    val createdOn: Instant,
    // BIGSERIAL: Postgres assigns it, which is what makes arrival order a total order even with
    // several sockets appending at once.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "seq", nullable = false)
    val seq: Long = 0,
)
