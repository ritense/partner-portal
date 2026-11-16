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

import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.nio.charset.StandardCharsets

/**
 * The one endpoint in this slice that cannot be expressed in the contract. Wirespec hard-codes
 * `application/json` on every request and every response arm and has no content-type syntax at
 * all, so bytes land in a hand-written `@GetMapping` beside the generated handlers — which is
 * fine, because a `@RestController` implementing a generated `Handler` can declare ordinary
 * Spring MVC methods too. The browser half is equally hand-written, and finally exercises the
 * `application/octet-stream` branch `mutator.ts` has carried unused since the first slice.
 *
 * `application/octet-stream` for everything, deliberately: the portal does not preview files
 * (no PDF viewer in this slice), so every file is a download and a guessed MIME type would only
 * invite the browser to try to render one.
 */
@RestController
class DocumentBinaryController(
    private val documentListService: DocumentListService,
) {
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
        /** Named here so SecurityConfig matches exactly this path and not a prefix of it. */
        const val DOWNLOAD_PATH = "/api/v1/cases/{caseId}/documents/{resourceId}/download"
    }
}
