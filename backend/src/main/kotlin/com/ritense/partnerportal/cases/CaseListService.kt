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
import com.ritense.partnerportal.domain.Zaaknummer
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoCaseTab
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoInternalStatus
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.ZoneId

@Service
class CaseListService(
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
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
        val all = documents.map { mapRow(it, openByCase) }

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
     */
    fun getById(id: String): CaseDetailDto {
        val row =
            valtimo.searchCases().firstOrNull { it.id == id }
                ?: throw CaseNotFoundException(id)
        val statuses = valtimo.internalStatuses().associateBy { it.key }
        // Tabs are fetched only after the visibility check above, so an unseen case never reaches
        // this call. Valtimo also filters the tabs by the partner's CaseTab view permission.
        val tabs = valtimo.caseTabs(id).map { it.toDto() }
        // No open-task count is needed for the detail header, so myOpenTasks() is not called here.
        return mapRow(row, emptyMap()).toDetailDto(statuses, tabs)
    }

    private fun mapRow(
        row: ValtimoCaseRow,
        openByCase: Map<String, Int>,
    ): CaseRow {
        val items = row.items.associate { it.key to it.value }
        return CaseRow(
            id = row.id,
            naam = items.text(props.case.columns.naam),
            zaaknummer =
                Zaaknummer.of(
                    props.case.zaaknummerPrefix,
                    items.instant(props.case.columns.createdOn),
                    items.long(props.case.columns.sequence),
                    ZONE,
                ),
            soort = items.text(props.case.columns.soort),
            statusKey = items.text(props.case.columns.status).ifBlank { null },
            openTaskCount = openByCase[row.id] ?: 0,
            // modifiedOn is null on a never-modified case.
            bijgewerkt =
                items.instantOrNull(props.case.columns.modifiedOn)
                    ?: items.instant(props.case.columns.createdOn),
        )
    }

    companion object {
        private val ZONE: ZoneId = ZoneId.of("Europe/Amsterdam")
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

private fun CaseRow.toDetailDto(
    statuses: Map<String, ValtimoInternalStatus>,
    tabs: List<CaseTabDto>,
): CaseDetailDto =
    CaseDetailDto(
        id = id,
        naam = naam,
        zaaknummer = zaaknummer,
        soort = soort,
        status = statusKey?.let { statuses[it] }?.toDto(),
        bijgewerkt = bijgewerkt.toString(),
        tabs = tabs,
    )

private fun ValtimoCaseTab.toDto(): CaseTabDto =
    CaseTabDto(key = key, name = name, tabType = type, contentKey = contentKey, showTasks = showTasks)

private fun ValtimoInternalStatus.toDto(): CaseStatusDto = CaseStatusDto(key = key, title = title, color = color)

private fun Map<String, Any?>.text(key: String): String = this[key]?.toString().orEmpty()

private fun Map<String, Any?>.long(key: String): Long =
    when (val value = this[key]) {
        is Number -> value.toLong()
        is String -> value.toLongOrNull() ?: 0L
        else -> 0L
    }

private fun Map<String, Any?>.instant(key: String): Instant = instantOrNull(key) ?: error("Missing required date value for column '$key'")

private fun Map<String, Any?>.instantOrNull(key: String): Instant? =
    when (val value = this[key]) {
        is String -> value.takeIf { it.isNotBlank() }?.let(Instant::parse)
        is Number -> Instant.ofEpochMilli(value.toLong())
        else -> null
    }
