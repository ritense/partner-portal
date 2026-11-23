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

import com.ritense.partnerportal.api.generated.model.TaskCaseDto
import com.ritense.partnerportal.api.generated.model.TaskRowDto
import com.ritense.partnerportal.cases.toCaseRow
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.forms.FormDefinition
import com.ritense.partnerportal.tasks.TaskListFilter.Companion.AFGEROND
import com.ritense.partnerportal.tasks.TaskListFilter.Companion.OPEN
import com.ritense.partnerportal.valtimo.ValtimoAuditEvent
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** `ALL` = every open task Valtimo lets the caller see, which PBAC scopes to their cases. */
internal const val ALL_TASKS = "ALL"

internal fun ValtimoClient.visibleTaskCases(props: PartnerPortalProperties): Map<String, TaskCaseDto> =
    searchCases().map { it.toCaseRow(props) }.associate {
        it.id to TaskCaseDto(id = it.id, naam = it.naam, zaaknummer = it.zaaknummer, soort = it.soort)
    }

/**
 * Who may claim or submit is Valtimo's answer, not the portal's: a task is claimable when Valtimo
 * lists it as offered to the caller and nobody has it yet, and submittable when Valtimo names the
 * caller as its assignee. A task whose key is a form's task key links to that form as well.
 */
internal fun ValtimoTask.toRow(
    case: TaskCaseDto,
    me: String,
    claimable: Boolean,
    today: LocalDate,
    forms: List<FormDefinition>,
): TaskRowDto {
    // Valtimo parses the BPMN's date string at UTC midnight, so the UTC date is the deadline.
    val uiterlijk = due?.let { Instant.parse(it).atOffset(ZoneOffset.UTC).toLocalDate() }
    val form = taskDefinitionKey?.let { key -> forms.firstOrNull { it.taskKey == key } }
    return TaskRowDto(
        id = id,
        naam = name,
        beschrijving = description,
        status = OPEN,
        dossier = case,
        voor = assignedTeam?.title,
        uiterlijk = uiterlijk?.toString(),
        verlopen = uiterlijk != null && uiterlijk.isBefore(today),
        assignee = assignee,
        canClaim = claimable && assignee == null,
        canSubmit = assignee == me,
        formKey = form?.key,
        formTab = form?.widget?.tab,
        afgerondOp = null,
        afgerondDoor = null,
    )
}

internal fun ValtimoAuditEvent.toRow(case: TaskCaseDto): TaskRowDto =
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
        formKey = null,
        formTab = null,
        afgerondOp = occurredOn,
        afgerondDoor = user,
    )
