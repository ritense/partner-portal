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
import com.ritense.partnerportal.cases.testProperties
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.forms.persistence.PpForm
import com.ritense.partnerportal.forms.persistence.PpFormRepository
import com.ritense.partnerportal.valtimo.ValtimoCaseItem
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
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
    private val service = FormAccessService(caseDetail, testProperties(), forms)

    private val farmaceut = "j.jansen@farmabv.nl"
    private val beroepsvereniging = "m.devries@neurologie.nl"
    private val verzekeraar = "s.bakker@zn.nl"
    private val patienten = "p.willems@hoofdpijnvereniging.nl"
    private val partners = listOf(farmaceut, beroepsvereniging, verzekeraar, patienten)

    private val coordinator = "r.dekker@zinl.nl"
    private val coordinatorRoles = setOf("ROLE_USER", "ROLE_ZIN_COORDINATOR")
    private val secties = listOf("fms", "zn", "farma", "patienten")

    private val definition =
        FormDefinitionLoader.parse(
            mapper,
            "tsg-instroom.form.json",
            checkNotNull(javaClass.getResourceAsStream("/forms/tsg-instroom.form.json")).readAllBytes(),
        )

    private val case =
        ValtimoCaseRow(
            id = "a93c63fa-a9f4-4f48-b7ac-63d03a046ee5",
            items =
                listOf(
                    ValtimoCaseItem(
                        key = "participants",
                        value = listOf(farmaceut, beroepsvereniging, verzekeraar, patienten),
                    ),
                ),
        )

    private fun contextOf(sections: List<String>): FormContext {
        val values =
            mapper.createObjectNode().apply {
                putArray(SECTIONS_COLUMN).apply { sections.forEach { add(it) } }
                put(behandelaarColumn("fms"), beroepsvereniging)
                put(behandelaarColumn("zn"), verzekeraar)
                put(behandelaarColumn("farma"), farmaceut)
                put(behandelaarColumn("patienten"), patienten)
            }
        return service.contextOf(case, definition, values)
    }

    private fun access(
        compartment: String,
        username: String,
        roles: Set<String> = emptySet(),
        sections: List<String> = secties,
    ): FormAccess? = service.accessFor(checkNotNull(definition.compartment(compartment)), contextOf(sections), username, roles)

    @AfterEach
    fun tearDown() = SecurityContextHolder.clearContext()

    @Test
    fun `every partner reads the product profile and none of them writes it`() {
        partners.forEach { persona ->
            withClue("$persona on profiel") { access("profiel", persona) shouldBe FormAccess.READ }
        }
    }

    @Test
    fun `a section is writable by its behandelaar and invisible to the other three`() {
        val owners =
            mapOf(
                "fms" to beroepsvereniging,
                "zn" to verzekeraar,
                "farma" to farmaceut,
                "patienten" to patienten,
            )

        owners.forEach { (compartment, owner) ->
            withClue("$owner on their own $compartment") { access(compartment, owner) shouldBe FormAccess.WRITE }
            owners.values.filterNot { it == owner }.forEach { outsider ->
                withClue("$outsider on $compartment") { access(compartment, outsider) shouldBe FormAccess.NONE }
            }
        }
    }

    @Test
    fun `the shared control actions are writable by every participant`() {
        partners.forEach { persona ->
            withClue("$persona on acties") { access("acties", persona) shouldBe FormAccess.WRITE }
        }
    }

    @Test
    fun `the coordinator writes the product profile, the shared actions and the internal one`() {
        listOf("profiel", "acties", "intern").forEach { compartment ->
            withClue("the coordinator on $compartment") {
                access(compartment, coordinator, coordinatorRoles) shouldBe FormAccess.WRITE
            }
        }
    }

    @Test
    fun `the coordinator reads every partner section and writes none of them`() {
        secties.forEach { sectie ->
            withClue("the coordinator on $sectie") {
                access(sectie, coordinator, coordinatorRoles) shouldBe FormAccess.READ
            }
        }
    }

    @Test
    fun `the internal compartment is invisible to every partner`() {
        partners.forEach { persona ->
            withClue("$persona on intern") { access("intern", persona) shouldBe FormAccess.NONE }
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
        access("profiel", verzekeraar, sections = emptyList()) shouldBe FormAccess.READ
        access("acties", verzekeraar, sections = emptyList()) shouldBe FormAccess.WRITE
    }

    @Test
    fun `finalisation demotes every writer and leaves the rest where they were`() {
        whenever(forms.findById(UUID.fromString(case.id)))
            .thenReturn(
                Optional.of(
                    PpForm(
                        caseId = UUID.fromString(case.id),
                        createdBy = coordinator,
                        createdOn = Instant.parse("2026-11-17T09:00:00Z"),
                        finalisedOn = Instant.parse("2026-11-17T16:00:00Z"),
                        finalisedBy = coordinator,
                    ),
                ),
            )

        access("fms", beroepsvereniging) shouldBe FormAccess.READ
        access("acties", farmaceut) shouldBe FormAccess.READ
        access("profiel", coordinator, coordinatorRoles) shouldBe FormAccess.READ
        access("intern", coordinator, coordinatorRoles) shouldBe FormAccess.READ
        access("farma", verzekeraar) shouldBe FormAccess.NONE
        access("intern", farmaceut) shouldBe FormAccess.NONE
    }

    @Test
    fun `vaststellen is the coordinator's role and nobody else's`() {
        service.mayFinalise(coordinatorRoles) shouldBe true
        service.mayFinalise(setOf("ROLE_USER", "ROLE_EXTERNAL_PARTNER")) shouldBe false
        service.mayFinalise(emptySet()) shouldBe false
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
