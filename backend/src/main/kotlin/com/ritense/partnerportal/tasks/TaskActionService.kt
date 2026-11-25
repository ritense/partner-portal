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
import com.ritense.partnerportal.api.generated.model.TaskSubmittedDto
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.documents.displayName
import com.ritense.partnerportal.tasks.persistence.PpTaskUpload
import com.ritense.partnerportal.tasks.persistence.PpTaskUploadRepository
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.multipart.MultipartFile
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.time.Clock
import java.time.Instant
import java.util.UUID

@Service
class TaskActionService(
    private val valtimo: ValtimoClient,
    private val tasks: TaskDetailService,
    private val uploads: PpTaskUploadRepository,
    private val clock: Clock = Clock.systemUTC(),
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
     * submitting the form attaches it, credited to the submitter. The staging is recorded, because
     * the submit may attach nothing else (see the pp_task_upload migration).
     */
    fun upload(
        taskId: String,
        file: MultipartFile,
    ): TaskFileDto {
        requireMine(taskId)
        val name = file.displayName()
        if (name.substringAfterLast('.', "").lowercase() !in ATTACHMENT_EXTENSIONS) {
            throw UnsupportedAttachmentTypeException(name)
        }
        val bytes = file.bytes
        val signed = valtimo.signUpload(name)
        valtimo.putBytes(signed.url, bytes)
        val resourceId = valtimo.registerResource(signed.key, name, bytes.size.toLong())
        uploads.save(PpTaskUpload(UUID.fromString(resourceId), taskId, CurrentUser.username(), Instant.now(clock)))
        logger.info { "Staged '$name' ($resourceId) for task $taskId" }
        return TaskFileDto(
            name = name,
            originalName = name,
            size = bytes.size.toLong(),
            type = file.contentType ?: MediaType.APPLICATION_OCTET_STREAM_VALUE,
            data = TaskFileData(resourceId),
        )
    }

    /**
     * Valtimo writes every field it is given that maps onto the case, so only the keys of the
     * task's own form go through, and a file value may only name a file staged for this task by
     * this user.
     */
    fun submit(
        taskId: String,
        json: String,
    ): TaskSubmittedDto {
        val task = requireMine(taskId)
        val caseId = task.caseDocumentId ?: throw TaskNotFoundException(taskId)
        val link = valtimo.taskForm(taskId) ?: error("Task $taskId has no form to submit")
        val fields = FormFields.of(link.properties.prefilledForm)

        val submitted = parseObject(json)
        val data = mapper.createObjectNode()
        fields.inputs.forEach { key -> valueAt(submitted, key)?.let { putAt(data, key, it.deepCopy()) } }
        requireStaged(taskId, fields.files.mapNotNull { valueAt(data, it) })

        val errors =
            try {
                valtimo.submitTaskForm(link.processLinkId, caseId, taskId, data)
            } catch (exception: HttpClientErrorException) {
                listOf(exception.responseBodyAsString.ifBlank { exception.statusText })
            }
        if (errors.isNotEmpty()) throw TaskSubmissionRefusedException(taskId, errors.joinToString("; "))

        uploads.deleteAllByTaskId(taskId)
        logger.info { "Task $taskId submitted on case $caseId" }
        return TaskSubmittedDto(caseId = caseId)
    }

    private fun requireMine(taskId: String): ValtimoTask {
        val task = tasks.find(taskId)
        if (tasks.isSectionTask(task)) throw SectionTaskException(taskId)
        if (task.assignee != CurrentUser.username()) throw TaskNotClaimedException(taskId)
        return task
    }

    /** FormIO reads a dotted key (`pv.maatregel.titel`) as a path into nested objects. */
    private fun valueAt(
        node: JsonNode,
        key: String,
    ): JsonNode? =
        key.split('.').fold(node as JsonNode?) { current, part ->
            current?.takeIf { it.isObject }?.get(part)
        }

    private fun putAt(
        node: ObjectNode,
        key: String,
        value: JsonNode,
    ) {
        val parts = key.split('.')
        val parent =
            parts.dropLast(1).fold(node) { current, part ->
                current.get(part) as? ObjectNode ?: current.putObject(part)
            }
        val existing = parent.get(parts.last())
        if (existing is ObjectNode && value is ObjectNode) existing.setAll(value) else parent.set(parts.last(), value)
    }

    private fun parseObject(json: String): ObjectNode =
        try {
            mapper.readTree(json) as? ObjectNode
        } catch (_: JacksonException) {
            null
        } ?: throw IllegalArgumentException("The form data is not a JSON object")

    private fun requireStaged(
        taskId: String,
        fileValues: List<JsonNode>,
    ) {
        val staged =
            uploads
                .findAllByTaskIdAndUsername(taskId, CurrentUser.username())
                .map { it.resourceId.toString() }
                .toSet()
        val named =
            fileValues.flatMap { value ->
                require(value.isArray) { "A file field must hold a list" }
                (0 until value.size()).map {
                    value
                        .get(it)
                        .path("data")
                        .path("resourceId")
                        .asString("")
                }
            }
        require(named.all { it in staged }) { "Onbekende bijlage" }
    }

    companion object {
        private val logger = KotlinLogging.logger {}
        private val mapper = JsonMapper.builder().build()
        private val ATTACHMENT_EXTENSIONS =
            setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "png", "jpg", "jpeg")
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

/**
 * The input keys of a FormIO definition, found through nested layout components. `deadline` is
 * prefill-only (the form reads it to decide whether the delay reason is required) and is never
 * sent back.
 */
internal data class FormFields(
    val inputs: List<String>,
    val files: List<String>,
) {
    companion object {
        private const val PREFILL_ONLY = "deadline"

        fun of(definition: JsonNode?): FormFields {
            val components = mutableListOf<JsonNode>()
            definition?.let { collect(it, components) }
            val inputs =
                components.filter {
                    it.path("input").asBoolean(false) &&
                        it.path("type").asString("") != "button" &&
                        it.path("key").asString("") !in setOf("", PREFILL_ONLY)
                }
            return FormFields(
                inputs = inputs.map { it.path("key").asString() }.distinct(),
                files = inputs.filter { it.path("type").asString("") == "file" }.map { it.path("key").asString() },
            )
        }

        private fun collect(
            node: JsonNode,
            into: MutableList<JsonNode>,
        ) {
            if (node.isArray) {
                (0 until node.size()).forEach { collect(node.get(it), into) }
                return
            }
            if (!node.isObject) return
            if (node.has("key") && node.has("type")) into.add(node)
            listOf("components", "columns", "rows").forEach { child -> node.get(child)?.let { collect(it, into) } }
        }
    }
}
