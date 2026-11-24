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

package com.ritense.partnerportal.documents

import com.ritense.partnerportal.api.generated.model.DocumentVersionDto
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/**
 * `Versie vastleggen`, the third endpoint the contract cannot hold: a committed version is a file,
 * so the request carries bytes rather than a string, and Wirespec hard-codes `application/json`
 * with no content-type syntax. Hand-written beside the generated list handler, exactly as the
 * document upload sits beside the generated documents list.
 *
 * One part and no format field. The bytes are whatever type the live document is — the browser
 * converts the editor back out to it — and the name those bytes are stored under is derived from
 * the live file's own name in [DocumentVersionService], so nothing about the format crosses the
 * wire for the two sides to disagree about.
 */
@RestController
class DocumentVersionBinaryController(
    private val versions: DocumentVersionService,
) {
    @PostMapping(COMMIT_PATH, consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun commit(
        @PathVariable documentId: String,
        @RequestPart("file") file: MultipartFile,
    ): ResponseEntity<DocumentVersionDto> =
        ResponseEntity
            .status(HttpStatus.CREATED)
            .body(versions.commit(documentId(documentId), file.bytes))

    companion object {
        /**
         * The generated `ListDocumentVersions` path, one method along. Its `pathTemplate` is an
         * `override val` rather than a `const`, so it cannot go in an annotation and is repeated
         * here; SecurityConfig then matches this constant rather than a third copy.
         */
        const val COMMIT_PATH = "/api/v1/documents/{documentId}/versions"
    }
}
