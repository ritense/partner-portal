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

import com.ritense.partnerportal.cases.CaseListFilter
import com.ritense.partnerportal.cases.CaseListService
import com.ritense.partnerportal.cases.testProperties
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.forms.FormTabService
import com.ritense.partnerportal.valtimo.ValtimoAuditEvent
import com.ritense.partnerportal.valtimo.ValtimoCaseItem
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
import com.ritense.partnerportal.valtimo.ValtimoTeamRef
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class TaskListServiceTest {
    private val valtimo: ValtimoClient = mock()
    private val props = testProperties()
    private val clock = Clock.fixed(Instant.parse("2026-11-17T10:00:00Z"), ZoneId.of("Europe/Amsterdam"))
    private val service = TaskListService(valtimo, props, clock)

    private val farma = ValtimoTeamRef("farma", "Farma BV")
    private val zn = ValtimoTeamRef("zn", "Zorgverzekeraars Nederland")

    @BeforeEach
    fun setUp() {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken("j.jansen@farmabv.nl", "n/a", emptyList())
        whenever(valtimo.searchCases()).thenReturn(
            listOf(
                case("case-1", "Velatrimab", 1, "Horizonscan"),
                case("case-3", "Semaglutide", 3, "Pakketadvies"),
            ),
        )
        whenever(valtimo.myOpenTasks()).thenReturn(
            listOf(
                task("t-overdue", "case-1", "Productinformatie aanvullen", "2026-11-10", farma),
                task("t-mine", "case-1", "Bijsluiter beoordelen", "2026-12-04", farma, assignee = "j.jansen@farmabv.nl"),
                task("t-colleague", "case-3", "Aanvullende informatie aanleveren", "2026-11-20", farma, assignee = "x@farmabv.nl"),
                task("t-elsewhere", "case-9", "Not on my cases", "2026-11-20", farma),
            ),
        )
        whenever(valtimo.completedTasks("case-1")).thenReturn(
            listOf(
                completed("Aanvullende vragen beantwoorden", "j.jansen@farmabv.nl", "2026-11-17T09:00:00Z"),
                completed("Budgetimpact beoordelen", "s.bakker@zn.nl", "2026-11-16T09:00:00Z"),
            ),
        )
        whenever(valtimo.completedTasks("case-3")).thenReturn(emptyList())
    }

    @AfterEach
    fun tearDown() = SecurityContextHolder.clearContext()

    @Test
    fun `lists my team's open tasks on visible cases and the tasks I completed`() {
        val result = service.mine(TaskListFilter(status = null, soort = null, voor = null, q = null))

        result.rows.map { it.naam } shouldContainExactly
            listOf(
                "Productinformatie aanvullen",
                "Aanvullende informatie aanleveren",
                "Bijsluiter beoordelen",
                "Aanvullende vragen beantwoorden",
            )
        result.openCount shouldBe 3L
        result.voorOptions shouldContainExactly listOf("Farma BV")
        result.soortOptions shouldContainExactly listOf("Horizonscan", "Pakketadvies")
    }

    @Test
    fun `derives claim, submit and overdue from Valtimo's answers`() {
        val rows = service.mine(TaskListFilter(status = "open", soort = null, voor = null, q = null)).rows.associateBy { it.id }

        rows.getValue("t-overdue").run {
            canClaim shouldBe true
            canSubmit shouldBe false
            verlopen shouldBe true
            uiterlijk shouldBe "2026-11-10"
            voor shouldBe "Farma BV"
            dossier.naam shouldBe "Velatrimab"
        }
        rows.getValue("t-mine").run {
            canClaim shouldBe false
            canSubmit shouldBe true
            verlopen shouldBe false
        }
        rows.getValue("t-colleague").run {
            canClaim shouldBe false
            canSubmit shouldBe false
        }
    }

    @Test
    fun `an afgerond row carries only what the audit records`() {
        val row = service.mine(TaskListFilter(status = "afgerond", soort = null, voor = null, q = null)).rows.single()

        row.id shouldBe null
        row.status shouldBe "afgerond"
        row.afgerondDoor shouldBe "j.jansen@farmabv.nl"
        row.afgerondOp shouldBe "2026-11-17T09:00:00Z"
        row.voor shouldBe null
    }

    @Test
    fun `filters by soort and free text, options stay unfiltered`() {
        val bySoort = service.mine(TaskListFilter(status = null, soort = "Pakketadvies", voor = null, q = null))
        bySoort.rows.map { it.id } shouldContainExactly listOf("t-colleague")
        bySoort.soortOptions shouldContainExactly listOf("Horizonscan", "Pakketadvies")

        service
            .mine(TaskListFilter(status = null, soort = null, voor = null, q = "bijsluiter"))
            .rows
            .map { it.id } shouldContainExactly listOf("t-mine")
    }

    @Test
    fun `an unknown status is refused`() {
        shouldThrow<IllegalArgumentException> { TaskListFilter(status = "verlopen", soort = null, voor = null, q = null) }
    }

    @Test
    fun `the open count matches the Dossiers badge`() {
        val badge =
            CaseListService(valtimo, props, FormTabService(valtimo, props))
                .also { whenever(valtimo.internalStatuses()).thenReturn(emptyList()) }
                .list(CaseListFilter(soort = null, status = null, onlyOpenTasks = null, q = null))
                .openTaskTotal

        service.mine(TaskListFilter(status = null, soort = null, voor = null, q = null)).openCount shouldBe badge
    }

    @Test
    fun `a case's tasks are every team's open tasks plus every completion`() {
        whenever(valtimo.tasks("ALL")).thenReturn(
            listOf(
                task("t-overdue", "case-1", "Productinformatie aanvullen", "2026-11-10", farma),
                task("t-zn", "case-1", "Budgetimpact beoordelen", "2026-12-08", zn),
                task("t-colleague", "case-3", "Aanvullende informatie aanleveren", "2026-11-20", farma),
            ),
        )

        val result = service.forCase("case-1")

        result.open.map { it.id to it.canClaim } shouldContainExactly listOf("t-overdue" to true, "t-zn" to false)
        result.afgerond.map { it.afgerondDoor } shouldContainExactly listOf("j.jansen@farmabv.nl", "s.bakker@zn.nl")
    }

    @Test
    fun `a case the caller may not see is not found`() {
        shouldThrow<CaseNotFoundException> { service.forCase("case-9") }
    }

    private fun case(
        id: String,
        naam: String,
        sequence: Int,
        soort: String,
    ) = ValtimoCaseRow(
        id = id,
        items =
            listOf(
                ValtimoCaseItem("naam", naam),
                ValtimoCaseItem("sequence", sequence),
                ValtimoCaseItem("soort", soort),
                ValtimoCaseItem("status", "beoordeling"),
                ValtimoCaseItem("createdOn", "2026-09-01T10:00:00Z"),
            ),
    )

    @Test
    fun `lists a section task assigned to me read-only, for my organisation`() {
        whenever(valtimo.tasks("ALL")).thenReturn(
            listOf(
                ValtimoTask(
                    id = "t-sectie",
                    caseDocumentId = "case-1",
                    name = "Sectie farmaceut invullen",
                    assignee = "j.jansen@farmabv.nl",
                    taskDefinitionKey = "form-risicoduiding-farma",
                ),
                ValtimoTask(
                    id = "t-sectie-other",
                    caseDocumentId = "case-1",
                    name = "Sectie zorgverzekeraar invullen",
                    assignee = "s.bakker@zn.nl",
                    taskDefinitionKey = "form-risicoduiding-zn",
                ),
            ),
        )

        val result = service.mine(TaskListFilter(status = "open", soort = null, voor = null, q = null))

        result.rows.map { it.id } shouldContain "t-sectie"
        result.rows.map { it.id } shouldNotContain "t-sectie-other"
        result.openCount shouldBe 4L
        result.rows.first { it.id == "t-sectie" }.run {
            sectionTask shouldBe true
            canClaim shouldBe false
            canSubmit shouldBe false
            voor shouldBe "Farma BV"
        }
    }

    /** The coördinator's case: on no team, so a task handed to them by name is all they hold. */
    @Test
    fun `lists a task assigned to me by name, and no other team's work`() {
        whenever(valtimo.myOpenTasks()).thenReturn(emptyList())
        whenever(valtimo.tasks("ALL")).thenReturn(
            listOf(
                ValtimoTask(
                    id = "t-assigned",
                    caseDocumentId = "case-1",
                    name = "Budgetimpact beoordelen",
                    assignee = "j.jansen@farmabv.nl",
                    taskDefinitionKey = "budgetimpact",
                    assignedTeam = zn,
                ),
                ValtimoTask(
                    id = "t-not-mine",
                    caseDocumentId = "case-1",
                    name = "Productinformatie aanvullen",
                    taskDefinitionKey = "productinformatie",
                    assignedTeam = farma,
                ),
            ),
        )

        val result = service.mine(TaskListFilter(status = "open", soort = null, voor = null, q = null))

        result.rows.map { it.id } shouldContainExactly listOf("t-assigned")
        result.rows.single().run {
            sectionTask shouldBe false
            canSubmit shouldBe true
            canClaim shouldBe false
        }
    }

    private fun task(
        id: String,
        caseId: String,
        name: String,
        due: String,
        team: ValtimoTeamRef,
        assignee: String? = null,
    ) = ValtimoTask(
        id = id,
        caseDocumentId = caseId,
        name = name,
        description = "Omschrijving van $name",
        due = "${due}T00:00:00.000Z",
        assignee = assignee,
        assignedTeam = team,
    )

    private fun completed(
        taskName: String,
        user: String,
        occurredOn: String,
    ) = ValtimoAuditEvent(
        className = "com.ritense.valtimo.contract.event.TaskCompletedEvent",
        user = user,
        taskName = taskName,
        occurredOn = occurredOn,
    )
}
