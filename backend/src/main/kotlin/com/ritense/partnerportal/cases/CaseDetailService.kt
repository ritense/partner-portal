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

package com.ritense.partnerportal.cases

import com.ritense.partnerportal.api.generated.model.CaseDetailDto
import com.ritense.partnerportal.api.generated.model.CaseStatusDto
import com.ritense.partnerportal.api.generated.model.ParticipantDto
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.domain.Zaaknummer
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service

/**
 * One case, and the only authorization this app performs.
 *
 * It needs no new mechanism, which is the nicest property of the screen it serves:
 * `searchCases()` already returns exactly the cases Valtimo's PBAC lets this user see, so "may
 * this user open case X?" is a lookup in a list the portal already fetches. A case that is not
 * in the search result is a case this user may not open — Valtimo's list denials are silent, so
 * absence is the denial. The 403 is raised here rather than passed through, because nothing was
 * refused upstream: there was simply no such row.
 *
 * [requireVisible] is that predicate on its own, so the document endpoints — and, from Phase 4,
 * the WebSocket room — ask the same question in the same way.
 */
@Service
class CaseDetailService(
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
) {
    fun requireVisible(caseId: String): ValtimoCaseRow =
        valtimo.searchCases().firstOrNull { it.id == caseId }
            ?: throw AccessDeniedException("Case $caseId is not visible to the current user")

    fun detail(caseId: String): CaseDetailDto {
        val row = requireVisible(caseId)
        val items = row.columns()
        val status =
            items
                .text(props.case.columns.status)
                .ifBlank { null }
                ?.let { key -> valtimo.internalStatuses().firstOrNull { it.key == key } }

        return CaseDetailDto(
            id = row.id,
            naam = items.text(props.case.columns.naam),
            zaaknummer =
                Zaaknummer.of(
                    props.case.zaaknummerPrefix,
                    items.instant(props.case.columns.createdOn),
                    items.long(props.case.columns.sequence),
                    CASE_ZONE,
                ),
            soort = items.text(props.case.columns.soort),
            status = status?.let { CaseStatusDto(key = it.key, title = it.title, color = it.color) },
            participants = items.strings(props.case.columns.participants).map { it.toParticipantDto() },
            // modifiedOn is null on a never-modified case.
            bijgewerkt =
                (
                    items.instantOrNull(props.case.columns.modifiedOn)
                        ?: items.instant(props.case.columns.createdOn)
                ).toString(),
        )
    }

    /** An unmapped username renders as itself with no role, rather than disappearing. */
    private fun String.toParticipantDto(): ParticipantDto {
        val participant = props.participants[this]
        return ParticipantDto(
            username = this,
            organisation = participant?.organisation ?: this,
            role = participant?.role.orEmpty(),
        )
    }
}
