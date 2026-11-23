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
import com.ritense.partnerportal.api.generated.model.CaseListDto
import com.ritense.partnerportal.api.generated.model.CaseRowDto
import com.ritense.partnerportal.api.generated.model.CaseStatusDto
import com.ritense.partnerportal.api.generated.model.CaseTabDto
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.domain.CaseRow
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.forms.FormDefinition
import com.ritense.partnerportal.forms.FormDefinitionLoader
import com.ritense.partnerportal.valtimo.ValtimoCaseTab
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoInternalStatus
import org.springframework.stereotype.Service

@Service
class CaseListService(
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
    private val forms: FormDefinitionLoader,
) {
    fun list(filter: CaseListFilter): CaseListDto {
        val documents = valtimo.searchCases()
        val openByCase =
            valtimo
                .myOpenTasks()
                .mapNotNull { it.caseDocumentId }
                .groupingBy { it }
                .eachCount()
        val statuses = valtimo.internalStatuses().associateBy { it.key }

        // Each row is `items: [{key, value}]`, keyed by the list columns configured in Valtimo.
        val all = documents.map { it.toCaseRow(props, openByCase[it.id] ?: 0) }

        // Option lists come from the UNFILTERED set, so selecting a filter never empties the
        // dropdown that produced it.
        val soortOptions =
            all
                .map { it.soort }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
        val statusOptions = statuses.values.sortedBy { it.order }

        val rows =
            all
                .filter { filter.soort == null || it.soort == filter.soort }
                .filter { filter.status == null || it.statusKey == filter.status }
                .filter { filter.onlyOpenTasks != true || it.openTaskCount > 0 }
                .filter { r ->
                    filter.q.isNullOrBlank() ||
                        listOf(r.naam, r.zaaknummer, r.soort)
                            .any { it.contains(filter.q, ignoreCase = true) }
                }.sortedByDescending { it.bijgewerkt }

        return CaseListDto(
            rows = rows.map { it.toDto(statuses) },
            soortOptions = soortOptions,
            statusOptions = statusOptions.map { it.toDto() },
            openTaskTotal = all.sumOf { it.openTaskCount }.toLong(),
            totalCount = rows.size.toLong(),
        )
    }

    /**
     * One case's identity, resolved from the same PBAC-filtered `searchCases()` the list uses: a
     * case the current partner may not see is never in that result, so it is indistinguishable from
     * a non-existent one and both answer [CaseNotFoundException] (→ a neutral 404). No separate
     * document fetch, so no second authorisation path that could 403 and leak the case's existence.
     *
     * The body it builds is [caseDetailDto], shared with [CaseDetailService.detail] so the tabs
     * and the participants are assembled in exactly one place.
     */
    fun getById(id: String): CaseDetailDto {
        val row =
            valtimo.searchCases().firstOrNull { it.id == id }
                ?: throw CaseNotFoundException(id)
        return caseDetailDto(row, valtimo, props, forms.forCase(props.case.definitionKey))
    }
}

private fun CaseRow.toDto(statuses: Map<String, ValtimoInternalStatus>): CaseRowDto =
    CaseRowDto(
        id = id,
        naam = naam,
        zaaknummer = zaaknummer,
        soort = soort,
        status = statusKey?.let { statuses[it] }?.toDto(),
        openTaskCount = openTaskCount.toLong(),
        bijgewerkt = bijgewerkt.toString(),
    )

internal fun ValtimoCaseTab.toDto(): CaseTabDto =
    CaseTabDto(
        key = key,
        name = name ?: STANDARD_TAB_NAMES[contentKey] ?: key,
        tabType = type,
        contentKey = contentKey,
        showTasks = showTasks,
    )

/**
 * Valtimo's tabs, then the portal's own: Taken is drawn from the portal's task API, so it needs no Valtimo tab
 * that Valtimo itself would show empty. A case that does configure a `taken` tab keeps its own.
 *
 * A Valtimo tab that carries a form's widget is drawn as that form: `tabType` `form`, `contentKey` the form's key,
 * the name Valtimo gives it.
 */
internal fun withPortalTabs(
    tabs: List<CaseTabDto>,
    forms: List<FormDefinition>,
): List<CaseTabDto> {
    val formTabs = forms.associateBy { it.widget.tab }
    val drawn = tabs.map { tab -> formTabs[tab.key]?.let { tab.copy(tabType = FORM_TAB_TYPE, contentKey = it.key) } ?: tab }
    return if (drawn.any { it.key == TASKS_TAB_KEY }) {
        drawn
    } else {
        drawn + CaseTabDto(key = TASKS_TAB_KEY, name = "Taken", tabType = "portal", contentKey = TASKS_TAB_KEY, showTasks = false)
    }
}

private const val FORM_TAB_TYPE = "form"

private const val TASKS_TAB_KEY = "taken"

/** Valtimo's own titles for the standard tabs it translates, for a case that leaves the name empty. */
private val STANDARD_TAB_NAMES =
    mapOf("documents" to "Documenten", "progress" to "Voortgang", "audit" to "Log", "notes" to "Notities", "summary" to "Samenvatting")

internal fun ValtimoInternalStatus.toDto(): CaseStatusDto = CaseStatusDto(key = key, title = title, color = color)
