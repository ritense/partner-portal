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

import com.ritense.partnerportal.api.generated.model.CaseDocumentDto
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.nio.charset.StandardCharsets

/**
 * The two endpoints that cannot be expressed in the contract. Wirespec hard-codes
 * `application/json` on every request and every response arm and has no content-type syntax at
 * all, so bytes land in hand-written mappings beside the generated handlers — which is fine,
 * because a `@RestController` implementing a generated `Handler` can declare ordinary Spring MVC
 * methods too. The browser half is equally hand-written: the download finally exercises the
 * `application/octet-stream` branch `mutator.ts` has carried unused since the first slice, and
 * the upload is the `FormData` branch next to it, which deliberately sets no `Content-Type` so
 * the browser can pick the multipart boundary.
 *
 * `application/octet-stream` on the way out, deliberately: the portal does not preview files
 * (no PDF viewer in this slice), so every file is a download and a guessed MIME type would only
 * invite the browser to try to render one.
 */
@RestController
class DocumentBinaryController(
    private val documentListService: DocumentListService,
    private val documentUploadService: DocumentUploadService,
) {
    /**
     * The answer is the new row, ready to append to the table — the same shape the list returns,
     * read back from Valtimo rather than assembled here.
     *
     * A refusal from Valtimo arrives as its own status; over the multipart ceiling is a 413 from
     * [com.ritense.partnerportal.exceptions.AppExceptionHandler]. There is no 200 branch: an
     * upload either created a file on this case or it failed.
     */
    @PostMapping(UPLOAD_PATH, consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun upload(
        @PathVariable caseId: String,
        @RequestPart("file") file: MultipartFile,
    ): ResponseEntity<CaseDocumentDto> =
        ResponseEntity
            .status(HttpStatus.CREATED)
            .body(documentUploadService.upload(caseId, file))

    @GetMapping(DOWNLOAD_PATH, produces = [MediaType.APPLICATION_OCTET_STREAM_VALUE])
    fun download(
        @PathVariable caseId: String,
        @PathVariable resourceId: String,
    ): ResponseEntity<ByteArray> {
        val content = documentListService.download(caseId, resourceId)
        return ResponseEntity
            .ok()
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                // RFC 6266 filename*, so a Dutch filename with spaces or diacritics survives.
                ContentDisposition
                    .attachment()
                    .filename(content.fileName, StandardCharsets.UTF_8)
                    .build()
                    .toString(),
            ).contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(content.bytes)
    }

    companion object {
        /** Named here so SecurityConfig matches exactly these paths and not a prefix of them. */
        const val DOWNLOAD_PATH = "/api/v1/cases/{caseId}/documents/{resourceId}/download"

        /**
         * The same path as the generated `GetCaseDocuments` handler, one method along: listing
         * and adding are the same collection. The generated `pathTemplate` is an `override val`
         * rather than a `const`, so it cannot go in an annotation and the string is repeated
         * here — SecurityConfig then matches this constant rather than a third copy.
         */
        const val UPLOAD_PATH = "/api/v1/cases/{caseId}/documents"
    }
}
