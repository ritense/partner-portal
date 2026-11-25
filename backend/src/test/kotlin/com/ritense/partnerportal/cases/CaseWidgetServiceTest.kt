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

package com.ritense.partnerportal.cases

import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.valtimo.ValtimoClient
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.http.HttpStatus
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import tools.jackson.databind.ObjectMapper

class CaseWidgetServiceTest {
    private val valtimo: ValtimoClient = mock()
    private val mapper = ObjectMapper()
    private val service = CaseWidgetService(valtimo)

    @Test
    fun `forwards each widget's config and resolved data as raw JSON`() {
        val config =
            mapper.readTree(
                """
                {
                  "key": "gegevens",
                  "widgets": [
                    { "type": "fields", "key": "geneesmiddel", "title": "Geneesmiddel",
                      "width": 2, "color": "WHITE", "highContrast": false,
                      "icon": "file-document-outline", "isCompact": true,
                      "properties": { "columns": [ [ { "key": "naam", "value": "doc:naam" } ] ] } }
                  ]
                }
                """.trimIndent(),
            )
        whenever(valtimo.widgetTabConfig("doc-1", "gegevens")).thenReturn(config)
        whenever(valtimo.widgetData("doc-1", "gegevens", "geneesmiddel"))
            .thenReturn(mapper.readTree("""{ "naam": "Velatrimab" }"""))

        val result = service.widgetTab("doc-1", "gegevens")

        result.key shouldBe "gegevens"
        val widget = result.widgets.single()
        widget.key shouldBe "geneesmiddel"
        widget.widgetType shouldBe "fields"
        widget.title shouldBe "Geneesmiddel"
        widget.width shouldBe 2L
        widget.color shouldBe "WHITE"
        widget.highContrast shouldBe false
        widget.icon shouldBe "file-document-outline"
        widget.isCompact shouldBe true
        // properties and data are forwarded as raw JSON the renderer parses, not reshaped.
        mapper.readTree(widget.properties).path("columns").isArray shouldBe true
        mapper.readTree(widget.data).path("naam").asString() shouldBe "Velatrimab"
    }

    @Test
    fun `does not request data for widget types Valtimo has no data provider for`() {
        val config =
            mapper.readTree(
                """
                {
                  "key": "gegevens",
                  "widgets": [
                    { "type": "divider", "key": "aanvraag", "title": "Aanvraag", "width": 4 },
                    { "type": "text", "key": "toelichting", "title": "Toelichting", "width": 2,
                      "properties": { "content": "Tekst" } },
                    { "type": "custom", "key": "taken", "title": "Taken", "width": 4,
                      "properties": { "componentKey": "taken", "componentValue": {} } }
                  ]
                }
                """.trimIndent(),
            )
        whenever(valtimo.widgetTabConfig("doc-1", "gegevens")).thenReturn(config)

        val result = service.widgetTab("doc-1", "gegevens")

        result.widgets.map { it.data } shouldBe listOf("null", "null", "null")
        result.widgets.first().icon shouldBe null
        verify(valtimo, never()).widgetData(any(), any(), any())
    }

    @Test
    fun `maps a Valtimo 403 to a neutral not-found`() {
        whenever(valtimo.widgetTabConfig("doc-x", "gegevens"))
            .thenThrow(HttpClientErrorException(HttpStatus.FORBIDDEN))

        shouldThrow<CaseNotFoundException> { service.widgetTab("doc-x", "gegevens") }
    }

    private val twoWidgetTab =
        mapper.readTree(
            """
            {
              "key": "gegevens",
              "widgets": [
                { "type": "metroline", "key": "voortgang", "title": "Voortgang", "width": 4,
                  "properties": { "orientation": "HORIZONTAL", "mode": "ZAAKSTATUS" } },
                { "type": "fields", "key": "geneesmiddel", "title": "Geneesmiddel", "width": 2,
                  "properties": { "columns": [] } }
              ]
            }
            """.trimIndent(),
        )

    @Test
    fun `marks only the widget whose data Valtimo failed on with a 5xx`() {
        whenever(valtimo.widgetTabConfig("doc-1", "gegevens")).thenReturn(twoWidgetTab)
        whenever(valtimo.widgetData("doc-1", "gegevens", "voortgang"))
            .thenThrow(HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR))
        whenever(valtimo.widgetData("doc-1", "gegevens", "geneesmiddel"))
            .thenReturn(mapper.readTree("""{ "naam": "Velatrimab" }"""))

        val (failed, intact) = service.widgetTab("doc-1", "gegevens").widgets

        failed.dataError shouldBe true
        failed.data shouldBe "null"
        intact.dataError shouldBe null
        mapper.readTree(intact.data).path("naam").asString() shouldBe "Velatrimab"
    }

    @Test
    fun `maps a Valtimo 403 on widget data to a neutral not-found`() {
        whenever(valtimo.widgetTabConfig("doc-1", "gegevens")).thenReturn(twoWidgetTab)
        whenever(valtimo.widgetData("doc-1", "gegevens", "voortgang"))
            .thenThrow(HttpClientErrorException(HttpStatus.FORBIDDEN))

        shouldThrow<CaseNotFoundException> { service.widgetTab("doc-1", "gegevens") }
    }

    @Test
    fun `maps a Valtimo 404 on widget data to a neutral not-found`() {
        whenever(valtimo.widgetTabConfig("doc-1", "gegevens")).thenReturn(twoWidgetTab)
        whenever(valtimo.widgetData("doc-1", "gegevens", "voortgang"))
            .thenThrow(HttpClientErrorException(HttpStatus.NOT_FOUND))

        shouldThrow<CaseNotFoundException> { service.widgetTab("doc-1", "gegevens") }
    }
}
