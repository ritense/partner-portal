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

interface PpRoomRepository : JpaRepository<PpRoom, UUID> {
    fun findByCaseIdAndValtimoResourceId(
        caseId: UUID,
        valtimoResourceId: String,
    ): PpRoom?

    fun findByCaseIdAndCompartmentKey(
        caseId: UUID,
        compartmentKey: String,
    ): PpRoom?

    fun findAllByCaseIdAndKind(
        caseId: UUID,
        kind: String,
    ): List<PpRoom>

    /**
     * One statement because it has to be one decision: read-then-write would let two clients both
     * see `seeded_on IS NULL` and both import, and a CRDT merges rather than overwrites, so the
     * duplicate would be permanent. Returns 1 for the winner and 0 for everyone else.
     *
     * The claim is a **lease**, taken before the import it authorizes arrives, so a winner that
     * never delivers does not leave a room seeded and empty forever. The emptiness test is a
     * correlated `NOT EXISTS` here rather than a prior read for the same reason the claim is one
     * statement.
     */
    @Modifying
    @Query(
        """
        UPDATE PpRoom d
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
     * Two partners pressing `Versie vastleggen` at once both read `committed_version = 1` and both
     * intend to write 2; the `WHERE` lets exactly one through, and `uq_pp_document_version` is the
     * second line of the same defence. Returns 1 or 0.
     */
    @Modifying
    @Query(
        """
        UPDATE PpRoom d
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

    /**
     * Both directions of the ready toggle, because it is one assignment either way — a withdrawal
     * passes nulls. No conditional `WHERE`: unlike the two above this settles no race, and a
     * redundant call in either direction is an allowed outcome rather than a lost one.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        """
        UPDATE PpRoom d
           SET d.readyOn = :readyOn, d.readyBy = :readyBy, d.updatedBy = :updatedBy, d.updatedOn = :updatedOn
         WHERE d.id = :id
        """,
    )
    fun setReady(
        @Param("id") id: UUID,
        @Param("readyOn") readyOn: Instant?,
        @Param("readyBy") readyBy: String?,
        @Param("updatedBy") updatedBy: String,
        @Param("updatedOn") updatedOn: Instant,
    ): Int
}
