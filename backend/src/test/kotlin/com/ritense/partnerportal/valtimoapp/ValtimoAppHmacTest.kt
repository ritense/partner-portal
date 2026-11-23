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
import java.time.Instant

/**
 * Pinned against the golden vectors of Valtimo's plugin host (`plugin-host/test-fixtures/
 * hmac-vectors.json`): the same construction Valtimo signs with, so a mismatch here is a mismatch
 * with every Valtimo.
 */
class ValtimoAppHmacTest {
    private val sentAt = Instant.parse("2026-07-10T12:00:00Z")
    private val hmac = ValtimoAppHmac("host-admin-secret") { sentAt.plusSeconds(30) }

    @Test
    fun `signs exactly as Valtimo does`() {
        hmac.sign(
            "POST",
            "/api/host/configurations/11111111-1111-1111-1111-111111111111",
            "2026-07-10T12:00:00Z",
            """{"serviceToken":"eyJ-fresh-service-token","gzacBaseUrl":"http://gzac:8080"}""".toByteArray(),
        ) shouldBe "03140b1917b44d49a4ea8a0757a93da14cc9c004a6ccb8ca7b10df9d3248c196"
        hmac.sign("GET", "/api/host/plugins", "2026-07-10T12:00:00Z", ByteArray(0)) shouldBe
            "8894b8f4675a21c15c0801cf6b81e8eb488933f49c66ce75d4c5eaec7ddf070e"
        hmac.sign("DELETE", "/api/host/configurations/22222222-2222-2222-2222-222222222222", "2026-07-10T12:00:00Z", ByteArray(0)) shouldBe
            "ef52108cbb5a3eeec55064e983eecfa41c2147fd6a31556740dd09ae4f409c0a"
    }

    @Test
    fun `a signed GET passes every time, a signed POST once`() {
        val get = "8894b8f4675a21c15c0801cf6b81e8eb488933f49c66ce75d4c5eaec7ddf070e"
        repeat(2) { hmac.verify("GET", "/api/host/plugins", "2026-07-10T12:00:00Z", get, ByteArray(0)) shouldBe true }

        val body = "PK-fake-zip-content".toByteArray()
        val post = "1cdef2192f57411135b1f1056ea3e93513b70f87caf908d7f5c5a057832800e5"
        hmac.verify("POST", "/api/host/plugins", "2026-07-10T12:00:00Z", post, body) shouldBe true
        hmac.verify("POST", "/api/host/plugins", "2026-07-10T12:00:00Z", post, body) shouldBe false
    }

    @Test
    fun `a wrong body, path, missing header or stale timestamp is refused`() {
        val get = "8894b8f4675a21c15c0801cf6b81e8eb488933f49c66ce75d4c5eaec7ddf070e"
        hmac.verify("GET", "/api/host/configurations", "2026-07-10T12:00:00Z", get, ByteArray(0)) shouldBe false
        hmac.verify("GET", "/api/host/plugins", "2026-07-10T12:00:00Z", get, "x".toByteArray()) shouldBe false
        hmac.verify("GET", "/api/host/plugins", null, get, ByteArray(0)) shouldBe false
        hmac.verify("GET", "/api/host/plugins", "2026-07-10T12:00:00Z", null, ByteArray(0)) shouldBe false

        val later = ValtimoAppHmac("host-admin-secret") { sentAt.plusSeconds(6 * 60) }
        later.verify("GET", "/api/host/plugins", "2026-07-10T12:00:00Z", get, ByteArray(0)) shouldBe false
    }
}
