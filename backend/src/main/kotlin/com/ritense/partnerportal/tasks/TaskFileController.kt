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

import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/** Multipart, which Wirespec cannot express — hence hand-written, like the document upload. */
@RestController
class TaskFileController(
    private val taskActionService: TaskActionService,
) {
    @PostMapping(UPLOAD_PATH, consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun upload(
        @PathVariable taskId: String,
        @RequestPart("file") file: MultipartFile,
    ): ResponseEntity<TaskFileDto> = ResponseEntity.status(HttpStatus.CREATED).body(taskActionService.upload(taskId, file))

    companion object {
        const val UPLOAD_PATH = "/api/v1/tasks/{taskId}/files"
    }
}
