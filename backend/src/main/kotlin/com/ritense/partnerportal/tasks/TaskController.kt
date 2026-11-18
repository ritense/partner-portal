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

import com.ritense.partnerportal.api.generated.endpoint.ClaimTask
import com.ritense.partnerportal.api.generated.endpoint.GetCaseTasks
import com.ritense.partnerportal.api.generated.endpoint.GetTask
import com.ritense.partnerportal.api.generated.endpoint.GetTasks
import com.ritense.partnerportal.api.generated.endpoint.SubmitTask
import org.springframework.web.bind.annotation.RestController

interface TaskApi :
    GetTasks.Handler,
    GetCaseTasks.Handler,
    GetTask.Handler,
    ClaimTask.Handler,
    SubmitTask.Handler

@RestController
class TaskController(
    private val taskListService: TaskListService,
    private val taskDetailService: TaskDetailService,
    private val taskActionService: TaskActionService,
) : TaskApi {
    override suspend fun submitTask(request: SubmitTask.Request): SubmitTask.Response<*> =
        SubmitTask.Response200(body = taskActionService.submit(request.path.taskId, request.body.data))

    override suspend fun claimTask(request: ClaimTask.Request): ClaimTask.Response<*> =
        ClaimTask.Response200(body = taskActionService.claim(request.path.taskId))

    override suspend fun getTask(request: GetTask.Request): GetTask.Response<*> =
        GetTask.Response200(body = taskDetailService.detail(request.path.taskId))

    override suspend fun getTasks(request: GetTasks.Request): GetTasks.Response<*> =
        GetTasks.Response200(
            body =
                taskListService.mine(
                    TaskListFilter(
                        status = request.queries.status,
                        soort = request.queries.soort,
                        voor = request.queries.voor,
                        q = request.queries.q,
                    ),
                ),
        )

    override suspend fun getCaseTasks(request: GetCaseTasks.Request): GetCaseTasks.Response<*> =
        GetCaseTasks.Response200(body = taskListService.forCase(request.path.caseId))
}
