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

import com.ritense.partnerportal.api.generated.model.TaskDetailDto
import com.ritense.partnerportal.cases.CASE_ZONE
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate

@Service
class TaskDetailService(
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
    private val clock: Clock = Clock.system(CASE_ZONE),
) {
    /** The open task, provided Valtimo lists it for the caller and its case is one they can see. */
    fun find(taskId: String): ValtimoTask {
        val task = valtimo.tasks(ALL_TASKS).firstOrNull { it.id == taskId } ?: throw TaskNotFoundException(taskId)
        if (task.caseDocumentId !in valtimo.visibleTaskCases(props)) throw TaskNotFoundException(taskId)
        return task
    }

    fun isSectionTask(task: ValtimoTask): Boolean = task.isSectionTask(props)

    fun detail(taskId: String): TaskDetailDto {
        val task = valtimo.tasks(ALL_TASKS).firstOrNull { it.id == taskId } ?: throw TaskNotFoundException(taskId)
        val case = valtimo.visibleTaskCases(props)[task.caseDocumentId] ?: throw TaskNotFoundException(taskId)
        val claimable = valtimo.myOpenTasks().any { it.id == taskId }
        val row = task.toRow(case, CurrentUser.username(), claimable, LocalDate.now(clock), props)
        return TaskDetailDto(
            task = row,
            formDefinition =
                if (row.sectionTask) {
                    null
                } else {
                    valtimo
                        .taskForm(taskId)
                        ?.properties
                        ?.prefilledForm
                        ?.toString()
                },
            readOnly = !row.canSubmit,
        )
    }
}
