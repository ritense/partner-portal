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
import java.time.Instant
import java.util.UUID

interface PpDocumentRepository : JpaRepository<PpDocument, UUID> {
    fun findByCaseIdAndValtimoResourceId(
        caseId: UUID,
        valtimoResourceId: String,
    ): PpDocument?

    /** Every live document on one case, so the Documenten tab can read its `Versie` column. */
    fun findAllByCaseId(caseId: UUID): List<PpDocument>

    /**
     * The seed claim, as one statement because it has to be one decision: read-then-write would
     * let two clients opening the same `.docx` both see `seeded_on IS NULL` and both import, and
     * a CRDT merges rather than overwrites, so the duplicate would be permanent.
     *
     * The claim is a **lease**. It is taken before the import it authorizes reaches the database,
     * so a winner that never delivers (dropped socket, closed tab) would otherwise leave a
     * document marked seeded and empty forever. It may be retaken only when both hold: the
     * document has no stored updates at all, and the existing claim is older than [staleBefore].
     * The emptiness test is a correlated `NOT EXISTS` in this statement for the same reason the
     * claim is one statement — between a read and a write, the thing read can change.
     *
     * Returns 1 for the winner and 0 for everyone else.
     */
    @Modifying
    @Query(
        """
        UPDATE PpDocument d
           SET d.seededOn = :seededOn, d.updatedBy = :seededBy, d.updatedOn = :seededOn
         WHERE d.id = :id
           AND (d.seededOn IS NULL
                OR (d.seededOn < :staleBefore
                    AND NOT EXISTS (SELECT u.seq FROM PpDocUpdate u WHERE u.documentId = d.id)))
        """,
    )
    fun claimSeed(
        @Param("id") id: UUID,
        @Param("seededBy") seededBy: String,
        @Param("seededOn") seededOn: Instant,
        @Param("staleBefore") staleBefore: Instant,
    ): Int

    /**
     * Takes version number [version], or reports that somebody else already has. Two partners
     * pressing `Versie vastleggen` at once both read `committed_version = 1` and both intend to
     * write 2; the `WHERE` lets exactly one through, and the unique constraint on
     * `(document_id, version)` is the second line of the same defence. Returns 1 or 0.
     */
    @Modifying
    @Query(
        """
        UPDATE PpDocument d
           SET d.committedVersion = :version, d.updatedBy = :committedBy, d.updatedOn = :committedOn
         WHERE d.id = :id AND d.committedVersion = :version - 1
        """,
    )
    fun commitVersion(
        @Param("id") id: UUID,
        @Param("version") version: Int,
        @Param("committedBy") committedBy: String,
        @Param("committedOn") committedOn: Instant,
    ): Int
}
