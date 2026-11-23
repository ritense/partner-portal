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

import com.ritense.partnerportal.api.generated.model.CompartmentStateDto
import com.ritense.partnerportal.cases.CaseDetailService
import com.ritense.partnerportal.cases.testProperties
import com.ritense.partnerportal.collab.DocumentRoomRegistry
import com.ritense.partnerportal.collab.DocumentUpdateStore
import com.ritense.partnerportal.comments.CommentService
import com.ritense.partnerportal.comments.CommentSummary
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.forms.persistence.PpForm
import com.ritense.partnerportal.forms.persistence.PpFormId
import com.ritense.partnerportal.forms.persistence.PpFormRepository
import com.ritense.partnerportal.valtimo.ValtimoCaseItem
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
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
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import org.springframework.web.socket.CloseStatus
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.Base64
import java.util.Optional
import java.util.UUID

class FormServiceTest {
    private val rooms: PpRoomRepository = mock()
    private val forms: PpFormRepository = mock()
    private val updates: PpDocUpdateRepository = mock()
    private val store: DocumentUpdateStore = mock()
    private val sockets: DocumentRoomRegistry = mock()
    private val definitions: FormDefinitionLoader = mock()
    private val valtimo: ValtimoClient = mock()
    private val caseDetail: CaseDetailService = mock()
    private val comments: CommentService = mock()
    private val mapper = ObjectMapper()
    private lateinit var service: FormService

    private val caseId = UUID.fromString("a93c63fa-a9f4-4f48-b7ac-63d03a046ee5")
    private val roomId = UUID.fromString("2c1e3b8a-1f8a-4f52-9c5f-6e2f0a31bb11")

    private val partner = "j.jansen@farmabv.nl"

    private val definition =
        FormDefinition(
            caseDefinitionKey = "tsg-instroom",
            key = "risicoduiding",
            titel = "Risicoduiding",
            widget = FormWidget("risicoduiding", "waarden"),
            taskKey = "sectie-inbreng",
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

    // Recorded from the running stack; `profiel.adviesRoute` is absent on purpose.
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

    private fun compartment(key: String) = service.form(caseId.toString(), FORM).compartments.single { it.key == key }

    @BeforeEach
    fun setUp() {
        val props = testProperties()
        service =
            FormService(
                rooms,
                forms,
                updates,
                store,
                sockets,
                FormAccessService(caseDetail, props, forms, rooms),
                definitions,
                valtimo,
                props,
                mapper,
                comments,
            )
        whenever(comments.summaryOf(any())).thenReturn(CommentSummary.NONE)
        whenever(caseDetail.requireVisible(caseId.toString())).thenReturn(caseRow)
        whenever(definitions.form("tsg-instroom", FORM)).thenReturn(definition)
        whenever(valtimo.formValues(caseId.toString(), "risicoduiding", "waarden")).thenReturn(widgetValues)
        whenever(valtimo.tasks("ALL")).thenReturn(listOf(ValtimoTask("task-inbreng", caseId.toString(), "sectie-inbreng")))
        whenever(rooms.findByCaseIdAndCompartmentKey(eq(caseId), any())).thenAnswer { room(it.arguments[1] as String) }
        whenever(forms.findById(any())).thenReturn(Optional.empty())
        whenever(forms.saveAndFlush(any())).thenAnswer { it.arguments[0] }
        whenever(forms.finalise(eq(caseId), any(), any(), any(), any())).thenReturn(1)
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(partner, "n/a", emptyList())
    }

    @AfterEach
    fun tearDown() = SecurityContextHolder.clearContext()

    @Test
    fun `opening the tab twice hands back the same room`() {
        compartment("profiel").roomId shouldBe roomId.toString()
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

        waarden.get("risicoprofiel").asString() shouldBe "3 van 3 delen ingediend"
        waarden.get("instroomroute").asString() shouldBe "Intramuraal"
        waarden.get("adviesRoute").asString() shouldBe ""
        waarden.size() shouldBe 3
        waarden.has("plaatsbepaling") shouldBe false
    }

    @Test
    fun `an unresolvable widget answer still projects every field`() {
        // The key has to survive: the browser writes all of them into the Y.Map on seeding.
        whenever(valtimo.formValues(caseId.toString(), "risicoduiding", "waarden"))
            .thenReturn(mapper.readTree("""{"profiel.risicoprofiel": null, "meta.sections": ["fms"]}"""))

        val waarden = mapper.readTree(compartment("profiel").waarden)

        waarden.size() shouldBe 3
        waarden.get("risicoprofiel").asString() shouldBe ""
        waarden.get("instroomroute").asString() shouldBe ""
    }

    @Test
    fun `a compartment this user may not see arrives named and empty`() {
        val fms = compartment("fms")

        fms.access shouldBe "none"
        fms.titel shouldBe "Sectie beroepsvereniging"
        fms.eigenaar shouldBe "Beroepsvereniging Neurologie"
        fms.velden.shouldBeEmpty()
        fms.waarden shouldBe "{}"
    }

    @Test
    fun `a compartment whose sectie this case does not run is not offered at all`() {
        whenever(valtimo.formValues(caseId.toString(), "risicoduiding", "waarden"))
            .thenReturn(mapper.readTree("""{"meta.sections": []}"""))

        service.form(caseId.toString(), FORM).compartments.map { it.key } shouldBe listOf("profiel")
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
        whenever(definitions.form("tsg-instroom", FORM)).thenReturn(definition.copy(compartments = listOf(rijen)))
        whenever(valtimo.formRows(caseId.toString(), "risicoduiding", "acties-controlActions"))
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
        service.form(caseId.toString(), FORM)

        verify(valtimo, never()).formRows(any(), any(), any())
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
        val ready = service.markReady(caseId.toString(), FORM, "profiel", """{"instroomroute": "Extramuraal"}""", BASELINE)

        val content = argumentCaptor<JsonNode>()
        inOrder(valtimo, rooms).apply {
            verify(valtimo).modifyDocument(eq(caseId.toString()), content.capture())
            verify(rooms).setReady(eq(roomId), any(), eq(partner), eq(partner), any())
        }
        content.firstValue.toString() shouldBe
            """{"rapidReview":{"risicoprofiel":"","adviesRoute":""},"instroomroute":"Extramuraal"}"""
        ready.readyOn shouldNotBe null
        ready.readyDoor shouldBe "J. Jansen"
    }

    @Test
    fun `a Valtimo refusal leaves the section not ready`() {
        whenever(valtimo.modifyDocument(any(), any())).thenThrow(RuntimeException("Valtimo said no"))

        shouldThrow<RuntimeException> { service.markReady(caseId.toString(), FORM, "profiel", "{}", BASELINE) }

        verify(rooms, never()).setReady(any(), any(), any(), any(), any())
        verify(sockets, never()).broadcast(any(), any(), anyOrNull())
    }

    @Test
    fun `marking a section ready nudges the room so a second browser follows`() {
        service.markReady(caseId.toString(), FORM, "profiel", "{}", BASELINE)

        verify(sockets).broadcast(eq(roomId), any(), anyOrNull())
    }

    @Test
    fun `a second ready over an unchanged section writes nothing again`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel"))
            .thenReturn(room(readyOn = Instant.parse("2026-11-17T10:00:00Z"), readyBy = partner))

        service.markReady(caseId.toString(), FORM, "profiel", "{}", BASELINE).readyOn shouldBe "2026-11-17T10:00:00Z"

        verify(valtimo, never()).modifyDocument(any(), any())
        verify(rooms, never()).setReady(any(), any(), any(), any(), any())
    }

    @Test
    fun `withdrawing clears both columns and writes no values`() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "profiel"))
            .thenReturn(room(readyOn = Instant.parse("2026-11-17T10:00:00Z"), readyBy = partner))

        val withdrawn = service.withdrawReady(caseId.toString(), FORM, "profiel")

        verify(rooms).setReady(eq(roomId), eq(null), eq(null), eq(partner), any())
        verify(valtimo, never()).modifyDocument(any(), any())
        withdrawn.readyOn shouldBe null
        withdrawn.readyDoor shouldBe null
    }

    @Test
    fun `withdrawing a section nobody marked ready is still a 200`() {
        service.withdrawReady(caseId.toString(), FORM, "profiel").readyOn shouldBe null

        verify(rooms, never()).setReady(any(), any(), any(), any(), any())
    }

    @Test
    fun `a read-only holder cannot mark a section ready`() {
        whenever(definitions.form("tsg-instroom", FORM)).thenReturn(readOnlyProfiel)

        shouldThrow<AccessDeniedException> { service.markReady(caseId.toString(), FORM, "profiel", "{}", BASELINE) }

        verify(valtimo, never()).modifyDocument(any(), any())
        verify(rooms, never()).setReady(any(), any(), any(), any(), any())
    }

    @Test
    fun `a section this form does not have is a neutral 404`() {
        shouldThrow<CaseNotFoundException> { service.markReady(caseId.toString(), FORM, "verzonnen", "{}", BASELINE) }

        verify(valtimo, never()).modifyDocument(any(), any())
    }

    @Test
    fun `a non-participant is refused before the document is read`() {
        whenever(caseDetail.requireVisible(caseId.toString()))
            .thenThrow(AccessDeniedException("Case is not visible to the current user"))

        shouldThrow<AccessDeniedException> { service.form(caseId.toString(), FORM) }

        verify(valtimo, never()).formValues(any(), any(), any())
        verify(rooms, never()).saveAndFlush(any())
    }

    @Test
    fun `a partner cannot finalise the form`() {
        shouldThrow<AccessDeniedException> { service.finalise(caseId.toString(), FORM, listOf(state("profiel"))) }

        verify(valtimo, never()).modifyDocument(any(), any())
        verify(valtimo, never()).completeTask(any())
        verify(forms, never()).finalise(any(), any(), any(), any(), any())
    }

    @Test
    fun `finalising with a section still open is a 409 that touches nothing`() {
        asCoordinator()

        shouldThrow<FormFinalisationException.NotReady> {
            service.finalise(caseId.toString(), FORM, listOf(state("profiel")))
        }.sections shouldBe listOf("fms")

        verify(valtimo, never()).modifyDocument(any(), any())
        verify(valtimo, never()).completeTask(any())
        verify(forms, never()).finalise(any(), any(), any(), any(), any())
    }

    @Test
    fun `finalising writes what no gereedmelding covers and then completes the form's own tasks`() {
        asCoordinator()
        readySection()
        whenever(valtimo.tasks("ALL")).thenReturn(
            listOf(
                ValtimoTask("task-inbreng", caseId.toString(), "sectie-inbreng"),
                ValtimoTask("task-elders", UUID.randomUUID().toString(), "sectie-inbreng"),
                ValtimoTask("task-review", caseId.toString(), "sectie-review"),
                ValtimoTask("task-anders", caseId.toString(), "iets-anders"),
            ),
        )

        service.finalise(caseId.toString(), FORM, listOf(state("profiel", """{"instroomroute": "Extramuraal"}"""), state("fms")))

        val content = argumentCaptor<JsonNode>()
        inOrder(valtimo, forms).apply {
            verify(valtimo).modifyDocument(eq(caseId.toString()), content.capture())
            verify(valtimo).completeTask("task-inbreng")
            verify(forms).finalise(eq(caseId), eq(FORM), eq(""), eq(partner), any())
        }
        verify(valtimo, never()).completeTask("task-elders")
        verify(valtimo, never()).completeTask("task-review")
        verify(valtimo, never()).completeTask("task-anders")
        content.firstValue.toString() shouldBe
            """{"rapidReview":{"risicoprofiel":"","adviesRoute":""},"instroomroute":"Extramuraal"}"""
    }

    @Test
    fun `losing the finalise race is a 409 rather than a second pass over the tasks`() {
        asCoordinator()
        readySection()
        whenever(forms.finalise(eq(caseId), any(), any(), any(), any())).thenReturn(0)

        shouldThrow<FormFinalisationException.AlreadyFinalised> {
            service.finalise(caseId.toString(), FORM, listOf(state("profiel")))
        }
    }

    @Test
    fun `an already finalised form is a 409 before Valtimo is touched at all`() {
        asCoordinator()
        readySection()
        whenever(forms.findById(PpFormId(caseId, FORM, ""))).thenReturn(Optional.of(finalisedForm))

        shouldThrow<FormFinalisationException.AlreadyFinalised> {
            service.finalise(caseId.toString(), FORM, listOf(state("profiel")))
        }

        verify(valtimo, never()).modifyDocument(any(), any())
        verify(valtimo, never()).completeTask(any())
    }

    @Test
    fun `a task completion failure leaves the form editable`() {
        asCoordinator()
        readySection()
        whenever(valtimo.completeTask("task-inbreng")).thenThrow(RuntimeException("Valtimo said no"))

        shouldThrow<RuntimeException> { service.finalise(caseId.toString(), FORM, listOf(state("profiel"))) }

        verify(forms, never()).finalise(any(), any(), any(), any(), any())
        verify(sockets, never()).closeAll(any(), any())
    }

    @Test
    fun `finalising compacts the rooms it was given a baseline for and sends every socket away`() {
        asCoordinator()
        readySection()
        whenever(rooms.findAllByCaseIdAndKind(caseId, PpRoom.KIND_COMPARTMENT))
            .thenReturn(listOf(room("profiel"), room("fms")))

        service.finalise(caseId.toString(), FORM, listOf(state("profiel")))

        verify(store).compact(eq(roomId), eq(Base64.getDecoder().decode(BASELINE)))
        verify(sockets, times(2)).closeAll(eq(roomId), eq(CloseStatus.NORMAL))
    }

    @Test
    fun `a baseline for a compartment the caller does not write is ignored`() {
        asCoordinator()
        readySection()
        whenever(rooms.findAllByCaseIdAndKind(caseId, PpRoom.KIND_COMPARTMENT)).thenReturn(listOf(room("fms")))

        service.finalise(caseId.toString(), FORM, listOf(state("fms")))

        verify(store, never()).compact(any(), any())
        verify(valtimo, never()).modifyDocument(any(), any())
    }

    @Test
    fun `a baseline that is not base64 leaves the log alone rather than failing the ready`() {
        service.markReady(caseId.toString(), FORM, "profiel", "{}", "niet eens base64!")

        verify(valtimo).modifyDocument(any(), any())
        verify(store, never()).compact(any(), any())
    }

    @Test
    fun `the form says which form it is, and a form without rounds has instance empty`() {
        val form = service.form(caseId.toString(), FORM)

        form.key shouldBe FORM
        form.titel shouldBe "Risicoduiding"
        form.instance shouldBe ""
        form.closed shouldBe false
    }

    @Test
    fun `a form the case definition does not have is a neutral 404`() {
        shouldThrow<CaseNotFoundException> { service.form(caseId.toString(), "verzonnen") }
    }

    @Test
    fun `a round form with no round running offers nothing`() {
        asCoordinator()
        roundForm(widgetValues)

        val form = service.form(caseId.toString(), ROUND)

        form.instance shouldBe null
        form.compartments.shouldBeEmpty()
        form.mayFinalise shouldBe false
        verify(rooms, never()).saveAndFlush(any())
        shouldThrow<CaseNotFoundException> { service.markReady(caseId.toString(), ROUND, "fms", "{}", BASELINE) }
        shouldThrow<FormFinalisationException.Closed> { service.finalise(caseId.toString(), ROUND, emptyList()) }
    }

    @Test
    fun `a round form's rooms are keyed by form, instance and compartment`() {
        roundForm(mapper.readTree("""{"meta.instance": "2", "meta.sections": ["fms"], "meta.behandelaar.fms": "$partner"}"""))

        val form = service.form(caseId.toString(), ROUND)

        form.instance shouldBe "2"
        form.compartments.single { it.key == "fms" }.access shouldBe "write"
        verify(rooms).findByCaseIdAndCompartmentKey(caseId, "$ROUND/2/fms")
        verify(rooms).findByCaseIdAndCompartmentKey(caseId, "$ROUND/2/profiel")
    }

    @Test
    fun `a section waiting its turn arrives as wait, with nothing in it`() {
        roundForm(
            mapper.readTree(
                """
                {"meta.instance": "2", "meta.volgorde": "sequentieel", "meta.sections": ["zn", "fms"],
                 "meta.behandelaar.fms": "$partner", "fms.plaatsbepaling": "geheim"}
                """.trimIndent(),
            ),
        )

        val fms = service.form(caseId.toString(), ROUND).compartments.single { it.key == "fms" }

        fms.access shouldBe "wait"
        fms.velden.shouldBeEmpty()
        fms.waarden shouldBe "{}"
        shouldThrow<AccessDeniedException> { service.markReady(caseId.toString(), ROUND, "fms", "{}", BASELINE) }
    }

    @Test
    fun `a form whose task is gone is closed, and cannot be vastgesteld`() {
        asCoordinator()
        readySection()
        whenever(valtimo.tasks("ALL")).thenReturn(emptyList())

        val form = service.form(caseId.toString(), FORM)

        form.closed shouldBe true
        form.mayFinalise shouldBe false
        shouldThrow<FormFinalisationException.Closed> { service.finalise(caseId.toString(), FORM, listOf(state("profiel"))) }
        verify(valtimo, never()).completeTask(any())
    }

    @Test
    fun `finalising a round completes its own task and closes only its own rooms`() {
        asCoordinator()
        val own = UUID.randomUUID()
        val other = UUID.randomUUID()
        roundForm(
            mapper.readTree("""{"meta.instance": "2", "meta.sections": ["fms"], "meta.behandelaar.fms": "m.devries@neurologie.nl"}"""),
        )
        whenever(valtimo.tasks("ALL")).thenReturn(
            listOf(
                ValtimoTask("task-review", caseId.toString(), "sectie-review"),
                ValtimoTask("task-inbreng", caseId.toString(), "sectie-inbreng"),
            ),
        )
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "$ROUND/2/fms"))
            .thenReturn(room("$ROUND/2/fms", readyOn = Instant.parse("2026-11-23T10:00:00Z")))
        whenever(rooms.findAllByCaseIdAndKind(caseId, PpRoom.KIND_COMPARTMENT)).thenReturn(
            listOf(room("$ROUND/2/fms").copyWithId(own), room("$ROUND/1/fms").copyWithId(other), room("fms").copyWithId(other)),
        )

        service.finalise(caseId.toString(), ROUND, emptyList())

        verify(valtimo).completeTask("task-review")
        verify(valtimo, never()).completeTask("task-inbreng")
        verify(forms).finalise(eq(caseId), eq(ROUND), eq("2"), eq(partner), any())
        verify(sockets).closeAll(eq(own), eq(CloseStatus.NORMAL))
        verify(sockets, never()).closeAll(eq(other), any())
    }

    private fun roundForm(values: JsonNode) {
        whenever(definitions.form("tsg-instroom", ROUND)).thenReturn(
            definition.copy(
                key = ROUND,
                titel = "Reviewronde",
                widget = FormWidget(ROUND, "waarden-review"),
                taskKey = "sectie-review",
                instanceColumn = "meta.instance",
                orderColumn = "meta.volgorde",
            ),
        )
        whenever(valtimo.formValues(caseId.toString(), ROUND, "waarden-review")).thenReturn(values)
        whenever(valtimo.tasks("ALL")).thenReturn(listOf(ValtimoTask("task-review", caseId.toString(), "sectie-review")))
    }

    private fun PpRoom.copyWithId(id: UUID) =
        PpRoom(
            id = id,
            caseId = caseId,
            kind = kind,
            compartmentKey = compartmentKey,
            createdBy = createdBy,
            createdOn = createdOn,
            readyOn = readyOn,
            readyBy = readyBy,
        )

    private fun asCoordinator() {
        val claims =
            mapOf(
                "sub" to "7f1d9b2c-0a4e-4c2a-9c62-1d7e3b4f5a60",
                "preferred_username" to partner,
                "realm_access" to mapOf("roles" to listOf("ROLE_USER", "ROLE_ZIN_COORDINATOR")),
            )
        val token = OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(300), claims)
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(DefaultOidcUser(emptyList(), token, "sub"), "n/a", emptyList())
    }

    private fun readySection() {
        whenever(rooms.findByCaseIdAndCompartmentKey(caseId, "fms"))
            .thenReturn(room("fms", readyOn = Instant.parse("2026-11-17T10:00:00Z"), readyBy = "m.devries@neurologie.nl"))
    }

    private fun state(
        key: String,
        waarden: String = "{}",
    ) = CompartmentStateDto(key = key, waarden = waarden, baseline = BASELINE)

    private val finalisedForm =
        PpForm(
            caseId = caseId,
            formKey = FORM,
            instance = "",
            createdBy = partner,
            createdOn = Instant.parse("2026-11-17T09:00:00Z"),
            finalisedOn = Instant.parse("2026-11-17T16:00:00Z"),
            finalisedBy = partner,
        )

    private companion object {
        // A real `Y.encodeStateAsUpdate` of an empty doc, never interpreted here.
        private const val BASELINE = "AAA="

        private const val FORM = "risicoduiding"
        private const val ROUND = "reviewronde"
    }
}
