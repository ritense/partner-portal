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
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.valtimo.ValtimoClient
import org.springframework.stereotype.Service

@Service
class TaskActionService(
    private val valtimo: ValtimoClient,
    private val tasks: TaskDetailService,
) {
    fun claim(taskId: String): TaskDetailDto {
        val task = tasks.find(taskId)
        when (task.assignee) {
            null -> valtimo.assign(taskId, CurrentUser.subject())
            CurrentUser.username() -> Unit
            else -> throw TaskAlreadyClaimedException(taskId)
        }
        return tasks.detail(taskId)
    }
}
