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

package com.ritense.partnerportal.comments.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * A conversation, scoped either to a document or to a case.
 *
 * The table is the baseline migration's, untouched but for [documentId]: `case_id` was always
 * there because access to a thread is decided by asking Valtimo about the case, and that is still
 * exactly how it is decided. A document thread simply narrows the scope — and keeps `case_id` as
 * well, so the authorization question can be answered without a join.
 */
@Entity
@Table(name = "pp_thread")
class PpThread(
    @Id
    @Column(name = "id", nullable = false)
    val id: UUID,
    @Column(name = "case_id", nullable = false)
    val caseId: UUID,
    /**
     * The live document this thread belongs to, or `null` for a case-level thread — the Gesprek
     * tab's, when that is built. Unique among non-null values, so a document has one
     * conversation however many people open the panel at once.
     */
    @Column(name = "document_id")
    val documentId: UUID? = null,
    @Column(name = "created_on", nullable = false)
    val createdOn: Instant,
)
