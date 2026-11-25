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

import com.ritense.partnerportal.api.generated.model.TaskDetailDto
import com.ritense.partnerportal.api.generated.model.TaskSubmittedDto
import com.ritense.partnerportal.tasks.persistence.PpTaskUpload
import com.ritense.partnerportal.tasks.persistence.PpTaskUploadRepository
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoSignedUpload
import com.ritense.partnerportal.valtimo.ValtimoTask
import com.ritense.partnerportal.valtimo.ValtimoTaskForm
import com.ritense.partnerportal.valtimo.ValtimoTaskFormProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.StandardClaimNames
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import org.springframework.web.client.HttpClientErrorException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class TaskActionServiceTest {
    private val valtimo: ValtimoClient = mock()
    private val tasks: TaskDetailService = mock()
    private val uploads: PpTaskUploadRepository = mock()
    private val service = TaskActionService(valtimo, tasks, uploads, Clock.fixed(Instant.parse("2026-11-17T10:00:00Z"), ZoneOffset.UTC))
    private val detail: TaskDetailDto = mock()

    @BeforeEach
    fun setUp() {
        val idToken =
            OidcIdToken
                .withTokenValue("id-token")
                .subject(SUB)
                .claim(StandardClaimNames.PREFERRED_USERNAME, ME)
                .build()
        val principal = DefaultOidcUser(listOf(SimpleGrantedAuthority("ROLE_USER")), idToken)
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(principal, "n/a", principal.authorities)
        whenever(tasks.detail("t-1")).thenReturn(detail)
    }

    @AfterEach
    fun tearDown() = SecurityContextHolder.clearContext()

    @Test
    fun `an unclaimed task is assigned to the caller's own subject`() {
        whenever(tasks.find("t-1")).thenReturn(task(assignee = null))

        service.claim("t-1") shouldBe detail

        verify(valtimo).assign("t-1", SUB)
    }

    @Test
    fun `claiming my own task again does not call Valtimo`() {
        whenever(tasks.find("t-1")).thenReturn(task(assignee = ME))

        service.claim("t-1") shouldBe detail

        verify(valtimo, never()).assign(any(), any())
    }

    @Test
    fun `a task someone else holds is a conflict and is never reassigned`() {
        whenever(tasks.find("t-1")).thenReturn(task(assignee = "x@farmabv.nl"))

        shouldThrow<TaskAlreadyClaimedException> { service.claim("t-1") }

        verify(valtimo, never()).assign(any(), any())
    }

    @Test
    fun `a task out of reach is not found and not assigned`() {
        whenever(tasks.find("t-1")).thenThrow(TaskNotFoundException("t-1"))

        shouldThrow<TaskNotFoundException> { service.claim("t-1") }

        verify(valtimo, never()).assign(any(), any())
    }

    @Test
    fun `a file for my task is stored and registered but not attached to the case`() {
        whenever(tasks.find("t-1")).thenReturn(task(assignee = ME))
        whenever(valtimo.signUpload("Stabiliteit.pdf")).thenReturn(ValtimoSignedUpload(url = "http://store/put", key = "k-1"))
        whenever(valtimo.registerResource("k-1", "Stabiliteit.pdf", 3)).thenReturn(RES)

        val value = service.upload("t-1", MockMultipartFile("file", "C:\\docs\\Stabiliteit.pdf", "application/pdf", byteArrayOf(1, 2, 3)))

        value shouldBe
            TaskFileDto(
                name = "Stabiliteit.pdf",
                originalName = "Stabiliteit.pdf",
                size = 3,
                type = "application/pdf",
                data = TaskFileData(RES),
            )
        val order = inOrder(valtimo)
        order.verify(valtimo).signUpload("Stabiliteit.pdf")
        order.verify(valtimo).putBytes("http://store/put", byteArrayOf(1, 2, 3))
        order.verify(valtimo).registerResource("k-1", "Stabiliteit.pdf", 3)
        verify(valtimo, never()).attachToCase(any(), any())
        val staged = argumentCaptor<PpTaskUpload>().also { verify(uploads).save(it.capture()) }.firstValue
        staged.resourceId shouldBe UUID.fromString(RES)
        staged.taskId shouldBe "t-1"
        staged.username shouldBe ME
    }

    @Test
    fun `a submission forwards only the form's own fields`() {
        mySubmittableTask()
        whenever(uploads.findAllByTaskIdAndUsername("t-1", ME)).thenReturn(listOf(staged(RES)))

        service.submit(
            "t-1",
            """
            {"houdbaarheid": 36, "toelichting": "Zie bijlage", "nested": "ok",
             "bijlagen": [{"name": "a.pdf", "data": {"resourceId": "$RES"}}],
             "deadline": "1999-01-01", "deadlines.stabiliteitsdata": "x", "submit": true}
            """.trimIndent(),
        ) shouldBe TaskSubmittedDto(caseId = "case-1")

        val sent =
            argumentCaptor<JsonNode>()
                .also {
                    verify(
                        valtimo,
                    ).submitTaskForm(eq("pl-1"), eq("case-1"), eq("t-1"), it.capture())
                }.firstValue
        sent.propertyNames().toList() shouldContainExactlyInAnyOrder listOf("houdbaarheid", "toelichting", "nested", "bijlagen")
        verify(uploads).deleteAllByTaskId("t-1")
    }

    @Test
    fun `dotted keys are read and forwarded as nested paths, and only the form's own`() {
        mySubmittableTask(DOTTED_FORM)
        whenever(uploads.findAllByTaskIdAndUsername("t-1", ME)).thenReturn(listOf(staged(RES)))

        service.submit(
            "t-1",
            """
            {"pv": {"besluitStatusKeuze": "vastgesteld", "injected": "x",
                    "maatregel": {"titel": "T", "besluitStatus": "vastgesteld", "eigenaar": "x"},
                    "bijlagen": [{"data": {"resourceId": "$RES"}}]},
             "deadline": "1999-01-01"}
            """.trimIndent(),
        )

        val sent =
            argumentCaptor<JsonNode>()
                .also { verify(valtimo).submitTaskForm(eq("pl-1"), eq("case-1"), eq("t-1"), it.capture()) }
                .firstValue
        sent shouldBe
            JsonMapper.builder().build().readTree(
                """
                {"pv": {"besluitStatusKeuze": "vastgesteld",
                        "maatregel": {"titel": "T", "besluitStatus": "vastgesteld"},
                        "bijlagen": [{"data": {"resourceId": "$RES"}}]}}
                """.trimIndent(),
            )
    }

    @Test
    fun `a dotted file field naming a file not staged by me is refused`() {
        mySubmittableTask(DOTTED_FORM)
        whenever(uploads.findAllByTaskIdAndUsername("t-1", ME)).thenReturn(listOf(staged(RES)))

        shouldThrow<IllegalArgumentException> {
            service.submit(
                "t-1",
                """{"pv": {"bijlagen": [{"data": {"resourceId": "11111111-1111-1111-1111-111111111111"}}]}}""",
            )
        }
        verify(valtimo, never()).submitTaskForm(any(), any(), any(), any())
    }

    @Test
    fun `a file that was not staged for this task by me is refused before Valtimo sees it`() {
        mySubmittableTask()
        whenever(uploads.findAllByTaskIdAndUsername("t-1", ME)).thenReturn(listOf(staged(RES)))

        shouldThrow<IllegalArgumentException> {
            service.submit("t-1", """{"bijlagen": [{"data": {"resourceId": "11111111-1111-1111-1111-111111111111"}}]}""")
        }
        verify(valtimo, never()).submitTaskForm(any(), any(), any(), any())
    }

    @Test
    fun `a task that is not mine cannot be submitted`() {
        whenever(tasks.find("t-1")).thenReturn(task(assignee = null))

        shouldThrow<TaskNotClaimedException> { service.submit("t-1", "{}") }
        verify(valtimo, never()).submitTaskForm(any(), any(), any(), any())
    }

    @Test
    fun `form data that is not a JSON object is a bad request`() {
        mySubmittableTask()

        listOf("[]", "nope", "42").forEach { shouldThrow<IllegalArgumentException> { service.submit("t-1", it) } }
    }

    @Test
    fun `a refusal from Valtimo is reported as refused and keeps the staged files`() {
        mySubmittableTask()
        whenever(valtimo.submitTaskForm(any(), any(), any(), any())).thenThrow(
            HttpClientErrorException.create(
                HttpStatus.BAD_REQUEST,
                "Bad Request",
                HttpHeaders(),
                "Unexpected error, referenceId: r-1".toByteArray(),
                null,
            ),
        )

        shouldThrow<TaskSubmissionRefusedException> { service.submit("t-1", """{"toelichting": "x"}""") }
        verify(uploads, never()).deleteAllByTaskId(any())
    }

    @Test
    fun `errors in a successful response are a refusal too`() {
        mySubmittableTask()
        whenever(valtimo.submitTaskForm(any(), any(), any(), any())).thenReturn(listOf("schema says no"))

        shouldThrow<TaskSubmissionRefusedException> { service.submit("t-1", """{"toelichting": "x"}""") }
    }

    private fun mySubmittableTask(form: String = FORM) {
        whenever(tasks.find("t-1")).thenReturn(task(assignee = ME))
        whenever(valtimo.taskForm("t-1")).thenReturn(
            ValtimoTaskForm(
                processLinkId = "pl-1",
                properties = ValtimoTaskFormProperties(prefilledForm = JsonMapper.builder().build().readTree(form)),
            ),
        )
    }

    private fun staged(resourceId: String) = PpTaskUpload(UUID.fromString(resourceId), "t-1", ME, Instant.EPOCH)

    @Test
    fun `a section task is never submitted or given files through the task API`() {
        val sectie = ValtimoTask(id = "t-1", caseDocumentId = "case-1", assignee = ME, taskDefinitionKey = "form-risicoduiding-farma")
        whenever(tasks.find("t-1")).thenReturn(sectie)
        whenever(tasks.isSectionTask(sectie)).thenReturn(true)

        shouldThrow<SectionTaskException> { service.submit("t-1", "{}") }
        shouldThrow<SectionTaskException> {
            service.upload("t-1", MockMultipartFile("file", "a.pdf", "application/pdf", byteArrayOf(1)))
        }
        verify(valtimo, never()).taskForm(any())
        verify(valtimo, never()).signUpload(any())
    }

    @Test
    fun `no file is staged for a task that is not mine`() {
        listOf(null, "x@farmabv.nl").forEach { assignee ->
            whenever(tasks.find("t-1")).thenReturn(task(assignee = assignee))

            shouldThrow<TaskNotClaimedException> {
                service.upload(
                    "t-1",
                    MockMultipartFile("file", "a.pdf", "application/pdf", byteArrayOf(1)),
                )
            }
        }
        verify(valtimo, never()).signUpload(any())
    }

    @Test
    fun `no file is staged for a task out of reach`() {
        whenever(tasks.find("t-1")).thenThrow(TaskNotFoundException("t-1"))

        shouldThrow<TaskNotFoundException> { service.upload("t-1", MockMultipartFile("file", "a.pdf", "application/pdf", byteArrayOf(1))) }
        verify(valtimo, never()).signUpload(any())
    }

    @Test
    fun `a file type outside the allowlist is refused before anything is stored`() {
        whenever(tasks.find("t-1")).thenReturn(task(assignee = ME))

        listOf("setup.exe", "notities.txt", "README").forEach { name ->
            shouldThrow<UnsupportedAttachmentTypeException> {
                service.upload("t-1", MockMultipartFile("file", name, "application/octet-stream", byteArrayOf(1)))
            }
        }
        verify(valtimo, never()).signUpload(any())
        verify(uploads, never()).save(any())
    }

    @Test
    fun `the extension check ignores case`() {
        whenever(tasks.find("t-1")).thenReturn(task(assignee = ME))
        whenever(valtimo.signUpload("SCAN.PDF")).thenReturn(ValtimoSignedUpload(url = "http://store/put", key = "k-1"))
        whenever(valtimo.registerResource("k-1", "SCAN.PDF", 1)).thenReturn(RES)

        val value = service.upload("t-1", MockMultipartFile("file", "SCAN.PDF", "application/octet-stream", byteArrayOf(1)))

        value.data.resourceId shouldBe RES
    }

    private fun task(assignee: String?) = ValtimoTask(id = "t-1", caseDocumentId = "case-1", assignee = assignee)

    companion object {
        private const val ME = "j.jansen@farmabv.nl"
        private const val SUB = "f1b0a1c2-3d4e-4f56-8a7b-9c0d1e2f3a4b"
        private const val RES = "4dd254dc-a020-4e66-ace8-42568a46de69"
        private val FORM =
            """
            {"display": "form", "components": [
              {"type": "hidden", "key": "deadline", "input": true},
              {"type": "file", "key": "bijlagen", "input": true},
              {"type": "number", "key": "houdbaarheid", "input": true},
              {"type": "columns", "key": "cols", "input": false, "columns": [
                {"components": [{"type": "textfield", "key": "nested", "input": true}]}]},
              {"type": "textarea", "key": "toelichting", "input": true},
              {"type": "button", "key": "submit", "input": true}
            ]}
            """.trimIndent()

        private val DOTTED_FORM =
            """
            {"display": "form", "components": [
              {"type": "htmlelement", "key": "html57", "input": false},
              {"type": "textfield", "key": "pv.maatregel.titel", "input": true, "disabled": true},
              {"type": "select", "key": "pv.besluitStatusKeuze", "input": true},
              {"type": "hidden", "key": "pv.maatregel.besluitStatus", "input": true},
              {"type": "file", "key": "pv.bijlagen", "input": true},
              {"type": "button", "key": "submit", "input": true}
            ]}
            """.trimIndent()
    }
}
