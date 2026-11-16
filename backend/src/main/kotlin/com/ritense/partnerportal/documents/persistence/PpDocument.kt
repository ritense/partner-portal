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
 * One editing session for one Valtimo file — the first `@Entity` in this repository.
 *
 * It holds no bytes and no filename. Those are Valtimo's, read from `relatedFiles` on every
 * request, and duplicating them here would create a second answer to "what is this document
 * called" that could drift from the registry's. What this row carries is the pair of identities
 * that nothing else can: the portal-local id the WebSocket room is keyed on, and the claim that
 * says whether the Valtimo file has been imported into the CRDT yet.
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
     * When the Valtimo file was imported into the empty CRDT, and `null` while it has not been.
     * Written only by [PpDocumentRepository.claimSeed]'s conditional update, never by a setter —
     * see that method for why the difference matters.
     */
    @Column(name = "seeded_on")
    val seededOn: Instant? = null,
    /**
     * How many versions of this document have been committed, and therefore what the Documenten
     * tab's `Versie` column says: `concept` at 0, `1.0` at 1. Denormalized from
     * [PpDocumentVersion] so the list can read it once per case, and written only by
     * [PpDocumentRepository.commitVersion]'s conditional update — which is also what decides a
     * race between two people pressing `Versie vastleggen` at the same moment.
     */
    @Column(name = "committed_version", nullable = false)
    val committedVersion: Int = 0,
    @Column(name = "updated_by")
    val updatedBy: String? = null,
    @Column(name = "updated_on")
    val updatedOn: Instant? = null,
)
