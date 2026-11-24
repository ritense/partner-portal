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

    fun findByCaseIdAndFormKeyAndCompartmentKey(
        caseId: UUID,
        formKey: String,
        compartmentKey: String,
    ): PpRoom?

    fun findAllByCaseIdAndFormKey(
        caseId: UUID,
        formKey: String,
    ): List<PpRoom>

    fun findAllByCaseIdAndKind(
        caseId: UUID,
        kind: String,
    ): List<PpRoom>

    /** One statement, so it is one decision; and a lease, so a winner that never delivers frees it. */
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

    /** Two writers both read version 1 and both intend 2; the `WHERE` lets exactly one through. */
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

    /** No conditional `WHERE`: this settles no race, and a redundant toggle is an allowed outcome. */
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
