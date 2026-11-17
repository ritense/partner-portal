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
import com.ritense.partnerportal.collab.DocumentRoomRegistry
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.valtimo.ValtimoCaseItem
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.UUID

class FormServiceTest {
    private val rooms: PpRoomRepository = mock()
    private val updates: PpDocUpdateRepository = mock()
    private val sockets: DocumentRoomRegistry = mock()
    private val definitions: FormDefinitionLoader = mock()
    private val valtimo: ValtimoClient = mock()
    private val caseDetail: CaseDetailService = mock()
    private val mapper = ObjectMapper()
    private lateinit var service: FormService

    private val caseId = UUID.fromString("a93c63fa-a9f4-4f48-b7ac-63d03a046ee5")
    private val roomId = UUID.fromString("2c1e3b8a-1f8a-4f52-9c5f-6e2f0a31bb11")

    private val partner = "j.jansen@farmabv.nl"

    private val definition =
        FormDefinition(
            caseDefinitionKey = "tsg-instroom",
            compartments =
                listOf(
                    FormCompartment(
                        key = "profiel",
                        titel = "Productprofiel",
                        audience = FormAudience(write = listOf(FormAudience.PARTICIPANTS)),
                        velden =
                            listOf(
                                FormVeld("risicoprofiel", "/rapidReview/risicoprofiel", "Risicoprofiel", "textarea"),
                                FormVeld("instroomroute", "/instroomroute", "Instroomroute", "text"),
                                FormVeld("adviesRoute", "/rapidReview/adviesRoute", "Adviesroute", "text"),
                            ),
                    ),
                    FormCompartment(
                        key = "fms",
                        titel = "Sectie beroepsvereniging",
                        sectie = "fms",
                        audience = FormAudience(write = listOf(FormAudience.OWNER)),
                        velden = listOf(FormVeld("plaatsbepaling", "/secties/fms/plaatsbepaling", "Plaatsbepaling", "textarea")),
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
              "fms.plaatsbepaling": "Tweedelijns, na platinum",
              "meta.sections": ["fms"],
              "meta.behandelaar.fms": "m.devries@neurologie.nl"
            }
            """.trimIndent(),
        )

    private val caseRow =
        ValtimoCaseRow(
            id = caseId.toString(),
            items = listOf(ValtimoCaseItem(key = "participants", value = listOf(partner))),
        )

    /** The same two compartments, with the product profile readable rather than writable. */
    private val readOnlyProfiel =
        definition.copy(
            compartments =
                definition.compartments.map { compartment ->
                    if (compartment.key == "profiel") {
                        compartment.copy(audience = FormAudience(read = listOf(FormAudience.PARTICIPANTS)))
                    } else {
                        compartment
                    }
                },
        )

    private fun room(
        compartmentKey: String = "profiel",
        seededOn: Instant? = null,
        readyOn: Instant? = null,
        readyBy: String? = null,
    ) = PpRoom(
        id = roomId,
        caseId = caseId,
        kind = PpRoom.KIND_COMPARTMENT,
        compartmentKey = compartmentKey,
        createdBy = partner,
        createdOn = Instant.parse("2026-11-17T09:00:00Z"),
        seededOn = seededOn,
        readyOn = readyOn,
        readyBy = readyBy,
    )

    private fun compartment(key: String) = service.form(caseId.toString()).compartments.single { it.key == key }

    @BeforeEach
    fun setUp() {
        val props = testProperties()
        service =
            FormService(
                rooms,
                updates,
                sockets,
                FormAccessService(caseDetail, props),
                definitions,
                valtimo,
                props,
                mapper,
            )
        whenever(caseDetail.requireVisible(caseId.toString())).thenReturn(caseRow)
        whenever(definitions.forCaseDefinition("tsg-instroom")).thenReturn(definition)
        whenever(valtimo.formValues(caseId.toString())).thenReturn(widgetValues)
        whenever(rooms.findByCaseIdAndCompartmentKey(eq(caseId), any())).thenAnswer { room(it.arguments[1] as String) }
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(partner, "n/a", emptyList())
    }

    @AfterEach
    fun tearDown() = SecurityContextHolder.clearContext()

    @Test
    fun `opening the tab twice hands back the same room`() {
        compartment("profiel").roomId shouldBe roomId.toString()
        // Two room ids for one compartment would be two CRDT logs.
        verify(rooms, never()).saveAndFlush(any())
    }

    @Test
    fun `the first opener creates the room`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel")).thenReturn(null)
        whenever(rooms.saveAndFlush(any())).thenAnswer { it.arguments[0] }

        val profiel = compartment("profiel")

        profiel.seeded shouldBe false
        verify(rooms).saveAndFlush(any())
    }

    @Test
    fun `losing the create race re-reads the winner's room`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel"))
            .thenReturn(null)
            .thenReturn(room())
        whenever(rooms.saveAndFlush(any())).thenThrow(DataIntegrityViolationException("uq_pp_room_case_compartment"))

        compartment("profiel").roomId shouldBe roomId.toString()
    }

    @Test
    fun `values are projected per compartment from the widget's flat answer`() {
        val waarden = mapper.readTree(compartment("profiel").waarden)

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
        whenever(valtimo.formValues(caseId.toString()))
            .thenReturn(mapper.readTree("""{"profiel.risicoprofiel": null, "meta.sections": ["fms"]}"""))

        val waarden = mapper.readTree(compartment("profiel").waarden)

        waarden.size() shouldBe 3
        waarden.get("risicoprofiel").asString() shouldBe ""
        waarden.get("instroomroute").asString() shouldBe ""
    }

    @Test
    fun `a compartment this user may not see arrives named and empty`() {
        // The fms section belongs to its behandelaar, who is not the signed-in partner. The
        // confidentiality claim is that the values are absent, not hidden.
        val fms = compartment("fms")

        fms.access shouldBe "none"
        fms.titel shouldBe "Sectie beroepsvereniging"
        fms.eigenaar shouldBe "Beroepsvereniging Neurologie"
        fms.velden.shouldBeEmpty()
        fms.waarden shouldBe "{}"
    }

    @Test
    fun `a compartment whose sectie this case does not run is not offered at all`() {
        whenever(valtimo.formValues(caseId.toString()))
            .thenReturn(mapper.readTree("""{"meta.sections": []}"""))

        service.form(caseId.toString()).compartments.map { it.key } shouldBe listOf("profiel")
    }

    @Test
    fun `a rijen field's rows come from its own table widget`() {
        val rijen =
            FormCompartment(
                key = "acties",
                titel = "Beheersacties",
                audience = FormAudience(write = listOf(FormAudience.PARTICIPANTS)),
                velden =
                    listOf(
                        FormVeld(
                            key = "controlActions",
                            pointer = "/controlActions",
                            label = "Beheersacties",
                            type = FormVeld.TYPE_RIJEN,
                            kolommen = listOf(FormKolom("actie", "Actie")),
                        ),
                    ),
            )
        whenever(definitions.forCaseDefinition("tsg-instroom"))
            .thenReturn(FormDefinition("tsg-instroom", listOf(rijen)))
        whenever(valtimo.formRows(caseId.toString(), "acties-controlActions"))
            .thenReturn(mapper.readTree("""[{"actie": "Start- en stopcriteria opstellen"}]"""))

        val waarden = mapper.readTree(compartment("acties").waarden)

        waarden
            .get("controlActions")
            .first()
            .get("actie")
            .asString() shouldBe "Start- en stopcriteria opstellen"
    }

    @Test
    fun `no table widget is called for a compartment this user is not in`() {
        service.form(caseId.toString())

        // The second call is the one a `rijen` field would cost; the fms compartment is `none`,
        // and a value nobody may see is a value nobody asks Valtimo for.
        verify(valtimo, never()).formRows(any(), any())
    }

    @Test
    fun `a claimed but undelivered seed still reads as unseeded`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel"))
            .thenReturn(room(seededOn = Instant.parse("2026-11-17T09:01:00Z")))
        whenever(updates.hasUpdates(roomId)).thenReturn(false)

        compartment("profiel").seeded shouldBe false
    }

    @Test
    fun `a delivered seed reads as seeded`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel"))
            .thenReturn(room(seededOn = Instant.parse("2026-11-17T09:01:00Z")))
        whenever(updates.hasUpdates(roomId)).thenReturn(true)

        compartment("profiel").seeded shouldBe true
    }

    @Test
    fun `marking a section ready writes its values to Valtimo before the flag is set`() {
        val ready = service.markReady(caseId.toString(), "profiel", """{"instroomroute": "Extramuraal"}""")

        val content = argumentCaptor<JsonNode>()
        inOrder(valtimo, rooms).apply {
            verify(valtimo).modifyDocument(eq(caseId.toString()), content.capture())
            verify(rooms).setReady(eq(roomId), any(), eq(partner), eq(partner), any())
        }
        // Only this compartment's own pointers, and a field the browser left out is cleared
        // rather than left behind.
        content.firstValue.toString() shouldBe
            """{"rapidReview":{"risicoprofiel":"","adviesRoute":""},"instroomroute":"Extramuraal"}"""
        ready.readyOn shouldNotBe null
        ready.readyDoor shouldBe "J. Jansen"
    }

    @Test
    fun `a Valtimo refusal leaves the section not ready`() {
        whenever(valtimo.modifyDocument(any(), any())).thenThrow(RuntimeException("Valtimo said no"))

        shouldThrow<RuntimeException> { service.markReady(caseId.toString(), "profiel", "{}") }

        verify(rooms, never()).setReady(any(), any(), any(), any(), any())
        verify(sockets, never()).broadcast(any(), any(), anyOrNull())
    }

    @Test
    fun `marking a section ready nudges the room so a second browser follows`() {
        service.markReady(caseId.toString(), "profiel", "{}")

        verify(sockets).broadcast(eq(roomId), any(), anyOrNull())
    }

    @Test
    fun `a second ready over an unchanged section writes nothing again`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel"))
            .thenReturn(room(readyOn = Instant.parse("2026-11-17T10:00:00Z"), readyBy = partner))

        // Editing clears the flag, so a section that is still ready is one Valtimo already has.
        service.markReady(caseId.toString(), "profiel", "{}").readyOn shouldBe "2026-11-17T10:00:00Z"

        verify(valtimo, never()).modifyDocument(any(), any())
        verify(rooms, never()).setReady(any(), any(), any(), any(), any())
    }

    @Test
    fun `withdrawing clears both columns and writes no values`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel"))
            .thenReturn(room(readyOn = Instant.parse("2026-11-17T10:00:00Z"), readyBy = partner))

        val withdrawn = service.withdrawReady(caseId.toString(), "profiel")

        verify(rooms).setReady(eq(roomId), eq(null), eq(null), eq(partner), any())
        verify(valtimo, never()).modifyDocument(any(), any())
        withdrawn.readyOn shouldBe null
        withdrawn.readyDoor shouldBe null
    }

    @Test
    fun `withdrawing a section nobody marked ready is still a 200`() {
        service.withdrawReady(caseId.toString(), "profiel").readyOn shouldBe null

        verify(rooms, never()).setReady(any(), any(), any(), any(), any())
    }

    @Test
    fun `a read-only holder cannot mark a section ready`() {
        whenever(definitions.forCaseDefinition("tsg-instroom")).thenReturn(readOnlyProfiel)

        shouldThrow<AccessDeniedException> { service.markReady(caseId.toString(), "profiel", "{}") }

        verify(valtimo, never()).modifyDocument(any(), any())
        verify(rooms, never()).setReady(any(), any(), any(), any(), any())
    }

    @Test
    fun `a section this form does not have is a neutral 404`() {
        shouldThrow<CaseNotFoundException> { service.markReady(caseId.toString(), "verzonnen", "{}") }

        verify(valtimo, never()).modifyDocument(any(), any())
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
