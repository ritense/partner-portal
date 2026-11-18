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
 * A conversation, scoped either to a room or to a case. A room thread keeps `case_id` as well, so
 * the authorization question — which begins with the case — needs no join.
 */
@Entity
@Table(name = "pp_thread")
class PpThread(
    @Id
    @Column(name = "id", nullable = false)
    val id: UUID,
    @Column(name = "case_id", nullable = false)
    val caseId: UUID,
    /** `null` is a case-level thread (the Gesprek tab, when it is built). */
    @Column(name = "room_id")
    val roomId: UUID? = null,
    /** Reserved for a form field key; nothing writes it, so every thread is compartment-level. */
    @Column(name = "field_key", length = 64)
    val fieldKey: String? = null,
    @Column(name = "created_on", nullable = false)
    val createdOn: Instant,
)
