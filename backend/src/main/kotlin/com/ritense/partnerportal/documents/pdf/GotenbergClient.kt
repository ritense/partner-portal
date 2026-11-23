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

package com.ritense.partnerportal.documents.pdf

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.io.ByteArrayResource
import org.springframework.http.MediaType
import org.springframework.http.client.MultipartBodyBuilder
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient

/**
 * Gotenberg, the one thing in this stack that turns a document into a PDF. It renders and
 * converts; it does not edit, so it plays no part in typing together — that stays the CRDT.
 *
 * Two uses: a committed version gets a PDF/A beside its HTML, the "definitief, niet wijzigbaar"
 * copy (A55, and A29's publication format), and any file on a case can be previewed as a PDF.
 *
 * Unconfigured ([url] blank, the dev loop without the container) it is [enabled] false, and the
 * callers treat that as "no PDF" rather than as an error.
 */
@Component
class GotenbergClient(
    builder: RestClient.Builder,
    @Value("\${partnerportal.gotenberg.url:}") private val url: String,
) {
    private val client: RestClient? = url.takeIf { it.isNotBlank() }?.let { builder.baseUrl(it).build() }

    val enabled: Boolean get() = client != null

    /** Chromium renders the snapshot the editor produced; PDF/A-2b is the archival profile. */
    fun htmlToPdfA(html: String): ByteArray = convert(CHROMIUM_HTML, "index.html", standalone(html).toByteArray(Charsets.UTF_8), PDF_A)

    /** LibreOffice for Word and other Office files; Chromium for HTML; a PDF is returned as is. */
    fun toPdf(
        fileName: String,
        bytes: ByteArray,
    ): ByteArray =
        when (fileName.substringAfterLast('.', "").lowercase()) {
            "pdf" -> bytes
            "html", "htm" -> convert(CHROMIUM_HTML, "index.html", bytes, null)
            else -> convert(LIBREOFFICE, fileName, bytes, null)
        }

    private fun convert(
        route: String,
        fileName: String,
        bytes: ByteArray,
        pdfa: String?,
    ): ByteArray {
        val client = checkNotNull(client) { "Gotenberg is not configured (partnerportal.gotenberg.url)" }
        val parts = MultipartBodyBuilder()
        parts.part("files", NamedBytes(bytes, fileName))
        pdfa?.let { parts.part("pdfa", it) }
        val pdf =
            client
                .post()
                .uri(route)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(parts.build())
                .retrieve()
                .body(ByteArray::class.java)
        logger.debug { "Gotenberg $route: $fileName (${bytes.size} bytes) to ${pdf?.size} bytes of PDF" }
        return checkNotNull(pdf) { "Gotenberg returned no PDF for $fileName" }
    }

    /** Gotenberg names the uploaded part by the resource's filename; Chromium needs `index.html`. */
    private class NamedBytes(
        bytes: ByteArray,
        private val name: String,
    ) : ByteArrayResource(bytes) {
        override fun getFilename(): String = name
    }

    companion object {
        private val logger = KotlinLogging.logger {}

        const val CHROMIUM_HTML = "/forms/chromium/convert/html"
        const val LIBREOFFICE = "/forms/libreoffice/convert"
        const val PDF_A = "PDF/A-2b"

        /**
         * The editor's snapshot is a fragment. Chromium needs a document with a charset to keep
         * the Dutch diacritics, and a page margin so the text is not printed edge to edge.
         */
        fun standalone(html: String): String =
            if (html.trimStart().startsWith("<!doctype", ignoreCase = true) || html.trimStart().startsWith("<html", ignoreCase = true)) {
                html
            } else {
                """<!doctype html><html lang="nl"><head><meta charset="utf-8"><style>
                   |@page { margin: 2cm; } body { font-family: sans-serif; font-size: 11pt; line-height: 1.4; }
                   |table { border-collapse: collapse; } td, th { border: 1px solid #999; padding: 4px; }
                   |</style></head><body>$html</body></html>
                """.trimMargin()
            }
    }
}
