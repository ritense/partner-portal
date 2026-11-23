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

package com.ritense.partnerportal.forms.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Table
import java.io.Serializable
import java.time.Instant
import java.util.UUID

/**
 * Readiness lives on `pp_room`, per compartment; finalisation is the whole form's — one row per
 * form, per instance (round) of it, on a case. A form without rounds has instance `""`.
 */
@Entity
@Table(name = "pp_form")
@IdClass(PpFormId::class)
class PpForm(
    @Id
    @Column(name = "case_id", nullable = false)
    val caseId: UUID,
    @Id
    @Column(name = "form_key", nullable = false, length = 64)
    val formKey: String,
    @Id
    @Column(name = "instance", nullable = false, length = 64)
    val instance: String,
    @Column(name = "created_by", nullable = false)
    val createdBy: String,
    @Column(name = "created_on", nullable = false)
    val createdOn: Instant,
    // Written only by PpFormRepository's conditional UPDATE, never by a setter.
    @Column(name = "finalised_on")
    val finalisedOn: Instant? = null,
    @Column(name = "finalised_by", length = 255)
    val finalisedBy: String? = null,
)

/** Defaulted, because JPA instantiates an id class through its no-argument constructor. */
data class PpFormId(
    val caseId: UUID = UUID(0, 0),
    val formKey: String = "",
    val instance: String = "",
) : Serializable
