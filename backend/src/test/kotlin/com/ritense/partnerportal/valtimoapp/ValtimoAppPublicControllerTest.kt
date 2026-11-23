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

package com.ritense.partnerportal.valtimoapp

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

/** The gate in front of every data route: configuration, user token, and a case in the context. */
class ValtimoAppPublicControllerTest {
    private val mapper = JsonMapper.builder().build()
    private val registry = ValtimoAppRegistry()
    private val gateway: ValtimoAppGateway = mock()
    private val documents: ValtimoAppDocumentService = mock()
    private val controller = ValtimoAppPublicController(registry, gateway, documents, mapper, RestClient.builder(), "http://pp-frontend")

    private val caseId = "a93c63fa-a9f4-4f48-b7ac-63d03a046ee5"

    private fun request(
        configurationId: String = "config-1",
        userToken: String = "user-token",
        documentId: String = caseId,
        path: String = "/documenten",
    ) = mapper.readTree(
        """{"configurationId":"$configurationId","method":"GET","path":"$path","userToken":"$userToken",
           "context":{"documentId":"$documentId"}}""",
    )

    private fun configured() = registry.put(ValtimoAppRegistry.Configuration("config-1", "0.1.0", "http://valtimo:8080", null))

    @Test
    fun `a configuration Valtimo never pushed is refused before anything is asked`() {
        controller.data(request()).statusCode shouldBe HttpStatus.FORBIDDEN
        verifyNoInteractions(gateway, documents)
    }

    @Test
    fun `a token Valtimo rejects is a 401, an unreachable Valtimo a 503`() {
        configured()
        whenever(gateway.introspect(any(), any())).thenThrow(
            HttpClientErrorException.create(HttpStatus.UNAUTHORIZED, "Unauthorized", HttpHeaders.EMPTY, ByteArray(0), null),
        )
        controller.data(request()).statusCode shouldBe HttpStatus.UNAUTHORIZED

        doThrow(IllegalStateException("connection refused")).whenever(gateway).introspect(any(), any())
        controller.data(request()).statusCode shouldBe HttpStatus.SERVICE_UNAVAILABLE
        verify(documents, never()).documents(any(), any())
    }

    @Test
    fun `a token minted for another configuration is refused`() {
        configured()
        whenever(gateway.introspect("http://valtimo:8080", "user-token"))
            .thenReturn(ValtimoAppGateway.Introspection(subject = "r.dekker", configurationId = "config-2"))
        controller.data(request()).statusCode shouldBe HttpStatus.FORBIDDEN
    }

    @Test
    fun `a vouched-for user gets the case's documents, as that user`() {
        configured()
        whenever(gateway.introspect("http://valtimo:8080", "user-token"))
            .thenReturn(ValtimoAppGateway.Introspection(subject = "r.dekker", configurationId = "config-1"))
        val call = ValtimoAppGateway.Call("http://valtimo:8080", "user-token", "r.dekker")
        whenever(documents.documents(call, caseId)).thenReturn(emptyList())

        controller.data(request()).statusCode shouldBe HttpStatus.OK
        verify(documents).documents(call, caseId)
    }

    @Test
    fun `Valtimo refusing the case is a 403 for the tab`() {
        configured()
        whenever(gateway.introspect(any(), any()))
            .thenReturn(ValtimoAppGateway.Introspection(subject = "s.bakker", configurationId = "config-1"))
        whenever(documents.documents(any(), any())).thenThrow(
            HttpClientErrorException.create(HttpStatus.FORBIDDEN, "Forbidden", HttpHeaders.EMPTY, ByteArray(0), null),
        )
        controller.data(request()).statusCode shouldBe HttpStatus.FORBIDDEN
    }
}
