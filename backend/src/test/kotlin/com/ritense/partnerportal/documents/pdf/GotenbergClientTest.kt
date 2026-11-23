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

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient

class GotenbergClientTest {
    private val pdf = "%PDF-1.7".toByteArray()

    private fun client(): Pair<GotenbergClient, MockRestServiceServer> {
        val builder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(builder).build()
        return GotenbergClient(builder, "http://gotenberg:3000") to server
    }

    @Test
    fun `a committed version goes to Chromium as index html, asking for PDF A`() {
        val (gotenberg, server) = client()
        server
            .expect(requestTo("http://gotenberg:3000/forms/chromium/convert/html"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().string(containsString("filename=\"index.html\"")))
            .andExpect(content().string(containsString("PDF/A-2b")))
            .andRespond(withSuccess(pdf, MediaType.APPLICATION_PDF))

        gotenberg.htmlToPdfA("<p>Eerste bevinding</p>") shouldBe pdf
        server.verify()
    }

    @Test
    fun `a Word file goes to LibreOffice under its own name, a PDF is not sent at all`() {
        val (gotenberg, server) = client()
        server
            .expect(requestTo("http://gotenberg:3000/forms/libreoffice/convert"))
            .andExpect(content().string(containsString("filename=\"Risicoprofiel.docx\"")))
            .andRespond(withSuccess(pdf, MediaType.APPLICATION_PDF))

        gotenberg.toPdf("Risicoprofiel.docx", "docx".toByteArray()) shouldBe pdf
        gotenberg.toPdf("Rapport.pdf", pdf) shouldBe pdf
        server.verify()
    }

    @Test
    fun `without a URL it is disabled and refuses to convert`() {
        val gotenberg = GotenbergClient(RestClient.builder(), "")

        gotenberg.enabled shouldBe false
        shouldThrow<IllegalStateException> { gotenberg.htmlToPdfA("<p>x</p>") }
    }

    @Test
    fun `a fragment becomes a document with a charset, a full document is left alone`() {
        val wrapped = GotenbergClient.standalone("<p>Patiëntenvereniging</p>")
        wrapped shouldStartWith "<!doctype html>"
        wrapped shouldContain "<meta charset=\"utf-8\">"
        wrapped shouldContain "<p>Patiëntenvereniging</p>"

        val full = "<!DOCTYPE html><html><body>x</body></html>"
        GotenbergClient.standalone(full) shouldBe full
    }
}
