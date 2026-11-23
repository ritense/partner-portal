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

import com.ritense.partnerportal.cases.CaseDetailService
import com.ritense.partnerportal.cases.testForms
import com.ritense.partnerportal.cases.testProperties
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.forms.persistence.PpForm
import com.ritense.partnerportal.forms.persistence.PpFormId
import com.ritense.partnerportal.forms.persistence.PpFormRepository
import com.ritense.partnerportal.valtimo.ValtimoCaseItem
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoTask
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Instant
import java.util.Optional
import java.util.UUID

class FormAccessServiceTest {
    private val mapper: ObjectMapper = jacksonObjectMapper()
    private val caseDetail: CaseDetailService = mock()
    private val forms: PpFormRepository = mock()
    private val rooms: PpRoomRepository = mock()
    private val service = FormAccessService(caseDetail, testProperties(), forms, rooms)

    private val farmaceut = "j.jansen@farmabv.nl"
    private val beroepsvereniging = "m.devries@neurologie.nl"
    private val verzekeraar = "s.bakker@zn.nl"
    private val patienten = "p.willems@hoofdpijnvereniging.nl"
    private val cbg = "l.vandijk@cbg-meb.test"
    private val ziekenhuizen = "h.mulder@ziekenhuizen.test"
    private val partners = listOf(farmaceut, beroepsvereniging, verzekeraar, patienten, cbg, ziekenhuizen)

    private val coordinator = "r.dekker@zinl.nl"
    private val coordinatorRoles = setOf("ROLE_USER", "ROLE_ZIN_COORDINATOR")
    private val owners =
        mapOf(
            "farma" to farmaceut,
            "fms" to beroepsvereniging,
            "zn" to verzekeraar,
            "patienten" to patienten,
            "cbg" to cbg,
            "ziekenhuizen" to ziekenhuizen,
        )
    private val secties = owners.keys.toList()

    private val definition = checkNotNull(testForms().form("tsg-instroom", "risicoduiding"))
    private val review = checkNotNull(testForms().form("tsg-instroom", "reviewronde"))

    private val case =
        ValtimoCaseRow(
            id = "a93c63fa-a9f4-4f48-b7ac-63d03a046ee5",
            items =
                listOf(
                    ValtimoCaseItem(key = "participants", value = partners),
                ),
        )

    private val caseUuid = UUID.fromString(case.id)

    private fun values(
        sections: List<String>,
        vararg extra: Pair<String, String>,
    ) = mapper.createObjectNode().apply {
        putArray(SECTIONS_COLUMN).apply { sections.forEach { add(it) } }
        owners.forEach { (sectie, owner) -> put(behandelaarColumn(sectie), owner) }
        extra.forEach { (column, value) -> put(column, value) }
    }

    private fun openTask(
        key: String,
        caseId: String = case.id,
    ) = ValtimoTask(id = "task-$key", caseDocumentId = caseId, taskDefinitionKey = key)

    private fun contextOf(
        sections: List<String>,
        openTasks: List<ValtimoTask> = listOf(openTask("sectie-inbreng")),
    ): FormContext = service.contextOf(case, definition, values(sections), "", openTasks)

    private fun reviewContext(
        volgorde: String,
        sections: List<String> = listOf("farma", "zn", "cbg"),
        instance: String = "1",
    ): FormContext =
        service.contextOf(
            case,
            review,
            values(sections, "meta.instance" to instance, "meta.volgorde" to volgorde),
            instance,
            listOf(openTask("sectie-review")),
        )

    private fun readyRoom(stored: String) =
        PpRoom(
            id = UUID.randomUUID(),
            caseId = caseUuid,
            kind = PpRoom.KIND_COMPARTMENT,
            compartmentKey = stored,
            createdBy = coordinator,
            createdOn = Instant.parse("2026-11-23T09:00:00Z"),
            readyOn = Instant.parse("2026-11-23T10:00:00Z"),
            readyBy = coordinator,
        )

    private fun reviewAccess(
        compartment: String,
        username: String,
        context: FormContext,
        roles: Set<String> = emptySet(),
    ): FormAccess? = service.accessFor(checkNotNull(review.compartment(compartment)), context, username, roles)

    private fun access(
        compartment: String,
        username: String,
        roles: Set<String> = emptySet(),
        sections: List<String> = secties,
    ): FormAccess? = service.accessFor(checkNotNull(definition.compartment(compartment)), contextOf(sections), username, roles)

    @AfterEach
    fun tearDown() = SecurityContextHolder.clearContext()

    @Test
    fun `the shipped definition has one compartment per party, each its own section`() {
        definition.compartments.map { it.key to it.sectie }.toSet() shouldBe owners.keys.map { it to it }.toSet()
    }

    @Test
    fun `a section is writable by its behandelaar and invisible to every other party`() {
        owners.forEach { (compartment, owner) ->
            withClue("$owner on their own $compartment") { access(compartment, owner) shouldBe FormAccess.WRITE }
            owners.values.filterNot { it == owner }.forEach { outsider ->
                withClue("$outsider on $compartment") { access(compartment, outsider) shouldBe FormAccess.NONE }
            }
        }
    }

    @Test
    fun `every Zorginstituut role reads every section and writes none of them`() {
        listOf("ROLE_ZIN_COORDINATOR", "ROLE_ZIN_TRIAGETAFEL", "ROLE_ZIN_MEEKIJKER").forEach { role ->
            secties.forEach { sectie ->
                withClue("$role on $sectie") {
                    access(sectie, coordinator, setOf("ROLE_USER", role)) shouldBe FormAccess.READ
                }
            }
        }
    }

    @Test
    fun `the role is what makes a coordinator, not the username`() {
        definition.compartments.forEach { compartment ->
            withClue("an unroled ${compartment.key}") {
                access(compartment.key, coordinator) shouldBe FormAccess.NONE
            }
        }
    }

    @Test
    fun `somebody who is not on the case gets nothing anywhere`() {
        definition.compartments.forEach { compartment ->
            withClue("an outsider on ${compartment.key}") {
                service.accessFor(compartment, contextOf(secties), "nobody@example.org", emptySet()) shouldBe FormAccess.NONE
            }
        }
    }

    @Test
    fun `a compartment whose sectie this case does not run is absent rather than refused`() {
        access("patienten", patienten, sections = listOf("fms", "zn", "farma")) shouldBe null
        access("fms", beroepsvereniging, sections = listOf("fms", "zn", "farma")) shouldBe FormAccess.WRITE
    }

    @Test
    fun `a compartment with no sectie is offered whatever this case runs`() {
        val gedeeld =
            FormCompartment(
                key = "gedeeld",
                titel = "Gedeeld",
                audience = FormAudience(write = listOf(FormAudience.PARTICIPANTS)),
                velden = emptyList(),
            )

        service.accessFor(gedeeld, contextOf(emptyList()), verzekeraar, emptySet()) shouldBe FormAccess.WRITE
    }

    @Test
    fun `finalisation demotes every writer and leaves the rest where they were`() {
        whenever(forms.findById(PpFormId(caseUuid, "risicoduiding", "")))
            .thenReturn(
                Optional.of(
                    PpForm(
                        caseId = caseUuid,
                        formKey = "risicoduiding",
                        instance = "",
                        createdBy = coordinator,
                        createdOn = Instant.parse("2026-11-17T09:00:00Z"),
                        finalisedOn = Instant.parse("2026-11-17T16:00:00Z"),
                        finalisedBy = coordinator,
                    ),
                ),
            )

        access("fms", beroepsvereniging) shouldBe FormAccess.READ
        access("farma", coordinator, coordinatorRoles) shouldBe FormAccess.READ
        access("farma", verzekeraar) shouldBe FormAccess.NONE
    }

    @Test
    fun `vaststellen is the coordinator's role and nobody else's`() {
        service.mayFinalise(coordinatorRoles, contextOf(secties)) shouldBe true
        service.mayFinalise(setOf("ROLE_USER", "ROLE_EXTERNAL_PARTNER"), contextOf(secties)) shouldBe false
        service.mayFinalise(emptySet(), contextOf(secties)) shouldBe false
    }

    @Test
    fun `a form whose task is no longer open is closed - read-only, and not to be vastgesteld`() {
        val gone = contextOf(secties, openTasks = emptyList())

        gone.closed shouldBe true
        service.accessFor(checkNotNull(definition.compartment("fms")), gone, beroepsvereniging, emptySet()) shouldBe FormAccess.READ
        service.accessFor(checkNotNull(definition.compartment("fms")), gone, verzekeraar, emptySet()) shouldBe FormAccess.NONE
        service.mayFinalise(coordinatorRoles, gone) shouldBe false
    }

    @Test
    fun `only an open task with the form's own key on this case keeps it open`() {
        contextOf(secties, openTasks = listOf(openTask("sectie-review"))).closed shouldBe true
        contextOf(secties, openTasks = listOf(openTask("sectie-inbreng", caseId = UUID.randomUUID().toString()))).closed shouldBe true
        contextOf(secties, openTasks = listOf(openTask("sectie-inbreng"))).closed shouldBe false
    }

    @Test
    fun `the instance is the instance column, and a blank one means no round is running`() {
        service.instanceOf(definition, values(secties)) shouldBe ""
        service.instanceOf(review, values(secties)) shouldBe null
        service.instanceOf(review, values(secties, "meta.instance" to "  ")) shouldBe null
        service.instanceOf(review, values(secties, "meta.instance" to "2")) shouldBe "2"
        service.instanceOf(review, values(secties).put("meta.instance", 3)) shouldBe "3"
    }

    @Test
    fun `in a sequential round a section waits until every section before it is ready`() {
        whenever(rooms.findAllByCaseIdAndKind(caseUuid, PpRoom.KIND_COMPARTMENT)).thenReturn(listOf(readyRoom("reviewronde/1/farma")))
        val context = reviewContext(SEQUENTIAL)

        context.readySections shouldBe setOf("farma")
        reviewAccess("farma", farmaceut, context) shouldBe FormAccess.WRITE
        reviewAccess("zn", verzekeraar, context) shouldBe FormAccess.WRITE
        reviewAccess("cbg", cbg, context) shouldBe FormAccess.WAIT
        // A reader reads, turn or no turn; an outsider still gets nothing.
        reviewAccess("cbg", coordinator, context, coordinatorRoles) shouldBe FormAccess.READ
        reviewAccess("cbg", verzekeraar, context) shouldBe FormAccess.NONE
    }

    @Test
    fun `the review order is meta sections as listed, not the definition's order`() {
        val context = reviewContext(SEQUENTIAL, sections = listOf("cbg", "farma"))

        reviewAccess("cbg", cbg, context) shouldBe FormAccess.WRITE
        reviewAccess("farma", farmaceut, context) shouldBe FormAccess.WAIT
    }

    @Test
    fun `a ready section of another round or another form does not count`() {
        whenever(rooms.findAllByCaseIdAndKind(caseUuid, PpRoom.KIND_COMPARTMENT))
            .thenReturn(listOf(readyRoom("reviewronde/0/farma"), readyRoom("farma")))

        reviewAccess("zn", verzekeraar, reviewContext(SEQUENTIAL)) shouldBe FormAccess.WAIT
    }

    @Test
    fun `in a parallel round nobody waits`() {
        val context = reviewContext("parallel")

        listOf("farma" to farmaceut, "zn" to verzekeraar, "cbg" to cbg).forEach { (sectie, owner) ->
            withClue(sectie) { reviewAccess(sectie, owner, context) shouldBe FormAccess.WRITE }
        }
    }

    @Test
    fun `a closed sequential round is read-only rather than waiting`() {
        val closed =
            service.contextOf(
                case,
                review,
                values(listOf("farma", "zn"), "meta.instance" to "1", "meta.volgorde" to SEQUENTIAL),
                "1",
                emptyList(),
            )

        reviewAccess("zn", verzekeraar, closed) shouldBe FormAccess.READ
    }

    @Test
    fun `the username an audience matches is preferred_username, not the subject`() {
        // An OIDC token on purpose: the sub is a UUID and matches no behandelaar.
        SecurityContextHolder.getContext().authentication = oidcAuthentication(verzekeraar)

        access("zn", CurrentUser.username()) shouldBe FormAccess.WRITE
    }

    private fun oidcAuthentication(username: String): UsernamePasswordAuthenticationToken {
        val claims =
            mapOf(
                "sub" to "7f1d9b2c-0a4e-4c2a-9c62-1d7e3b4f5a60",
                "preferred_username" to username,
            )
        val token = OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(300), claims)
        val user = DefaultOidcUser(emptyList(), token, "sub")
        return UsernamePasswordAuthenticationToken(user, "n/a", emptyList())
    }
}
