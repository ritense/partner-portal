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

package com.ritense.partnerportal.forms

import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/**
 * A file attached to one `bestanden` field of a form tab. Multipart, which Wirespec cannot
 * express — hence hand-written, like the document and task uploads.
 *
 * The answer is the entry the browser puts into the shared value; there is no companion DELETE,
 * because removing a file from a field is an edit of that value and travels over the room's own
 * socket like every other edit. What it does *not* do is take the file off the case — see
 * [FormService.uploadFile].
 */
@RestController
class FormFileController(
    private val forms: FormService,
) {
    @PostMapping(UPLOAD_PATH, consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun upload(
        @PathVariable caseId: String,
        @PathVariable formKey: String,
        @PathVariable sectionKey: String,
        @PathVariable fieldKey: String,
        @RequestPart("file") file: MultipartFile,
    ): ResponseEntity<FormFile> =
        ResponseEntity
            .status(HttpStatus.CREATED)
            .body(forms.uploadFile(caseId, formKey, sectionKey, fieldKey, file))

    companion object {
        const val UPLOAD_PATH = "/api/v1/cases/{caseId}/forms/{formKey}/sections/{sectionKey}/fields/{fieldKey}/files"
    }
}
