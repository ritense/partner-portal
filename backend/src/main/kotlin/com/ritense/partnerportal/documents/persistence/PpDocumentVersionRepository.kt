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

import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface PpDocumentVersionRepository : JpaRepository<PpDocumentVersion, UUID> {
    /** The version dropdown, oldest first — the order the numbers were handed out. */
    fun findAllByDocumentIdOrderByVersionAsc(documentId: UUID): List<PpDocumentVersion>

    /**
     * Every snapshot belonging to the live documents of one case, for the Documenten tab.
     *
     * The tab reads Valtimo's `relatedFiles`, where a snapshot is just another file; this is what
     * tells it which of those rows are snapshots, so they are listed with the version they are
     * and are not offered as something to type into.
     */
    fun findAllByDocumentIdIn(documentIds: Collection<UUID>): List<PpDocumentVersion>
}
