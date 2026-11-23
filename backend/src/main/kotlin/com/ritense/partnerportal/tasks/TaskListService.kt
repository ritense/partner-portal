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
import com.ritense.partnerportal.api.generated.model.TaskListDto
import com.ritense.partnerportal.cases.CASE_ZONE
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.forms.FormDefinitionLoader
import com.ritense.partnerportal.valtimo.ValtimoClient
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate

@Service
class TaskListService(
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
    private val forms: FormDefinitionLoader,
    private val clock: Clock = Clock.system(CASE_ZONE),
) {
    fun mine(filter: TaskListFilter): TaskListDto {
        val me = CurrentUser.username()
        val cases = valtimo.visibleTaskCases(props)
        val today = LocalDate.now(clock)
        val definitions = forms.forCase(props.case.definitionKey)
        val open =
            valtimo.myOpenTasks().mapNotNull { task ->
                cases[task.caseDocumentId]?.let { task.toRow(it, me, claimable = true, today, definitions) }
            }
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
        val case = valtimo.visibleTaskCases(props)[caseId] ?: throw CaseNotFoundException(caseId)
        val me = CurrentUser.username()
        val claimable = valtimo.myOpenTasks().map { it.id }.toSet()
        val definitions = forms.forCase(props.case.definitionKey)
        return CaseTasksDto(
            open =
                valtimo
                    .tasks(ALL_TASKS)
                    .filter { it.caseDocumentId == caseId }
                    .map { it.toRow(case, me, claimable = it.id in claimable, LocalDate.now(clock), definitions) }
                    .sortedBy { it.uiterlijk },
            afgerond = valtimo.completedTasks(caseId).map { it.toRow(case) }.sortedByDescending { it.afgerondOp },
        )
    }
}
