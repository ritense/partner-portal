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

import com.ritense.partnerportal.api.generated.model.PluginDataRequestDto
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.valtimo.ValtimoClient
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.http.HttpStatus
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import tools.jackson.databind.ObjectMapper

class PluginTabServiceTest {
    private val valtimo: ValtimoClient = mock()
    private val caseDetailService: CaseDetailService = mock()
    private val mapper = ObjectMapper()

    /**
     * The plugin host is the one dependency of this service that is not a Valtimo call, so it is
     * the one thing worth standing up for real rather than mocking: the relay's whole job is the
     * shape of the request it sends and the status it reads back, and a mocked `RestClient`
     * asserts neither.
     */
    private val host =
        MockWebServer().apply {
            start()
        }
    private val service =
        PluginTabService(
            valtimo,
            caseDetailService,
            RestClient.builder().baseUrl(host.url("/").toString().trimEnd('/')).build(),
            mapper,
        )

    @AfterEach
    fun stopHost() = host.shutdown()

    /** What Valtimo answers for a configured `external_plugin` tab, measured at 13.53.0. */
    private fun stubTab(
        caseId: String = "doc-1",
        tabKey: String = "gesprek",
    ) = whenever(valtimo.externalPluginTab(caseId, tabKey)).thenReturn(
        mapper.readTree(
            """
            {
              "bundleUrl": "http://plugin-host.localhost:8091/plugins/ruggespraak/0.1.1/bundles/case-tab.html",
              "configurationId": "$CONFIGURATION_ID",
              "bundleKey": "ruggespraak",
              "context": { "documentId": "$caseId", "caseDefinitionKey": "tsg-instroom",
                           "pluginConfigurationId": "$CONFIGURATION_ID" }
            }
            """.trimIndent(),
        ),
    )

    @Test
    fun `forwards the bundle URL, the configuration id and the context verbatim`() {
        stubTab()

        val result = service.pluginTab("doc-1", "gesprek")

        result.bundleUrl shouldBe
            "http://plugin-host.localhost:8091/plugins/ruggespraak/0.1.1/bundles/case-tab.html"
        result.configurationId shouldBe CONFIGURATION_ID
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

    @Test
    fun `relays one call to the plugin host with the caller's own user token`() {
        stubTab()
        whenever(valtimo.mintUserToken(CONFIGURATION_ID)).thenReturn("user-token-abc")
        host.enqueue(jsonResponse(200, """{"berichten": [], "gelezenTot": null}"""))

        val answer =
            service.data(
                "doc-1",
                "gesprek",
                PluginDataRequestDto(
                    method = "POST",
                    path = "/berichten",
                    query = null,
                    body = """{"tekst": "hallo", "antwoordOp": null}""",
                ),
            )

        answer.status shouldBe 200
        mapper.readTree(answer.body).path("berichten").isArray shouldBe true

        val sent = host.takeRequest()
        // The authority is the BFF's own; only the path comes from the bundleUrl, with
        // `/bundles/case-tab.html` replaced by `/data` the way Valtimo's own host does it.
        sent.path shouldBe "/plugins/ruggespraak/0.1.1/data"
        val body = mapper.readTree(sent.body.readUtf8())
        body.path("configurationId").asString() shouldBe CONFIGURATION_ID
        body.path("userToken").asString() shouldBe "user-token-abc"
        body.path("method").asString() shouldBe "POST"
        body.path("path").asString() shouldBe "/berichten"
        // Raw JSON in, JSON out — not a string holding JSON, which is what the plugin's handlers
        // would choke on.
        body.path("body").path("tekst").asString() shouldBe "hallo"
        body.path("context").path("documentId").asString() shouldBe "doc-1"
        // Absent rather than null: this is what the SDK sends for a request with no query.
        body.has("query") shouldBe false
    }

    @Test
    fun `returns the plugin's own refusal as a 200 envelope carrying its status`() {
        stubTab()
        whenever(valtimo.mintUserToken(CONFIGURATION_ID)).thenReturn("user-token-abc")
        host.enqueue(jsonResponse(403, """{"error": "Dossier niet leesbaar (status 403)"}"""))

        val answer = service.data("doc-1", "gesprek", getRequest("/berichten"))

        // The relay succeeded; the plugin said no. Collapsing the two would turn a refusal the
        // plugin draws its own message for into "the Partnerportaal is broken".
        answer.status shouldBe 403
        answer.body shouldContain "Dossier niet leesbaar"
    }

    @Test
    fun `refuses a case the caller may not see without minting a token`() {
        whenever(caseDetailService.requireVisible("doc-x"))
            .thenThrow(AccessDeniedException("not visible"))

        shouldThrow<CaseNotFoundException> { service.data("doc-x", "gesprek", getRequest("/berichten")) }

        verify(valtimo, never()).mintUserToken(any())
        host.requestCount shouldBe 0
    }

    @Test
    fun `a Valtimo refusal on the tab short-circuits before any token is minted`() {
        whenever(valtimo.externalPluginTab("doc-1", "gesprek"))
            .thenThrow(HttpClientErrorException(HttpStatus.FORBIDDEN))

        shouldThrow<CaseNotFoundException> { service.data("doc-1", "gesprek", getRequest("/berichten")) }

        verify(valtimo, never()).mintUserToken(any())
        host.requestCount shouldBe 0
    }

    @Test
    fun `an empty answer from the plugin host becomes a JSON null rather than an empty string`() {
        stubTab()
        whenever(valtimo.mintUserToken(CONFIGURATION_ID)).thenReturn("user-token-abc")
        host.enqueue(MockResponse().setResponseCode(204))

        val answer = service.data("doc-1", "gesprek", getRequest("/gelezen"))

        // The frame parses this string; "" does not parse and `null` does, which is also what
        // Valtimo's own iframe host hands the plugin for an empty body.
        answer.status shouldBe 204
        answer.body shouldBe "null"
    }

    private fun getRequest(path: String) = PluginDataRequestDto(method = "GET", path = path, query = null, body = null)

    private fun jsonResponse(
        status: Int,
        body: String,
    ) = MockResponse()
        .setResponseCode(status)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private companion object {
        const val CONFIGURATION_ID = "67c31d38-dbfc-4270-834b-9ccf731a83b2"
    }
}
