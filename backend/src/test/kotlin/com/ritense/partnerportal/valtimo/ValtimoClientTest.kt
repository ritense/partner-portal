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

package com.ritense.partnerportal.valtimo

import com.ritense.partnerportal.cases.testProperties
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.spy
import org.mockito.kotlin.whenever

class ValtimoClientTest {
    private val client = spy(ValtimoClient(mock(), mock(), mock(), testProperties()))

    @Test
    fun `the coordinator's open tasks are the union of the filters, with only the role-offered ones from OPEN`() {
        filters()

        client.myOpenTasks(setOf("ROLE_ZIN_COORDINATOR")).map { it.id } shouldContainExactly
            listOf("t-team", "t-claimed", "t-role", "t-personal")
    }

    // OPEN lists every unassigned task a partner may see, the coordinator's and other teams' included.
    @Test
    fun `a partner's open tasks leave OPEN out`() {
        filters()

        client.myOpenTasks(setOf("ROLE_EXTERNAL_PARTNER")).map { it.id } shouldContainExactly
            listOf("t-team", "t-claimed", "t-personal")
    }

    private fun filters() {
        doReturn(listOf(task("t-team"), task("t-claimed"))).whenever(client).tasks("TEAM")
        doReturn(listOf(task("t-role"), task("t-other-team", ValtimoTeamRef(key = "fms", title = "Fms"))))
            .whenever(client)
            .tasks("OPEN")
        doReturn(listOf(task("t-claimed"), task("t-personal"))).whenever(client).tasks("MINE")
    }

    private fun task(
        id: String,
        team: ValtimoTeamRef? = null,
    ) = ValtimoTask(id = id, caseDocumentId = "case-1", assignedTeam = team)
}
