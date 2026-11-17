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

package com.ritense.partnerportal.tasks

import com.ritense.partnerportal.api.generated.model.CaseTasksDto
import com.ritense.partnerportal.api.generated.model.TaskCaseDto
import com.ritense.partnerportal.api.generated.model.TaskListDto
import com.ritense.partnerportal.api.generated.model.TaskRowDto
import com.ritense.partnerportal.cases.CASE_ZONE
import com.ritense.partnerportal.cases.toCaseRow
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.tasks.TaskListFilter.Companion.AFGEROND
import com.ritense.partnerportal.tasks.TaskListFilter.Companion.OPEN
import com.ritense.partnerportal.valtimo.ValtimoAuditEvent
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Who may claim or submit is Valtimo's answer, not the portal's: a task is claimable when Valtimo
 * lists it as offered to the caller's team and nobody has it yet, and submittable when Valtimo
 * names the caller as its assignee.
 */
@Service
class TaskListService(
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
    private val clock: Clock = Clock.system(CASE_ZONE),
) {
    fun mine(filter: TaskListFilter): TaskListDto {
        val me = CurrentUser.username()
        val cases = visibleCases()
        val open = valtimo.myOpenTasks().mapNotNull { task -> cases[task.caseDocumentId]?.let { task.toRow(it, me, claimable = true) } }
        val afgerond =
            cases.values.flatMap { case ->
                valtimo.completedTasks(case.id).filter { it.user == me }.map { it.toRow(case) }
            }
        val all = open.sortedBy { it.uiterlijk } + afgerond.sortedByDescending { it.afgerondOp }

        val rows =
            all
                .filter { filter.status == null || it.status == filter.status }
                .filter { filter.soort == null || it.dossier.soort == filter.soort }
                .filter { filter.voor == null || it.voor == filter.voor }
                .filter { r ->
                    filter.q.isNullOrBlank() ||
                        listOf(r.naam, r.dossier.naam, r.dossier.zaaknummer).any { it.contains(filter.q, ignoreCase = true) }
                }

        return TaskListDto(
            rows = rows,
            soortOptions =
                all
                    .map { it.dossier.soort }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .sorted(),
            voorOptions = all.mapNotNull { it.voor }.distinct().sorted(),
            openCount = open.size.toLong(),
            totalCount = rows.size.toLong(),
        )
    }

    fun forCase(caseId: String): CaseTasksDto {
        val case = visibleCases()[caseId] ?: throw CaseNotFoundException(caseId)
        val me = CurrentUser.username()
        val claimable = valtimo.myOpenTasks().map { it.id }.toSet()
        return CaseTasksDto(
            open =
                valtimo
                    .tasks(ALL)
                    .filter { it.caseDocumentId == caseId }
                    .map { it.toRow(case, me, claimable = it.id in claimable) }
                    .sortedBy { it.uiterlijk },
            afgerond = valtimo.completedTasks(caseId).map { it.toRow(case) }.sortedByDescending { it.afgerondOp },
        )
    }

    private fun visibleCases(): Map<String, TaskCaseDto> =
        valtimo.searchCases().map { it.toCaseRow(props) }.associate {
            it.id to TaskCaseDto(id = it.id, naam = it.naam, zaaknummer = it.zaaknummer, soort = it.soort)
        }

    private fun ValtimoTask.toRow(
        case: TaskCaseDto,
        me: String,
        claimable: Boolean,
    ): TaskRowDto {
        // Valtimo parses the BPMN's date string at UTC midnight, so the UTC date is the deadline.
        val uiterlijk = due?.let { Instant.parse(it).atOffset(ZoneOffset.UTC).toLocalDate() }
        return TaskRowDto(
            id = id,
            naam = name,
            beschrijving = description,
            status = OPEN,
            dossier = case,
            voor = assignedTeam?.title,
            uiterlijk = uiterlijk?.toString(),
            verlopen = uiterlijk != null && uiterlijk.isBefore(LocalDate.now(clock)),
            assignee = assignee,
            canClaim = claimable && assignee == null,
            canSubmit = assignee == me,
            afgerondOp = null,
            afgerondDoor = null,
        )
    }

    private fun ValtimoAuditEvent.toRow(case: TaskCaseDto): TaskRowDto =
        TaskRowDto(
            id = null,
            naam = taskName.orEmpty(),
            beschrijving = null,
            status = AFGEROND,
            dossier = case,
            voor = null,
            uiterlijk = null,
            verlopen = false,
            assignee = null,
            canClaim = false,
            canSubmit = false,
            afgerondOp = occurredOn,
            afgerondDoor = user,
        )

    companion object {
        private const val ALL = "ALL"
    }
}
