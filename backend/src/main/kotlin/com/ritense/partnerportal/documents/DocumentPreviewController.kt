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

import com.ritense.partnerportal.documents.pdf.GotenbergClient
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.nio.charset.StandardCharsets

/**
 * Any file on a case as a PDF, for reading in the browser without downloading it: a Word file
 * through LibreOffice, a committed HTML version through Chromium, a PDF as it is. The same two
 * checks as the download (case visible, file on that case), in [DocumentListService.download].
 *
 * Hand-written beside [DocumentBinaryController] for the same reason: Wirespec has no binary
 * responses.
 */
@RestController
class DocumentPreviewController(
    private val documentListService: DocumentListService,
    private val gotenberg: GotenbergClient,
) {
    @GetMapping(PREVIEW_PATH)
    fun preview(
        @PathVariable caseId: String,
        @PathVariable resourceId: String,
    ): ResponseEntity<ByteArray> {
        if (!gotenberg.enabled) return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build()
        val content = documentListService.download(caseId, resourceId)
        val pdfName = "${content.fileName.substringBeforeLast('.', content.fileName)}.pdf"
        return ResponseEntity
            .ok()
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition
                    .inline()
                    .filename(pdfName, StandardCharsets.UTF_8)
                    .build()
                    .toString(),
            ).contentType(MediaType.APPLICATION_PDF)
            .body(gotenberg.toPdf(content.fileName, content.bytes))
    }

    companion object {
        const val PREVIEW_PATH = "/api/v1/cases/{caseId}/documents/{resourceId}/preview"
    }
}
