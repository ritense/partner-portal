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

import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.valtimo.ValtimoCaseItem
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoCaseTab
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoInternalStatus
import com.ritense.partnerportal.valtimo.ValtimoTask
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class CaseListServiceTest {
    private val valtimo: ValtimoClient = mock()
    private lateinit var service: CaseListService

    private val columns =
        PartnerPortalProperties.Columns(
            naam = "naam",
            sequence = "sequence",
            soort = "soort",
            status = "status",
            createdOn = "createdOn",
            modifiedOn = "modifiedOn",
        )
    private val props =
        PartnerPortalProperties(
            publicUrl = "http://localhost:3000",
            valtimo =
                PartnerPortalProperties.Valtimo(
                    baseUrl = "http://localhost:8080",
                    pageSize = 200,
                    taskFilter = "MINE",
                ),
            case =
                PartnerPortalProperties.Case(
                    definitionKey = "tsg-instroom",
                    documentDefinitionName = "tsg-instroom",
                    zaaknummerPrefix = "ZAAK",
                    columns = columns,
                ),
            tasks = PartnerPortalProperties.Tasks(sectionTaskPrefix = "sectie-"),
        )

    @BeforeEach
    fun setUp() {
        service = CaseListService(valtimo, props)
        whenever(valtimo.internalStatuses()).thenReturn(
            listOf(
                ValtimoInternalStatus(key = "intake", title = "Intake", color = "COOLGRAY", order = 0),
                ValtimoInternalStatus(key = "beoordeling", title = "Beoordeling", color = "BLUE", order = 1),
            ),
        )
    }

    private fun row(
        id: String,
        naam: String,
        sequence: Int,
        soort: String,
        status: String,
        createdOn: String,
        modifiedOn: String? = null,
    ) = ValtimoCaseRow(
        id = id,
        items =
            listOfNotNull(
                ValtimoCaseItem("naam", naam),
                ValtimoCaseItem("sequence", sequence),
                ValtimoCaseItem("soort", soort),
                ValtimoCaseItem("status", status),
                ValtimoCaseItem("createdOn", createdOn),
                modifiedOn?.let { ValtimoCaseItem("modifiedOn", it) },
            ),
    )

    @Test
    fun `joins open task counts onto the matching case by caseDocumentId`() {
        whenever(valtimo.searchCases()).thenReturn(
            listOf(
                row("case-1", "Velatrimab", 1, "Horizonscan", "intake", "2026-01-01T10:00:00Z"),
                row("case-2", "Olaritinib", 2, "Horizonscan", "intake", "2026-01-02T10:00:00Z"),
            ),
        )
        whenever(valtimo.myOpenTasks()).thenReturn(
            listOf(
                ValtimoTask(id = "task-1", caseDocumentId = "case-1"),
                ValtimoTask(id = "task-2", caseDocumentId = "case-1"),
                ValtimoTask(id = "task-3", caseDocumentId = "case-2"),
            ),
        )

        val result = service.list(CaseListFilter(soort = null, status = null, onlyOpenTasks = null, q = null))

        result.rows.first { it.id == "case-1" }.openTaskCount shouldBe 2L
        result.rows.first { it.id == "case-2" }.openTaskCount shouldBe 1L
        result.openTaskTotal shouldBe 3L
    }

    @Test
    fun `falls back to createdOn when modifiedOn is absent`() {
        whenever(valtimo.searchCases()).thenReturn(
            listOf(row("case-1", "Velatrimab", 1, "Horizonscan", "intake", "2026-01-01T10:00:00Z", modifiedOn = null)),
        )
        whenever(valtimo.myOpenTasks()).thenReturn(emptyList())

        val result = service.list(CaseListFilter(soort = null, status = null, onlyOpenTasks = null, q = null))

        result.rows.single().bijgewerkt shouldBe "2026-01-01T10:00:00Z"
    }

    @Test
    fun `computes option lists from the unfiltered set so a selected filter never empties them`() {
        whenever(valtimo.searchCases()).thenReturn(
            listOf(
                row("case-1", "Velatrimab", 1, "Horizonscan", "intake", "2026-01-01T10:00:00Z"),
                row("case-2", "Olaritinib", 2, "Wijziging indicatie", "beoordeling", "2026-01-02T10:00:00Z"),
            ),
        )
        whenever(valtimo.myOpenTasks()).thenReturn(emptyList())

        val result = service.list(CaseListFilter(soort = "Horizonscan", status = null, onlyOpenTasks = null, q = null))

        result.rows.map { it.id } shouldContainExactly listOf("case-1")
        result.soortOptions shouldContainExactly listOf("Horizonscan", "Wijziging indicatie")
        result.statusOptions.map { it.key } shouldContainExactly listOf("intake", "beoordeling")
    }

    @Test
    fun `onlyOpenTasks keeps only cases with at least one open task`() {
        whenever(valtimo.searchCases()).thenReturn(
            listOf(
                row("case-1", "Velatrimab", 1, "Horizonscan", "intake", "2026-01-01T10:00:00Z"),
                row("case-2", "Olaritinib", 2, "Horizonscan", "intake", "2026-01-02T10:00:00Z"),
            ),
        )
        whenever(valtimo.myOpenTasks()).thenReturn(listOf(ValtimoTask(id = "task-1", caseDocumentId = "case-1")))

        val result = service.list(CaseListFilter(soort = null, status = null, onlyOpenTasks = true, q = null))

        result.rows.map { it.id } shouldContainExactly listOf("case-1")
    }

    @Test
    fun `q matches case-insensitively across naam, zaaknummer and soort`() {
        whenever(valtimo.searchCases()).thenReturn(
            listOf(
                row("case-1", "Velatrimab", 1, "Horizonscan", "intake", "2026-01-01T10:00:00Z"),
                row("case-2", "Olaritinib", 2, "Horizonscan", "intake", "2026-01-02T10:00:00Z"),
            ),
        )
        whenever(valtimo.myOpenTasks()).thenReturn(emptyList())

        val result = service.list(CaseListFilter(soort = null, status = null, onlyOpenTasks = null, q = "velatrimab"))

        result.rows.map { it.id } shouldContainExactly listOf("case-1")
    }

    @Test
    fun `getById returns the case identity for a known id`() {
        whenever(valtimo.searchCases()).thenReturn(
            listOf(
                row("case-1", "Velatrimab", 1, "Horizonscan", "intake", "2026-01-01T10:00:00Z"),
                row("case-2", "Olaritinib", 2, "Horizonscan", "beoordeling", "2026-01-02T10:00:00Z"),
            ),
        )
        whenever(valtimo.caseTabs("case-2")).thenReturn(emptyList())

        val detail = service.getById("case-2")

        detail.id shouldBe "case-2"
        detail.naam shouldBe "Olaritinib"
        detail.zaaknummer shouldBe "ZAAK-2026-0002"
        detail.soort shouldBe "Horizonscan"
        detail.status?.key shouldBe "beoordeling"
    }

    @Test
    fun `getById returns the tabs Valtimo configured, in order`() {
        whenever(valtimo.searchCases()).thenReturn(
            listOf(row("case-1", "Velatrimab", 1, "Horizonscan", "intake", "2026-01-01T10:00:00Z")),
        )
        whenever(valtimo.caseTabs("case-1")).thenReturn(
            listOf(
                ValtimoCaseTab("summary", "Samenvatting", "standard", "summary", showTasks = true),
                ValtimoCaseTab("gegevens", "Gegevens", "widgets", "gegevens", showTasks = false),
            ),
        )

        val detail = service.getById("case-1")

        detail.tabs.map { it.key } shouldContainExactly listOf("summary", "gegevens")
        detail.tabs.first { it.key == "gegevens" }.tabType shouldBe "widgets"
        detail.tabs.first { it.key == "gegevens" }.contentKey shouldBe "gegevens"
    }

    @Test
    fun `getById throws CaseNotFoundException for an id the partner cannot see`() {
        whenever(valtimo.searchCases()).thenReturn(
            listOf(row("case-1", "Velatrimab", 1, "Horizonscan", "intake", "2026-01-01T10:00:00Z")),
        )

        shouldThrow<CaseNotFoundException> { service.getById("case-does-not-exist") }
    }
}
