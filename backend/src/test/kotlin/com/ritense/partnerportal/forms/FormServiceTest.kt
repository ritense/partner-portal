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
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.access.AccessDeniedException
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.UUID

class FormServiceTest {
    private val rooms: PpRoomRepository = mock()
    private val updates: PpDocUpdateRepository = mock()
    private val definitions: FormDefinitionLoader = mock()
    private val valtimo: ValtimoClient = mock()
    private val caseDetail: CaseDetailService = mock()
    private val mapper = ObjectMapper()
    private lateinit var service: FormService

    private val caseId = UUID.fromString("a93c63fa-a9f4-4f48-b7ac-63d03a046ee5")
    private val roomId = UUID.fromString("2c1e3b8a-1f8a-4f52-9c5f-6e2f0a31bb11")

    private val definition =
        FormDefinition(
            caseDefinitionKey = "tsg-instroom",
            compartments =
                listOf(
                    FormCompartment(
                        key = "profiel",
                        titel = "Productprofiel",
                        velden =
                            listOf(
                                FormVeld("risicoprofiel", "/rapidReview/risicoprofiel", "Risicoprofiel", "textarea"),
                                FormVeld("instroomroute", "/instroomroute", "Instroomroute", "text"),
                                FormVeld("adviesRoute", "/rapidReview/adviesRoute", "Adviesroute", "text"),
                            ),
                    ),
                ),
        )

    // Recorded from the running stack: GET /document/{id}/widget-tab/risicoduiding/widget/waarden.
    // `profiel.adviesRoute` is absent on purpose — a widget answers only for what it resolved.
    private val widgetValues =
        mapper.readTree(
            """
            {
              "profiel.risicoprofiel": "3 van 3 delen ingediend",
              "profiel.instroomroute": "Intramuraal",
              "fms.plaatsbepaling": "Tweedelijns, na platinum"
            }
            """.trimIndent(),
        )

    private fun room(seededOn: Instant? = null) =
        PpRoom(
            id = roomId,
            caseId = caseId,
            kind = PpRoom.KIND_COMPARTMENT,
            compartmentKey = "profiel",
            createdBy = "j.jansen@farmabv.nl",
            createdOn = Instant.parse("2026-11-17T09:00:00Z"),
            seededOn = seededOn,
        )

    @BeforeEach
    fun setUp() {
        service = FormService(rooms, updates, FormAccessService(caseDetail), definitions, valtimo, testProperties(), mapper)
        whenever(caseDetail.requireVisible(caseId.toString())).thenReturn(ValtimoCaseRow(id = caseId.toString()))
        whenever(definitions.forCaseDefinition("tsg-instroom")).thenReturn(definition)
        whenever(valtimo.formValues(caseId.toString())).thenReturn(widgetValues)
    }

    @Test
    fun `opening the tab twice hands back the same room`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel")).thenReturn(room())

        val form = service.form(caseId.toString())

        form.compartments.single().roomId shouldBe roomId.toString()
        // Two room ids for one compartment would be two CRDT logs.
        verify(rooms, never()).saveAndFlush(any())
    }

    @Test
    fun `the first opener creates the room`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel")).thenReturn(null)
        whenever(rooms.saveAndFlush(any())).thenAnswer { it.arguments[0] }

        val compartment = service.form(caseId.toString()).compartments.single()

        compartment.key shouldBe "profiel"
        compartment.seeded shouldBe false
        verify(rooms).saveAndFlush(any())
    }

    @Test
    fun `losing the create race re-reads the winner's room`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel"))
            .thenReturn(null)
            .thenReturn(room())
        whenever(rooms.saveAndFlush(any())).thenThrow(DataIntegrityViolationException("uq_pp_room_case_compartment"))

        service
            .form(caseId.toString())
            .compartments
            .single()
            .roomId shouldBe roomId.toString()
    }

    @Test
    fun `values are projected per compartment from the widget's flat answer`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel")).thenReturn(room())

        val waarden =
            mapper.readTree(
                service
                    .form(caseId.toString())
                    .compartments
                    .single()
                    .waarden,
            )

        // Re-keyed from `profiel.risicoprofiel` to the plain key the browser's Y.Map uses, and
        // never picking up `fms.plaatsbepaling`, which is another compartment's column.
        waarden.get("risicoprofiel").asString() shouldBe "3 van 3 delen ingediend"
        waarden.get("instroomroute").asString() shouldBe "Intramuraal"
        waarden.get("adviesRoute").asString() shouldBe ""
        waarden.size() shouldBe 3
        waarden.has("plaatsbepaling") shouldBe false
    }

    @Test
    fun `an unresolvable widget answer still projects every field`() {
        // A column the widget was never configured for, or a case whose value is absent, must not
        // cost the compartment its key — the browser writes all of them into the Y.Map on seeding.
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel")).thenReturn(room())
        whenever(valtimo.formValues(caseId.toString()))
            .thenReturn(mapper.readTree("""{"profiel.risicoprofiel": null}"""))

        val waarden =
            mapper.readTree(
                service
                    .form(caseId.toString())
                    .compartments
                    .single()
                    .waarden,
            )

        waarden.size() shouldBe 3
        waarden.get("risicoprofiel").asString() shouldBe ""
        waarden.get("instroomroute").asString() shouldBe ""
    }

    @Test
    fun `a claimed but undelivered seed still reads as unseeded`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel"))
            .thenReturn(room(seededOn = Instant.parse("2026-11-17T09:01:00Z")))
        whenever(updates.hasUpdates(roomId)).thenReturn(false)

        service
            .form(caseId.toString())
            .compartments
            .single()
            .seeded shouldBe false
    }

    @Test
    fun `a delivered seed reads as seeded`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel"))
            .thenReturn(room(seededOn = Instant.parse("2026-11-17T09:01:00Z")))
        whenever(updates.hasUpdates(roomId)).thenReturn(true)

        service
            .form(caseId.toString())
            .compartments
            .single()
            .seeded shouldBe true
    }

    @Test
    fun `a non-participant is refused before the document is read`() {
        whenever(caseDetail.requireVisible(caseId.toString()))
            .thenThrow(AccessDeniedException("Case is not visible to the current user"))

        shouldThrow<AccessDeniedException> { service.form(caseId.toString()) }

        verify(valtimo, never()).formValues(any())
        verify(rooms, never()).saveAndFlush(any())
    }
}
