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

package com.ritense.partnerportal.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class ZaaknummerTest {
    @Test
    fun `pads the sequence to four digits and takes the year from createdOn`() {
        Zaaknummer
            .of("ZAAK", Instant.parse("2026-11-09T10:15:00Z"), 123, ZoneId.of("Europe/Amsterdam"))
            .shouldBe("ZAAK-2026-0123")
    }

    @Test
    fun `does not truncate a sequence past four digits`() {
        Zaaknummer
            .of("ZAAK", Instant.parse("2026-01-01T00:00:00Z"), 12345, ZoneId.of("Europe/Amsterdam"))
            .shouldBe("ZAAK-2026-12345")
    }

    @Test
    fun `resolves the year in Amsterdam time, not UTC`() {
        // 31 Dec 23:30 UTC is already 1 Jan in Amsterdam.
        Zaaknummer
            .of("ZAAK", Instant.parse("2025-12-31T23:30:00Z"), 7, ZoneId.of("Europe/Amsterdam"))
            .shouldBe("ZAAK-2026-0007")
    }
}
