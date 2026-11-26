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
import com.ritense.partnerportal.documents.DocumentUploadService
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.forms.persistence.PpForm
import com.ritense.partnerportal.forms.persistence.PpFormId
import com.ritense.partnerportal.forms.persistence.PpFormRepository
import com.ritense.partnerportal.tasks.UnsupportedAttachmentTypeException
import com.ritense.partnerportal.valtimo.ValtimoCaseItem
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoRelatedFile
import com.ritense.partnerportal.valtimo.ValtimoTeamRef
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
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import org.springframework.web.socket.CloseStatus
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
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
    private val tabs: FormTabService = mock()
    private val valtimo: ValtimoClient = mock()
    private val caseDetail: CaseDetailService = mock()
    private val comments: CommentService = mock()
    private val uploads: DocumentUploadService = mock()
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

    private val values =
        mapOf(
            "profiel" to json("""{"risicoprofiel": "3 van 3 delen ingediend", "instroomroute": "Intramuraal", "adviesRoute": ""}"""),
            "fms" to json("""{"plaatsbepaling": "Tweedelijns, na platinum"}"""),
        )

    private fun json(text: String) = mapper.readTree(text) as ObjectNode

    private fun holder(
        assignee: String? = null,
        team: ValtimoTeamRef? = null,
        offeredToMe: Boolean = false,
    ) = SectionHolder(assignee = assignee, team = team, offeredToMe = offeredToMe)

    private fun tabOf(
        definition: FormDefinition,
        sections: Map<String, SectionHolder> = mapOf("fms" to holder(assignee = "m.devries@neurologie.nl")),
        values: Map<String, ObjectNode> = this.values,
    ) = FormTab(FORM, "Risicoduiding", definition, values, sections, taskIds = listOf("task-fms"))

    private fun givenTab(tab: FormTab?) {
        whenever(tabs.tab(eq(caseId.toString()), eq(FORM), any(), any())).thenReturn(tab)
    }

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

    /** `profiel` is the compartment this partner may write, so the file field goes on that one. */
    private fun withBijlagen(from: FormDefinition = definition) =
        from.copy(
            compartments =
                from.compartments.map { compartment ->
                    if (compartment.key == "profiel") {
                        compartment.copy(
                            velden =
                                compartment.velden +
                                    FormVeld(
                                        key = "bijlagen",
                                        pointer = "/rapidReview/bijlagen",
                                        label = "Bijlagen",
                                        type = FormVeld.TYPE_BESTANDEN,
                                        extensies = listOf("pdf"),
                                    ),
                        )
                    } else {
                        compartment
                    }
                },
        )

    private fun upload(
        name: String = "Richtlijn.pdf",
        type: String = "application/pdf",
    ) = MockMultipartFile("file", name, type, "pdf-bytes".toByteArray())

    private fun room(
        compartmentKey: String = "profiel",
        seededOn: Instant? = null,
        readyOn: Instant? = null,
        readyBy: String? = null,
    ) = PpRoom(
        id = roomId,
        caseId = caseId,
        kind = PpRoom.KIND_COMPARTMENT,
        formKey = FORM,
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
                FormAccessService(caseDetail, props, forms),
                tabs,
                valtimo,
                props,
                mapper,
                comments,
                uploads,
            )
        whenever(comments.summaryOf(any())).thenReturn(CommentSummary.NONE)
        whenever(caseDetail.requireVisible(caseId.toString())).thenReturn(caseRow)
        givenTab(tabOf(definition))
        whenever(rooms.findByCaseIdAndFormKeyAndCompartmentKey(eq(caseId), eq(FORM), any())).thenAnswer { room(it.arguments[1] as String) }
        whenever(forms.findById(PpFormId(caseId, FORM))).thenReturn(Optional.empty())
        whenever(forms.saveAndFlush(any())).thenAnswer { it.arguments[0] }
        whenever(forms.finalise(eq(caseId), eq(FORM), any(), any())).thenReturn(1)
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
        whenever(rooms.findByCaseIdAndFormKeyAndCompartmentKey(caseId, FORM, "profiel")).thenReturn(null)
        whenever(rooms.saveAndFlush(any())).thenAnswer { it.arguments[0] }

        val profiel = compartment("profiel")

        profiel.seeded shouldBe false
        verify(rooms).saveAndFlush(any())
    }

    @Test
    fun `losing the create race re-reads the winner's room`() {
        whenever(rooms.findByCaseIdAndFormKeyAndCompartmentKey(caseId, FORM, "profiel"))
            .thenReturn(null)
            .thenReturn(room())
        whenever(rooms.saveAndFlush(any())).thenThrow(DataIntegrityViolationException("uq_pp_room_case_compartment"))

        compartment("profiel").roomId shouldBe roomId.toString()
    }

    @Test
    fun `values are the tab's, per compartment`() {
        val waarden = mapper.readTree(compartment("profiel").waarden)

        waarden.get("risicoprofiel").asString() shouldBe "3 van 3 delen ingediend"
        waarden.get("instroomroute").asString() shouldBe "Intramuraal"
        waarden.get("adviesRoute").asString() shouldBe ""
        waarden.size() shouldBe 3
        waarden.has("plaatsbepaling") shouldBe false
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
    fun `a team-held compartment names the team that holds it`() {
        givenTab(tabOf(definition, sections = mapOf("fms" to holder(team = ValtimoTeamRef("fms", "Beroepsvereniging Neurologie")))))

        val fms = compartment("fms")

        fms.access shouldBe "none"
        fms.eigenaar shouldBe "Beroepsvereniging Neurologie"
    }

    @Test
    fun `a compartment with both an assignee and a team names the assignee's organisation`() {
        givenTab(
            tabOf(
                definition,
                sections =
                    mapOf(
                        "fms" to
                            holder(
                                assignee = "m.devries@neurologie.nl",
                                team = ValtimoTeamRef("zn", "Zorgverzekeraars Nederland"),
                            ),
                    ),
            ),
        )

        compartment("fms").eigenaar shouldBe "Beroepsvereniging Neurologie"
    }

    /**
     * The behandelaar a real definition names is whoever the dossier says, not one of five
     * personas — `Voorbehouden aan h.mulder@ziekenhuizen.test` is what the locked note used to say.
     */
    @Test
    fun `a behandelaar the configuration does not know is named by their team`() {
        givenTab(
            tabOf(
                definition,
                sections =
                    mapOf(
                        "fms" to
                            holder(
                                assignee = "h.mulder@ziekenhuizen.test",
                                team = ValtimoTeamRef("ziekenhuizen", "Inkooporganisaties (ziekenhuizen)"),
                            ),
                    ),
            ),
        )

        compartment("fms").eigenaar shouldBe "Inkooporganisaties (ziekenhuizen)"
    }

    @Test
    fun `a behandelaar with no team is named by the party their domain belongs to`() {
        givenTab(tabOf(definition, sections = mapOf("fms" to holder(assignee = "h.mulder@ziekenhuizen.test"))))

        compartment("fms").eigenaar shouldBe "Inkooporganisaties (ziekenhuizen)"
    }

    @Test
    fun `a behandelaar nothing at all is known about is named as a person, never as an address`() {
        givenTab(tabOf(definition, sections = mapOf("fms" to holder(assignee = "i.jansen@onbekend.test"))))

        compartment("fms").eigenaar shouldBe "I. Jansen"
    }

    @Test
    fun `a compartment nobody holds names nobody`() {
        givenTab(tabOf(definition, sections = mapOf("fms" to holder())))

        compartment("fms").eigenaar shouldBe null
    }

    @Test
    fun `a compartment whose sectie this case does not run is not offered at all`() {
        givenTab(tabOf(definition, sections = emptyMap()))

        service.form(caseId.toString(), FORM).compartments.map { it.key } shouldBe listOf("profiel")
    }

    @Test
    fun `a rijen field's rows come from the tab`() {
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
        givenTab(
            tabOf(
                FormDefinition("tsg-instroom", listOf(rijen)),
                values = mapOf("acties" to json("""{"controlActions": [{"actie": "Start- en stopcriteria opstellen"}]}""")),
            ),
        )

        val waarden = mapper.readTree(compartment("acties").waarden)

        waarden
            .get("controlActions")
            .first()
            .get("actie")
            .asString() shouldBe "Start- en stopcriteria opstellen"
    }

    @Test
    fun `a claimed but undelivered seed still reads as unseeded`() {
        whenever(rooms.findByCaseIdAndFormKeyAndCompartmentKey(caseId, FORM, "profiel"))
            .thenReturn(room(seededOn = Instant.parse("2026-11-17T09:01:00Z")))
        whenever(updates.hasUpdates(roomId)).thenReturn(false)

        compartment("profiel").seeded shouldBe false
    }

    @Test
    fun `a delivered seed reads as seeded`() {
        whenever(rooms.findByCaseIdAndFormKeyAndCompartmentKey(caseId, FORM, "profiel"))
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
    fun `a form of nothing but text never asks Valtimo which files are on the case`() {
        service.markReady(caseId.toString(), FORM, "profiel", "{}", BASELINE)

        verify(valtimo, never()).caseFiles(any())
    }

    @Test
    fun `marking a section ready writes its files in Valtimo's own shape`() {
        givenTab(tabOf(withBijlagen()))
        whenever(valtimo.caseFiles(caseId.toString()))
            .thenReturn(listOf(ValtimoRelatedFile(fileId = "f1", fileName = "Richtlijn.pdf", sizeInBytes = 2048)))

        service.markReady(
            caseId.toString(),
            FORM,
            "profiel",
            """{"bijlagen": [{"resourceId": "f1", "naam": "verzonnen.pdf", "grootte": 1, "type": "application/pdf"}]}""",
            BASELINE,
        )

        val content = argumentCaptor<JsonNode>()
        verify(valtimo).modifyDocument(eq(caseId.toString()), content.capture())
        content.firstValue
            .path("rapidReview")
            .path("bijlagen")
            .toString() shouldBe
            """[{"name":"Richtlijn.pdf","originalName":"Richtlijn.pdf","size":2048,""" +
            """"type":"application/pdf","storage":"url","data":{"resourceId":"f1"}}]"""
    }

    @Test
    fun `a file that is not on the case leaves the section unwritten and not ready`() {
        givenTab(tabOf(withBijlagen()))
        whenever(valtimo.caseFiles(caseId.toString())).thenReturn(emptyList())

        shouldThrow<IllegalArgumentException> {
            service.markReady(caseId.toString(), FORM, "profiel", """{"bijlagen": [{"resourceId": "elders"}]}""", BASELINE)
        }

        verify(valtimo, never()).modifyDocument(any(), any())
        verify(rooms, never()).setReady(any(), any(), any(), any(), any())
    }

    @Test
    fun `a file uploaded on a section is put on the case and handed back as its entry`() {
        givenTab(tabOf(withBijlagen()))
        whenever(uploads.store(eq(caseId.toString()), eq("Richtlijn.pdf"), any())).thenReturn("f1")

        val file = service.uploadFile(caseId.toString(), FORM, "profiel", "bijlagen", upload())

        file shouldBe FormFile(resourceId = "f1", naam = "Richtlijn.pdf", grootte = 9, type = "application/pdf")
    }

    @Test
    fun `an extension the field does not declare is refused before anything is stored`() {
        givenTab(tabOf(withBijlagen()))

        shouldThrow<UnsupportedAttachmentTypeException> {
            service.uploadFile(caseId.toString(), FORM, "profiel", "bijlagen", upload(name = "macro.xlsm"))
        }

        verify(uploads, never()).store(any(), any(), any())
    }

    @Test
    fun `a field that takes no files is a neutral 404, not a place to put one`() {
        givenTab(tabOf(withBijlagen()))

        shouldThrow<CaseNotFoundException> {
            service.uploadFile(caseId.toString(), FORM, "profiel", "instroomroute", upload())
        }

        verify(uploads, never()).store(any(), any(), any())
    }

    @Test
    fun `a read-only holder cannot upload to a section either`() {
        givenTab(tabOf(withBijlagen(readOnlyProfiel)))

        shouldThrow<AccessDeniedException> {
            service.uploadFile(caseId.toString(), FORM, "profiel", "bijlagen", upload())
        }

        verify(uploads, never()).store(any(), any(), any())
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
        whenever(rooms.findByCaseIdAndFormKeyAndCompartmentKey(caseId, FORM, "profiel"))
            .thenReturn(room(readyOn = Instant.parse("2026-11-17T10:00:00Z"), readyBy = partner))

        service.markReady(caseId.toString(), FORM, "profiel", "{}", BASELINE).readyOn shouldBe "2026-11-17T10:00:00Z"

        verify(valtimo, never()).modifyDocument(any(), any())
        verify(rooms, never()).setReady(any(), any(), any(), any(), any())
    }

    @Test
    fun `withdrawing clears both columns and writes no values`() {
        whenever(rooms.findByCaseIdAndFormKeyAndCompartmentKey(caseId, FORM, "profiel"))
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
        givenTab(tabOf(readOnlyProfiel))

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

        verify(tabs, never()).tab(any(), any(), any(), any())
        verify(rooms, never()).saveAndFlush(any())
    }

    @Test
    fun `a form tab this user does not see is a neutral 404`() {
        givenTab(null)

        shouldThrow<CaseNotFoundException> { service.form(caseId.toString(), FORM) }

        verify(rooms, never()).saveAndFlush(any())
    }

    @Test
    fun `a partner cannot finalise the form`() {
        shouldThrow<AccessDeniedException> { service.finalise(caseId.toString(), FORM, listOf(state("profiel"))) }

        verify(valtimo, never()).modifyDocument(any(), any())
        verify(valtimo, never()).completeTask(any())
        verify(forms, never()).finalise(any(), any(), any(), any())
    }

    @Test
    fun `finalising with a section still open is a 409 that touches nothing`() {
        asCoordinator()

        shouldThrow<FormFinalisationException.NotReady> {
            service.finalise(caseId.toString(), FORM, listOf(state("profiel")))
        }.sections shouldBe listOf("fms")

        verify(valtimo, never()).modifyDocument(any(), any())
        verify(valtimo, never()).completeTask(any())
        verify(forms, never()).finalise(any(), any(), any(), any())
    }

    @Test
    fun `finalising writes what no gereedmelding covers and then completes the sectie tasks`() {
        asCoordinator()
        readySection()
        val finalised =
            service.finalise(caseId.toString(), FORM, listOf(state("profiel", """{"instroomroute": "Extramuraal"}"""), state("fms")))

        val content = argumentCaptor<JsonNode>()
        inOrder(valtimo, forms).apply {
            verify(valtimo).modifyDocument(eq(caseId.toString()), content.capture())
            verify(valtimo).completeTask("task-fms")
            verify(forms).finalise(eq(caseId), eq(FORM), eq(partner), any())
        }
        verify(valtimo, times(1)).completeTask(any())
        finalised.finalisedOn shouldNotBe null
        finalised.mayFinalise shouldBe false
        content.firstValue.toString() shouldBe
            """{"rapidReview":{"risicoprofiel":"","adviesRoute":""},"instroomroute":"Extramuraal"}"""
    }

    @Test
    fun `losing the finalise race is a 409 rather than a second pass over the tasks`() {
        asCoordinator()
        readySection()
        whenever(forms.finalise(eq(caseId), eq(FORM), any(), any())).thenReturn(0)

        shouldThrow<FormFinalisationException.AlreadyFinalised> {
            service.finalise(caseId.toString(), FORM, listOf(state("profiel")))
        }
    }

    @Test
    fun `an already finalised form is a 409 before Valtimo is touched at all`() {
        asCoordinator()
        readySection()
        whenever(forms.findById(PpFormId(caseId, FORM))).thenReturn(Optional.of(finalisedForm))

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
        whenever(valtimo.completeTask("task-fms")).thenThrow(RuntimeException("Valtimo said no"))

        shouldThrow<RuntimeException> { service.finalise(caseId.toString(), FORM, listOf(state("profiel"))) }

        verify(forms, never()).finalise(any(), any(), any(), any())
        verify(sockets, never()).closeAll(any(), any())
    }

    @Test
    fun `finalising compacts the rooms it was given a baseline for and sends every socket away`() {
        asCoordinator()
        readySection()
        whenever(rooms.findAllByCaseIdAndFormKey(caseId, FORM))
            .thenReturn(listOf(room("profiel"), room("fms")))

        service.finalise(caseId.toString(), FORM, listOf(state("profiel")))

        verify(store).compact(eq(roomId), eq(Base64.getDecoder().decode(BASELINE)))
        verify(sockets, times(2)).closeAll(eq(roomId), eq(CloseStatus.NORMAL))
    }

    @Test
    fun `a baseline for a compartment the caller does not write is ignored`() {
        asCoordinator()
        readySection()
        whenever(rooms.findAllByCaseIdAndFormKey(caseId, FORM)).thenReturn(listOf(room("fms")))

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
        whenever(rooms.findByCaseIdAndFormKeyAndCompartmentKey(caseId, FORM, "fms"))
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
            createdBy = partner,
            createdOn = Instant.parse("2026-11-17T09:00:00Z"),
            finalisedOn = Instant.parse("2026-11-17T16:00:00Z"),
            finalisedBy = partner,
        )

    private companion object {
        // A real `Y.encodeStateAsUpdate` of an empty doc, never interpreted here.
        private const val BASELINE = "AAA="
        private const val FORM = "risicoduiding"
    }
}
