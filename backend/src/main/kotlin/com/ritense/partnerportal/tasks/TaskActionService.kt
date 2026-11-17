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
import com.ritense.partnerportal.documents.displayName
import com.ritense.partnerportal.valtimo.ValtimoClient
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile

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

    /**
     * Stages a file for the task's form: stored and registered, but not attached to the case —
     * submitting the form attaches it, credited to the submitter. A file never submitted stays an
     * unattached resource, the same accepted garbage as an abandoned document upload.
     */
    fun upload(
        taskId: String,
        file: MultipartFile,
    ): TaskFileDto {
        requireMine(taskId)
        val name = file.displayName()
        val bytes = file.bytes
        val signed = valtimo.signUpload(name)
        valtimo.putBytes(signed.url, bytes)
        val resourceId = valtimo.registerResource(signed.key, name, bytes.size.toLong())
        logger.info { "Staged '$name' ($resourceId) for task $taskId" }
        return TaskFileDto(
            name = name,
            originalName = name,
            size = bytes.size.toLong(),
            type = file.contentType ?: MediaType.APPLICATION_OCTET_STREAM_VALUE,
            data = TaskFileData(resourceId),
        )
    }

    private fun requireMine(taskId: String) {
        if (tasks.find(taskId).assignee != CurrentUser.username()) throw TaskNotClaimedException(taskId)
    }

    companion object {
        private val logger = KotlinLogging.logger {}
    }
}

/** The value a FormIO `file` component submits; `data.resourceId` is what Valtimo attaches. */
data class TaskFileDto(
    val name: String,
    val originalName: String,
    val size: Long,
    val type: String,
    val storage: String = "url",
    val data: TaskFileData,
)

data class TaskFileData(
    val resourceId: String,
)
