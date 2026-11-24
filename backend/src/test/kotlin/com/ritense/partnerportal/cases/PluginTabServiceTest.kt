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
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.client.HttpClientErrorException
import tools.jackson.databind.ObjectMapper

class PluginTabServiceTest {
    private val valtimo: ValtimoClient = mock()
    private val caseDetailService: CaseDetailService = mock()
    private val mapper = ObjectMapper()
    private val service = PluginTabService(valtimo, caseDetailService)

    @Test
    fun `forwards the bundle URL, the configuration id and the context verbatim`() {
        whenever(valtimo.externalPluginTab("doc-1", "gesprek")).thenReturn(
            mapper.readTree(
                """
                {
                  "bundleUrl": "http://plugin-host.localhost:8091/plugins/ruggespraak/0.1.1/bundles/case-tab.html",
                  "configurationId": "67c31d38-dbfc-4270-834b-9ccf731a83b2",
                  "bundleKey": "ruggespraak",
                  "context": { "documentId": "doc-1", "caseDefinitionKey": "tsg-instroom",
                               "pluginConfigurationId": "67c31d38-dbfc-4270-834b-9ccf731a83b2" }
                }
                """.trimIndent(),
            ),
        )

        val result = service.pluginTab("doc-1", "gesprek")

        result.bundleUrl shouldBe
            "http://plugin-host.localhost:8091/plugins/ruggespraak/0.1.1/bundles/case-tab.html"
        result.configurationId shouldBe "67c31d38-dbfc-4270-834b-9ccf731a83b2"
        // The context is raw JSON the frame gets back unchanged, not a shape the portal models.
        val context = mapper.readTree(result.context)
        context.path("documentId").asString() shouldBe "doc-1"
        context.path("caseDefinitionKey").asString() shouldBe "tsg-instroom"
    }

    @Test
    fun `asks whether the case is visible before asking Valtimo for the tab`() {
        whenever(caseDetailService.requireVisible("doc-x"))
            .thenThrow(AccessDeniedException("not visible"))

        shouldThrow<CaseNotFoundException> { service.pluginTab("doc-x", "gesprek") }

        // A refusal that never reaches Valtimo is still a neutral 404, and costs no upstream call.
        verify(valtimo, never()).externalPluginTab(any(), any())
    }

    @Test
    fun `maps a Valtimo 403 to a neutral not-found`() {
        whenever(valtimo.externalPluginTab("doc-x", "gesprek"))
            .thenThrow(HttpClientErrorException(HttpStatus.FORBIDDEN))

        shouldThrow<CaseNotFoundException> { service.pluginTab("doc-x", "gesprek") }
    }

    @Test
    fun `maps a Valtimo 404 to a neutral not-found`() {
        whenever(valtimo.externalPluginTab("doc-1", "does-not-exist"))
            .thenThrow(HttpClientErrorException(HttpStatus.NOT_FOUND))

        shouldThrow<CaseNotFoundException> { service.pluginTab("doc-1", "does-not-exist") }
    }

    @Test
    fun `lets any other Valtimo failure through unchanged`() {
        whenever(valtimo.externalPluginTab("doc-1", "gesprek"))
            .thenThrow(HttpClientErrorException(HttpStatus.BAD_GATEWAY))

        shouldThrow<HttpClientErrorException> { service.pluginTab("doc-1", "gesprek") }
    }
}
