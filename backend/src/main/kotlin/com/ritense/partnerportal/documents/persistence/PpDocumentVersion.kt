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
 * One committed version of one live document.
 *
 * Like [PpDocument] it holds no bytes: the snapshot is a file on the case in Valtimo, registered
 * through the same sign → PUT → register → attach choreography an upload uses, and
 * [valtimoResourceId] is the only way back to it. That is deliberate — a version that lived only
 * in the portal would be invisible to the system of record, and the whole reason to have a
 * `Versie vastleggen` button rather than just a CRDT is that somebody outside the portal can read
 * what was agreed.
 */
@Entity
@Table(name = "pp_document_version")
class PpDocumentVersion(
    @Id
    @Column(name = "id", nullable = false)
    val id: UUID,
    @Column(name = "document_id", nullable = false)
    val documentId: UUID,
    @Column(name = "version", nullable = false)
    val version: Int,
    @Column(name = "valtimo_resource_id", nullable = false, length = 64)
    val valtimoResourceId: String,
    @Column(name = "created_by", nullable = false)
    val createdBy: String,
    @Column(name = "created_on", nullable = false)
    val createdOn: Instant,
)
