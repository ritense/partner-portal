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

import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
import com.ritense.partnerportal.valtimo.ValtimoTeamRef
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

data class FormTab(
    val key: String,
    val title: String,
    val definition: FormDefinition,
    val values: Map<String, ObjectNode>,
    /** Sectie -> who holds its task. Only these sections are active. */
    val sections: Map<String, SectionHolder>,
    val taskIds: List<String>,
)

/** Who holds a section's task. [offeredToMe] is relative to the caller `resolve()` ran for. */
data class SectionHolder(
    val assignee: String?,
    val team: ValtimoTeamRef?,
    val offeredToMe: Boolean,
)

/**
 * A case's form tabs, derived from its open form tasks. Valtimo lets anyone on the case read any
 * of its task forms, so who sees a tab is decided here: the coördinator always, a partner only
 * while one of its tasks names them or is offered to a team of theirs. Case visibility is the
 * caller's gate.
 */
@Service
class FormTabService(
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
) {
    fun tabs(
        caseId: String,
        username: String,
        roles: Set<String>,
    ): List<FormTab> = resolve(caseId, username, roles, Calls.User(valtimo))

    fun tab(
        caseId: String,
        tabKey: String,
        username: String,
        roles: Set<String>,
    ): FormTab? = resolve(caseId, username, roles, Calls.User(valtimo), only = tabKey).firstOrNull()

    fun tabAs(
        caseId: String,
        tabKey: String,
        username: String,
        roles: Set<String>,
        accessToken: String,
    ): FormTab? = resolve(caseId, username, roles, Calls.Background(valtimo, accessToken), only = tabKey).firstOrNull()

    private fun resolve(
        caseId: String,
        username: String,
        roles: Set<String>,
        calls: Calls,
        only: String? = null,
    ): List<FormTab> {
        val byTab =
            calls
                .tasks(ALL)
                .filter { it.caseDocumentId == caseId }
                .mapNotNull { task -> FormTaskKey.parse(task.taskDefinitionKey, props.tasks.formTaskPrefix)?.let { task to it } }
                .filter { (_, key) -> only == null || key.tab == only }
                .groupBy({ it.second.tab }, { it })
        if (byTab.isEmpty()) return emptyList()

        val coordinator = props.case.coordinatorRole in roles
        val offered by lazy { calls.tasks(props.valtimo.taskFilter).map { it.id }.toSet() }

        // No team means nothing to be offered to, so the second Valtimo call stays skippable.
        fun holderOf(task: ValtimoTask) =
            SectionHolder(
                assignee = task.assignee,
                team = task.assignedTeam,
                offeredToMe = task.assignee == null && task.assignedTeam != null && task.id in offered,
            )

        return byTab.toSortedMap().mapNotNull { (tab, tasks) ->
            val held = tasks.map { it.first }.filter { it.assignee == username || holderOf(it).offeredToMe }
            val source = held.firstOrNull() ?: tasks.first().first.takeIf { coordinator }
            if (source == null) {
                // The one line that says *why* a tab is missing, which is otherwise a 404 with no
                // story: either this caller holds none of its tasks or they are not the coördinator.
                logger.debug {
                    "Form tab $tab on case $caseId is not $username's: ${tasks.size} task(s), none held, coördinator=$coordinator"
                }
                return@mapNotNull null
            }
            val form = calls.form(source.id) ?: error("Form task ${source.id} on case $caseId has no linked form")
            val definition = FormIoDefinitionMapper.toDefinition(props.case.definitionKey, form)
            FormTab(
                key = tab,
                title = FormIoDefinitionMapper.tabTitle(form),
                definition = definition,
                values = FormIoDefinitionMapper.values(definition, form),
                sections = tasks.associate { (task, key) -> key.sectie to holderOf(task) },
                taskIds = tasks.map { it.first.id },
            )
        }
    }

    private sealed interface Calls {
        fun tasks(filter: String): List<ValtimoTask>

        fun form(taskId: String): JsonNode?

        class User(
            private val valtimo: ValtimoClient,
        ) : Calls {
            override fun tasks(filter: String) = valtimo.tasks(filter)

            override fun form(taskId: String) = valtimo.taskForm(taskId)?.properties?.prefilledForm
        }

        class Background(
            private val valtimo: ValtimoClient,
            private val token: String,
        ) : Calls {
            override fun tasks(filter: String) = valtimo.tasksAs(filter, token)

            override fun form(taskId: String) = valtimo.taskFormAs(taskId, token)?.properties?.prefilledForm
        }
    }

    private companion object {
        const val ALL = "ALL"

        private val logger = KotlinLogging.logger {}
    }
}
