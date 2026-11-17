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
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * One editing session for one Valtimo file. It holds no bytes and no filename — those are
 * Valtimo's, read from `relatedFiles` on every request, and a copy here would be a second answer
 * to "what is this document called" that could drift. What this row carries is the portal-local
 * id the WebSocket room is keyed on, and whether the file has been imported into the CRDT yet.
 */
@Entity
@Table(name = "pp_document")
class PpDocument(
    @Id
    @Column(name = "id", nullable = false)
    val id: UUID,
    @Column(name = "case_id", nullable = false)
    val caseId: UUID,
    @Column(name = "valtimo_resource_id", nullable = false, length = 64)
    val valtimoResourceId: String,
    @Column(name = "created_by", nullable = false)
    val createdBy: String,
    @Column(name = "created_on", nullable = false)
    val createdOn: Instant,
    /**
     * When the Valtimo file was imported into the empty CRDT. Written only by
     * [PpDocumentRepository.claimSeed]'s conditional update, never by a setter.
     */
    @Column(name = "seeded_on")
    val seededOn: Instant? = null,
    /**
     * `concept` at 0, `1.0` at 1. Denormalized from [PpDocumentVersion] so the list can read it
     * once per case, and written only by [PpDocumentRepository.commitVersion]'s conditional
     * update, which is what settles a race between two commits.
     */
    @Column(name = "committed_version", nullable = false)
    val committedVersion: Int = 0,
    @Column(name = "updated_by")
    val updatedBy: String? = null,
    @Column(name = "updated_on")
    val updatedOn: Instant? = null,
)
