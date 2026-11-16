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
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface PpDocUpdateRepository : JpaRepository<PpDocUpdate, Long> {
    /**
     * The whole log for one document, oldest first — the only read syncStep1 makes.
     *
     * A projection rather than the entities: the payloads are the only column replay uses, and
     * there is no reason to hydrate a persistence context with a few thousand rows to send a few
     * thousand byte arrays.
     */
    @Query("SELECT u.payload FROM PpDocUpdate u WHERE u.documentId = :documentId ORDER BY u.seq ASC")
    fun payloads(
        @Param("documentId") documentId: UUID,
    ): List<ByteArray>
}
