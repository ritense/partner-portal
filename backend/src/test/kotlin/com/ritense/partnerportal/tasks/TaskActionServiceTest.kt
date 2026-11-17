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
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.StandardClaimNames
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser

class TaskActionServiceTest {
    private val valtimo: ValtimoClient = mock()
    private val tasks: TaskDetailService = mock()
    private val service = TaskActionService(valtimo, tasks)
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

    private fun task(assignee: String?) = ValtimoTask(id = "t-1", caseDocumentId = "case-1", assignee = assignee)

    companion object {
        private const val ME = "j.jansen@farmabv.nl"
        private const val SUB = "f1b0a1c2-3d4e-4f56-8a7b-9c0d1e2f3a4b"
    }
}
