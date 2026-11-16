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

import com.ritense.partnerportal.valtimo.ValtimoCaseItem
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoInternalStatus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.security.access.AccessDeniedException

class CaseDetailServiceTest {
    private val valtimo: ValtimoClient = mock()
    private lateinit var service: CaseDetailService

    private val props = testProperties()

    @BeforeEach
    fun setUp() {
        service = CaseDetailService(valtimo, props)
        whenever(valtimo.internalStatuses()).thenReturn(
            listOf(ValtimoInternalStatus(key = "beoordeling", title = "Beoordeling", color = "BLUE", order = 1)),
        )
    }

    private fun row(
        id: String,
        participants: List<String> = emptyList(),
    ) = ValtimoCaseRow(
        id = id,
        items =
            listOf(
                ValtimoCaseItem("naam", "Velatrimab – niet-kleincellig longcarcinoom"),
                ValtimoCaseItem("sequence", 13),
                ValtimoCaseItem("soort", "Horizonscan"),
                ValtimoCaseItem("status", "beoordeling"),
                ValtimoCaseItem("createdOn", "2026-01-02T10:00:00Z"),
                ValtimoCaseItem("modifiedOn", "2026-02-03T10:00:00Z"),
                ValtimoCaseItem("participants", participants),
            ),
    )

    @Test
    fun `maps the search row the case id names`() {
        whenever(valtimo.searchCases()).thenReturn(listOf(row("case-1"), row("case-2")))

        val detail = service.detail("case-2")

        detail.id shouldBe "case-2"
        detail.naam shouldBe "Velatrimab – niet-kleincellig longcarcinoom"
        detail.zaaknummer shouldBe "ZAAK-2026-0013"
        detail.soort shouldBe "Horizonscan"
        detail.status?.title shouldBe "Beoordeling"
        detail.bijgewerkt shouldBe "2026-02-03T10:00:00Z"
    }

    @Test
    fun `a case absent from the search result is denied, because a list denial is silent`() {
        whenever(valtimo.searchCases()).thenReturn(listOf(row("case-1")))

        shouldThrow<AccessDeniedException> { service.detail("case-2") }
    }

    @Test
    fun `labels each participant from configuration and falls back to the username`() {
        whenever(valtimo.searchCases()).thenReturn(
            listOf(row("case-1", listOf("j.jansen@farmabv.nl", "unknown@elsewhere.nl"))),
        )

        val participants = service.detail("case-1").participants

        participants.map { it.organisation } shouldContainExactly listOf("Farma BV", "unknown@elsewhere.nl")
        participants.map { it.role } shouldContainExactly listOf("farmaceut", "")
        participants.map { it.username } shouldContainExactly
            listOf("j.jansen@farmabv.nl", "unknown@elsewhere.nl")
    }

    @Test
    fun `an unknown status key leaves the tag off rather than inventing one`() {
        whenever(valtimo.searchCases()).thenReturn(
            listOf(
                ValtimoCaseRow(
                    id = "case-1",
                    items =
                        listOf(
                            ValtimoCaseItem("naam", "Zonder status"),
                            ValtimoCaseItem("sequence", 1),
                            ValtimoCaseItem("soort", "Horizonscan"),
                            ValtimoCaseItem("status", ""),
                            ValtimoCaseItem("createdOn", "2026-01-02T10:00:00Z"),
                        ),
                ),
            ),
        )

        val detail = service.detail("case-1")

        detail.status shouldBe null
        // modifiedOn is null on a never-modified case, so bijgewerkt falls back to createdOn.
        detail.bijgewerkt shouldBe "2026-01-02T10:00:00Z"
    }
}
