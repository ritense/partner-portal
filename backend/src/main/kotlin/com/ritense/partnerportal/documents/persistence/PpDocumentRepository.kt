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
     * The seed claim, as one statement, because it has to be one decision.
     *
     * Read-then-write would let two clients that opened the same `.docx` in the same second both
     * see `seeded_on IS NULL`, both run mammoth, and both append an import — leaving the document
     * with its own contents twice over, permanently, because a CRDT merges rather than overwrites.
     * `WHERE seeded_on IS NULL` makes the database pick exactly one winner: the update affects one
     * row for the first caller and zero for everybody after.
     *
     * Returns the number of rows updated — 1 for the winner, 0 for everyone else.
     */
    @Modifying
    @Query(
        """
        UPDATE PpDocument d
           SET d.seededOn = :seededOn, d.updatedBy = :seededBy, d.updatedOn = :seededOn
         WHERE d.id = :id AND d.seededOn IS NULL
        """,
    )
    fun claimSeed(
        @Param("id") id: UUID,
        @Param("seededBy") seededBy: String,
        @Param("seededOn") seededOn: Instant,
    ): Int

    /**
     * Takes version number [version] for this document, or reports that somebody else already has.
     *
     * Same shape as [claimSeed] and for the same kind of reason: two partners pressing `Versie
     * vastleggen` within the same second both read `committed_version = 1` and both intend to
     * write 2. `WHERE committed_version = :version - 1` lets exactly one of them through, and the
     * unique constraint on `(document_id, version)` is the second line of the same defence.
     *
     * Returns 1 for the caller that took the number and 0 for anyone who was too late.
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
