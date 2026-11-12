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

package com.ritense.partnerportal.domain

import java.time.Instant
import java.time.ZoneId

data class CaseRow(
    val id: String,
    val naam: String,
    val zaaknummer: String,
    val soort: String,
    val statusKey: String?,
    val openTaskCount: Int,
    val bijgewerkt: Instant,
)

object Zaaknummer {
    /**
     * Derived, not stored: `sequence` is Valtimo's per-definition counter on the document, so the
     * case definition needs no extra field for it.
     */
    fun of(
        prefix: String,
        createdOn: Instant,
        sequence: Long,
        zone: ZoneId,
    ): String = "%s-%d-%04d".format(prefix, createdOn.atZone(zone).year, sequence)
}
