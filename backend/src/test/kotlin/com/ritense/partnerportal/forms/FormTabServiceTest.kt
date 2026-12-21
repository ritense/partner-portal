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

package com.ritense.partnerportal.forms

import com.ritense.partnerportal.cases.testProperties
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
import com.ritense.partnerportal.valtimo.ValtimoTaskForm
import com.ritense.partnerportal.valtimo.ValtimoTaskFormProperties
import com.ritense.partnerportal.valtimo.ValtimoTeamRef
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import tools.jackson.databind.node.ObjectNode

class FormTabServiceTest {
    private val valtimo: ValtimoClient = mock()
    private val props = testProperties()
    private val service = FormTabService(valtimo, props)

    private val case = "case-1"
    private val fms = "m.devries@neurologie.nl"
    private val zn = "s.bakker@zn.nl"
    private val farma = "j.jansen@farmabv.nl"
    private val partner = setOf("ROLE_USER")
    private val coordinator = setOf("ROLE_USER", "ROLE_COORDINATOR")
    private val farmaTeam = ValtimoTeamRef(key = "farma", title = "Farma BV")

    private fun task(
        id: String,
        key: String,
        assignee: String? = null,
        caseId: String = case,
        team: ValtimoTeamRef? = null,
    ) = ValtimoTask(id = id, caseDocumentId = caseId, taskDefinitionKey = key, assignee = assignee, assignedTeam = team)

    private fun holder(
        assignee: String? = null,
        team: ValtimoTeamRef? = null,
        offeredToMe: Boolean = false,
    ) = SectionHolder(assignee = assignee, team = team, offeredToMe = offeredToMe)

    private fun prefilled(): ObjectNode {
        val form = shippedForm().deepCopy() as ObjectNode
        val doelgroep =
            form
                .path("components")
                .path(0)
                .path("components")
                .path(3) as ObjectNode
        doelgroep.put("defaultValue", "Volwassenen")
        val acties =
            form
                .path("components")
                .path(5)
                .path("components")
                .path(0) as ObjectNode
        acties
            .putArray("defaultValue")
            .addObject()
            .put("actie", "Opstellen")
            .put("deadline", "2027-01-31")
            .put("geheim", "x")
        return form
    }

    @BeforeEach
    fun setUp() {
        whenever(valtimo.tasks("ALL")).thenReturn(
            listOf(
                task("t-fms", "form-risicoduiding-fms", assignee = fms),
                task("t-zn", "form-risicoduiding-zn", assignee = zn),
                task("t-other", "bijsluiter"),
                task("t-elsewhere", "form-risicoduiding-farma", assignee = farma, caseId = "case-2"),
            ),
        )
        whenever(valtimo.tasks("TEAM")).thenReturn(emptyList())
        whenever(valtimo.taskForm(any())).thenReturn(ValtimoTaskForm("pl", ValtimoTaskFormProperties(prefilled())))
    }

    @Test
    fun `the form tasks of a case become one tab, with its sections and their owners`() {
        val tab = service.tabs(case, fms, partner).single()

        tab.key shouldBe "risicoduiding"
        tab.title shouldBe "Risicoduiding"
        tab.sections shouldBe mapOf("fms" to holder(assignee = fms), "zn" to holder(assignee = zn))
        tab.taskIds shouldBe listOf("t-fms", "t-zn")
        tab.definition shouldBe shippedDefinition()
    }

    @Test
    fun `a holder's tab is read from their own task`() {
        service.tabs(case, zn, partner)

        verify(valtimo).taskForm("t-zn")
    }

    @Test
    fun `values come from the prefill, rows limited to the declared columns`() {
        val tab = service.tabs(case, fms, partner).single()

        tab.values
            .getValue("profiel")
            .path("doelgroep")
            .asString() shouldBe "Volwassenen"
        tab.values
            .getValue("profiel")
            .path("planning")
            .asString() shouldBe ""
        tab.values
            .getValue("acties")
            .path("controlActions")
            .toString() shouldBe
            """[{"actie":"Opstellen","eigenaar":"","status":"","deadline":"2027-01-31"}]"""
    }

    @Test
    fun `a partner on the case without a form task sees no tab and reads no form`() {
        service.tabs(case, farma, partner).shouldBeEmpty()

        verify(valtimo, never()).taskForm(any())
    }

    @Test
    fun `an unassigned task offered to the partner's team counts as theirs`() {
        val offered = task("t-farma", "form-risicoduiding-farma", team = farmaTeam)
        whenever(valtimo.tasks("ALL")).thenReturn(listOf(offered))
        whenever(valtimo.tasks("TEAM")).thenReturn(listOf(offered))

        service.tabs(case, farma, partner).single().key shouldBe "risicoduiding"
    }

    @Test
    fun `a team's task is offered to its member and not to another partner`() {
        val offered = task("t-farma", "form-risicoduiding-farma", team = farmaTeam)
        whenever(valtimo.tasks("ALL")).thenReturn(listOf(offered))
        whenever(valtimo.tasks("TEAM")).thenReturn(listOf(offered))

        service.tabs(case, farma, partner).single().sections shouldBe
            mapOf("farma" to holder(team = farmaTeam, offeredToMe = true))

        // Valtimo answers filter=TEAM per caller: the same task is in a member's list and not an outsider's.
        whenever(valtimo.tasks("TEAM")).thenReturn(emptyList())

        service.tabs(case, zn, partner).shouldBeEmpty()
    }

    @Test
    fun `an unassigned task with no team is held by nobody, whatever the team filter returns`() {
        val loose = task("t-farma", "form-risicoduiding-farma")
        whenever(valtimo.tasks("ALL")).thenReturn(listOf(loose))
        whenever(valtimo.tasks("TEAM")).thenReturn(listOf(loose))

        service.tabs(case, farma, partner).shouldBeEmpty()
    }

    @Test
    fun `a task offered to a team records that team on its section`() {
        val offered = task("t-farma", "form-risicoduiding-farma", team = farmaTeam)
        whenever(valtimo.tasks("ALL")).thenReturn(listOf(offered))
        whenever(valtimo.tasks("TEAM")).thenReturn(listOf(offered))

        service.tabs(case, farma, partner).single().sections shouldBe
            mapOf("farma" to holder(team = farmaTeam, offeredToMe = true))
    }

    @Test
    fun `a section task offered to another team is not offered to this caller`() {
        whenever(valtimo.tasks("ALL")).thenReturn(listOf(task("t-farma", "form-risicoduiding-farma", team = farmaTeam)))

        service.tabs(case, "r.dekker@pakketinstituut.test", coordinator).single().sections shouldBe
            mapOf("farma" to holder(team = farmaTeam, offeredToMe = false))
    }

    @Test
    fun `an unassigned task offered to another team does not`() {
        whenever(valtimo.tasks("ALL")).thenReturn(listOf(task("t-farma", "form-risicoduiding-farma", team = farmaTeam)))

        service.tabs(case, fms, partner).shouldBeEmpty()
    }

    @Test
    fun `the coordinator sees the tab without holding a task`() {
        service.tabs(case, "r.dekker@pakketinstituut.test", coordinator).single().key shouldBe "risicoduiding"
    }

    @Test
    fun `with every form task completed the tab is gone, for the coordinator too`() {
        whenever(valtimo.tasks("ALL")).thenReturn(listOf(task("t-other", "bijsluiter")))

        service.tabs(case, "r.dekker@pakketinstituut.test", coordinator).shouldBeEmpty()
    }

    @Test
    fun `asking for one tab skips the others`() {
        whenever(valtimo.tasks("ALL")).thenReturn(
            listOf(task("t-fms", "form-risicoduiding-fms", assignee = fms), task("t-x", "form-plan-fms", assignee = fms)),
        )

        service.tab(case, "plan", fms, partner)!!.taskIds shouldBe listOf("t-x")
        service.tab(case, "onbekend", fms, partner) shouldBe null
    }

    @Test
    fun `the background variant reads with the given token`() {
        whenever(valtimo.tasksAs("ALL", "tok")).thenReturn(listOf(task("t-fms", "form-risicoduiding-fms", assignee = fms)))
        whenever(valtimo.tasksAs("TEAM", "tok")).thenReturn(emptyList())
        whenever(valtimo.taskFormAs("t-fms", "tok")).thenReturn(ValtimoTaskForm("pl", ValtimoTaskFormProperties(prefilled())))

        service.tabAs(case, "risicoduiding", fms, partner, "tok")!!.key shouldBe "risicoduiding"
        verify(valtimo, never()).tasks(any())
    }

    @Test
    fun `a form without a tabTitle is a deployment mistake`() {
        val form = prefilled()
        (form.path("components").path(0).path("properties") as ObjectNode).remove("tabTitle")
        whenever(valtimo.taskForm(any())).thenReturn(ValtimoTaskForm("pl", ValtimoTaskFormProperties(form)))

        shouldThrow<IllegalArgumentException> { service.tabs(case, fms, partner) }
    }
}
