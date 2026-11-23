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

package com.ritense.partnerportal.tasks

import com.ritense.partnerportal.cases.testForms
import com.ritense.partnerportal.cases.testProperties
import com.ritense.partnerportal.valtimo.ValtimoCaseItem
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
import com.ritense.partnerportal.valtimo.ValtimoTaskForm
import com.ritense.partnerportal.valtimo.ValtimoTaskFormProperties
import com.ritense.partnerportal.valtimo.ValtimoTeamRef
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class TaskDetailServiceTest {
    private val valtimo: ValtimoClient = mock()
    private val clock = Clock.fixed(Instant.parse("2026-11-17T10:00:00Z"), ZoneId.of("Europe/Amsterdam"))
    private val service = TaskDetailService(valtimo, testProperties(), testForms(), clock)
    private val form = """{"display":"form","components":[{"key":"deadline","defaultValue":"2026-11-10"}]}"""

    @BeforeEach
    fun setUp() {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken("j.jansen@farmabv.nl", "n/a", emptyList())
        whenever(valtimo.searchCases()).thenReturn(
            listOf(
                ValtimoCaseRow(
                    id = "case-1",
                    items =
                        listOf(
                            ValtimoCaseItem("naam", "Velatrimab"),
                            ValtimoCaseItem("sequence", 1),
                            ValtimoCaseItem("soort", "Horizonscan"),
                            ValtimoCaseItem("createdOn", "2026-09-01T10:00:00Z"),
                        ),
                ),
            ),
        )
        val farma = ValtimoTeamRef("farma", "Farma BV")
        val tasks =
            listOf(
                task("t-open", "case-1", farma),
                task("t-mine", "case-1", farma, assignee = "j.jansen@farmabv.nl"),
                task("t-zn", "case-1", ValtimoTeamRef("zn", "Zorgverzekeraars Nederland")),
                task("t-foreign-case", "case-9", farma),
            )
        whenever(valtimo.tasks("ALL")).thenReturn(tasks)
        whenever(valtimo.myOpenTasks()).thenReturn(tasks.filter { it.assignedTeam?.key == "farma" })
        whenever(valtimo.taskForm("t-open")).thenReturn(formLink())
        whenever(valtimo.taskForm("t-mine")).thenReturn(formLink())
        whenever(valtimo.taskForm("t-zn")).thenReturn(formLink())
    }

    @AfterEach
    fun tearDown() = SecurityContextHolder.clearContext()

    @Test
    fun `my own claimed task is editable and carries its prefilled form`() {
        val detail = service.detail("t-mine")

        detail.readOnly shouldBe false
        detail.task.canSubmit shouldBe true
        detail.formDefinition shouldBe form
    }

    @Test
    fun `an unclaimed team task can be claimed but not yet submitted`() {
        val detail = service.detail("t-open")

        detail.task.canClaim shouldBe true
        detail.readOnly shouldBe true
        detail.task.verlopen shouldBe true
    }

    @Test
    fun `another team's task on my case is read-only`() {
        val detail = service.detail("t-zn")

        detail.task.canClaim shouldBe false
        detail.readOnly shouldBe true
        detail.task.voor shouldBe "Zorgverzekeraars Nederland"
    }

    @Test
    fun `an unknown task and a task on a case I cannot see are both not found`() {
        shouldThrow<TaskNotFoundException> { service.detail("t-unknown") }
        shouldThrow<TaskNotFoundException> { service.detail("t-foreign-case") }
    }

    @Test
    fun `a task without a linked form has no form definition`() {
        whenever(valtimo.taskForm("t-open")).thenReturn(null)

        service.detail("t-open").formDefinition shouldBe null
    }

    @Test
    fun `a form's task carries its Valtimo form and a link to the form's tab`() {
        val review = ValtimoTask(id = "t-review", caseDocumentId = "case-1", name = "Reviewronde", taskDefinitionKey = "sectie-review")
        whenever(valtimo.tasks("ALL")).thenReturn(listOf(review))
        whenever(valtimo.myOpenTasks()).thenReturn(listOf(review))
        whenever(valtimo.taskForm("t-review")).thenReturn(formLink())

        val detail = service.detail("t-review")

        detail.formDefinition shouldBe form
        detail.task.canClaim shouldBe true
        detail.task.formKey shouldBe "reviewronde"
        detail.task.formTab shouldBe "reviewronde"
    }

    private fun formLink() =
        ValtimoTaskForm(
            processLinkId = "pl-1",
            properties = ValtimoTaskFormProperties(prefilledForm = JsonMapper.builder().build().readTree(form)),
        )

    private fun task(
        id: String,
        caseId: String,
        team: ValtimoTeamRef,
        assignee: String? = null,
    ) = ValtimoTask(
        id = id,
        caseDocumentId = caseId,
        name = "Taak $id",
        due = "2026-11-10T00:00:00.000Z",
        assignee = assignee,
        assignedTeam = team,
    )
}
