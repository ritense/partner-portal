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
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface PpDocUpdateRepository : JpaRepository<PpDocUpdate, Long> {
    /**
     * The whole log for one document, oldest first. A projection rather than the entities: replay
     * uses only this column, and hydrating a few thousand rows to send them would be waste.
     */
    @Query("SELECT u.payload FROM PpDocUpdate u WHERE u.documentId = :documentId ORDER BY u.seq ASC")
    fun payloads(
        @Param("documentId") documentId: UUID,
    ): List<ByteArray>

    /**
     * The log after [seq], for a client that polls instead of holding a socket (the Valtimo tab).
     * Compaction leaves the baseline above everything it removed, so a poller behind a compaction
     * still receives the whole document.
     */
    fun findAllByDocumentIdAndSeqGreaterThanOrderBySeqAsc(
        documentId: UUID,
        seq: Long,
    ): List<PpDocUpdate>

    /**
     * Whether anything was ever durably stored, which `seeded_on` cannot answer: that column
     * records that somebody was *allowed* to import, and is set before the import arrives.
     */
    @Query("SELECT COUNT(u) > 0 FROM PpDocUpdate u WHERE u.documentId = :documentId")
    fun hasUpdates(
        @Param("documentId") documentId: UUID,
    ): Boolean

    /** Strictly below the baseline's own `seq`, so a frame that arrived while it was written survives. */
    @Modifying
    @Query("DELETE FROM PpDocUpdate u WHERE u.documentId = :documentId AND u.seq < :seq")
    fun deleteBelow(
        @Param("documentId") documentId: UUID,
        @Param("seq") seq: Long,
    ): Int
}
