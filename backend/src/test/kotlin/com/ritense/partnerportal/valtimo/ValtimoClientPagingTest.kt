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

package com.ritense.partnerportal.valtimo

import com.ritense.partnerportal.cases.testProperties
import io.kotest.matchers.shouldBe
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClient

/**
 * Paging, against a Valtimo that answers in pages. Worth standing a server up for rather than
 * mocking: what is being asserted is the sequence of requests the client makes, which a mocked
 * `RestClient` would not have to produce.
 *
 * The case this protects is the coördinator's. Every paged read here is filtered by the portal
 * afterwards — the tasks of *this* case — so a row on page two used to be a row that did not
 * exist, and their `filter=ALL` is the one list long enough to have a page two.
 */
class ValtimoClientPagingTest {
    private val valtimo = MockWebServer().apply { start() }

    private val props =
        testProperties().let { it.copy(valtimo = it.valtimo.copy(pageSize = 2)) }

    private val client =
        ValtimoClient(
            rest = RestClient.builder().baseUrl(valtimo.url("/").toString().trimEnd('/')).build(),
            objectStore = RestClient.builder().build(),
            background = RestClient.builder().build(),
            props = props,
        )

    @AfterEach
    fun stop() = valtimo.shutdown()

    private fun task(id: String) = """{"id": "$id", "caseDocumentId": "case-1", "taskDefinitionKey": "form-risicoduiding-fms"}"""

    private fun page(
        total: Int,
        vararg taskIds: String,
    ) = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(
            """
            {
              "content": [${taskIds.joinToString(",") { task(it) }}],
              "totalElements": $total
            }
            """.trimIndent(),
        )

    @Test
    fun `every page of tasks is read, not only the first`() {
        valtimo.enqueue(page(3, "t-1", "t-2"))
        valtimo.enqueue(page(3, "t-3"))

        client.tasks("ALL").map { it.id } shouldBe listOf("t-1", "t-2", "t-3")

        valtimo.takeRequest().path shouldBe "/api/v2/task?filter=ALL&page=0&size=2"
        valtimo.takeRequest().path shouldBe "/api/v2/task?filter=ALL&page=1&size=2"
        valtimo.requestCount shouldBe 2
    }

    @Test
    fun `a list that fits in one page costs one call`() {
        valtimo.enqueue(page(2, "t-1", "t-2"))

        client.tasks("TEAM").map { it.id } shouldBe listOf("t-1", "t-2")

        valtimo.requestCount shouldBe 1
    }

    @Test
    fun `a total the server will not serve ends the walk rather than spinning on it`() {
        valtimo.enqueue(page(99, "t-1", "t-2"))
        valtimo.enqueue(page(99))

        client.tasks("ALL").map { it.id } shouldBe listOf("t-1", "t-2")

        valtimo.requestCount shouldBe 2
    }
}
