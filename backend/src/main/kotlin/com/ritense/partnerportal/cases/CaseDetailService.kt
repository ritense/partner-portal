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
import com.ritense.partnerportal.api.generated.model.CaseTabDto
import com.ritense.partnerportal.api.generated.model.ParticipantDto
import com.ritense.partnerportal.config.ParticipantLabels
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.config.organisationOf
import com.ritense.partnerportal.config.roleOf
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
 * the WebSocket room — ask the same question in the same way. That is what this class is for
 * now; it is the 403 behind every `/cases/{id}/documents…` path.
 *
 * [detail] is the same lookup with the detail body attached, and it is **no longer what
 * `GET /api/v1/cases/{id}` calls**: that endpoint went to [CaseListService.getById] in the tab
 * merge, which answers a case the caller may not see with a neutral 404 rather than a 403 that
 * would confirm the case exists. The two differ only in that status. Kept rather than deleted
 * because its tests are the ones that cover the participant labelling, but it has no production
 * caller — collapsing the two is a follow-up, not a merge decision.
 */
@Service
class CaseDetailService(
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
) {
    fun requireVisible(caseId: String): ValtimoCaseRow =
        valtimo.searchCases().firstOrNull { it.id == caseId }
            ?: throw AccessDeniedException("Case $caseId is not visible to the current user")

    fun detail(caseId: String): CaseDetailDto = caseDetailDto(requireVisible(caseId), valtimo, props)
}

/**
 * The case detail body, built in exactly one place.
 *
 * Both entry points — [CaseDetailService.detail] and [CaseListService.getById] — perform their own
 * visibility check first and then call this, so the two halves of the screen stay in step: the
 * tabs the tab bar renders and the participants the Betrokken line names come from the same row,
 * fetched once.
 *
 * `caseTabs` is reached only after the caller has established the case is visible. That matters:
 * `GET /api/v1/document/{id}/tab` filters by the user's *role-level* `CaseTab` view permission
 * only — verified against the running Valtimo, where a partner who is not on a case still gets
 * that case's tab list — so it is the visibility check above, not Valtimo, that keeps one case's
 * tabs away from a stranger.
 */
internal fun caseDetailDto(
    row: ValtimoCaseRow,
    valtimo: ValtimoClient,
    props: PartnerPortalProperties,
    formTabs: List<CaseTabDto> = emptyList(),
): CaseDetailDto {
    val caseRow = row.toCaseRow(props)
    val status = caseRow.statusKey?.let { key -> valtimo.internalStatuses().firstOrNull { it.key == key } }
    return CaseDetailDto(
        id = caseRow.id,
        naam = caseRow.naam,
        zaaknummer = caseRow.zaaknummer,
        soort = caseRow.soort,
        status = status?.toDto(),
        bijgewerkt = caseRow.bijgewerkt.toString(),
        participants =
            row
                .columns()
                .strings(props.case.columns.participants)
                .map { it.toParticipantDto(props) },
        tabs = valtimo.caseTabs(caseRow.id).map { it.toDto() }.let { it.take(1) + formTabs + it.drop(1) },
    )
}

/**
 * The party this username is on the case for — their own entry, else their domain's — and never
 * the address itself; see [ParticipantLabels].
 */
private fun String.toParticipantDto(props: PartnerPortalProperties): ParticipantDto =
    ParticipantDto(
        username = this,
        organisation = props.organisationOf(this),
        role = props.roleOf(this),
    )
