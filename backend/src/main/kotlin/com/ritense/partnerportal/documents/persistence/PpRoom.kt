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
 * One collaborative room, of either kind. They share a table because everything that touches a
 * room — the relay, the registry, the re-authorizer, the seed claim, the comment nudge — needs
 * only the id and the case behind it. A document room has a Valtimo file; a compartment room has
 * no file at all, and its values live in the case document's JSON.
 */
@Entity
@Table(name = "pp_room")
class PpRoom(
    @Id
    @Column(name = "id", nullable = false)
    val id: UUID,
    @Column(name = "case_id", nullable = false)
    val caseId: UUID,
    @Column(name = "kind", nullable = false, length = 32)
    val kind: String,
    @Column(name = "created_by", nullable = false)
    val createdBy: String,
    @Column(name = "created_on", nullable = false)
    val createdOn: Instant,
    @Column(name = "valtimo_resource_id", length = 64)
    val valtimoResourceId: String? = null,
    @Column(name = "compartment_key", length = 64)
    val compartmentKey: String? = null,
    // The next two are written only by the conditional updates in PpRoomRepository, never by a
    // setter: each one is a race settled in SQL, and a read-then-write here would lose it.
    @Column(name = "seeded_on")
    val seededOn: Instant? = null,
    @Column(name = "committed_version", nullable = false)
    val committedVersion: Int = 0,
    @Column(name = "ready_on")
    val readyOn: Instant? = null,
    @Column(name = "ready_by", length = 255)
    val readyBy: String? = null,
    @Column(name = "updated_by")
    val updatedBy: String? = null,
    @Column(name = "updated_on")
    val updatedOn: Instant? = null,
) {
    companion object {
        const val KIND_DOCUMENT = "document"
        const val KIND_COMPARTMENT = "compartment"
    }
}
