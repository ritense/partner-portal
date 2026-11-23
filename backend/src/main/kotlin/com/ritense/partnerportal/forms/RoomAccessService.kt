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

import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.documents.DocumentSessionService
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.tasks.ALL_TASKS
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.util.UUID

@Service
class RoomAccessService(
    private val rooms: PpRoomRepository,
    private val sessions: DocumentSessionService,
    private val definitions: FormDefinitionLoader,
    private val access: FormAccessService,
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
) {
    /** Never throws: a WebSocket upgrade has no exception handler behind it, so refusal is a level. */
    @Transactional(readOnly = true)
    fun forRoom(roomId: UUID): FormAccess {
        val room = rooms.findById(roomId).orElse(null) ?: return FormAccess.NONE
        val compartmentKey = room.compartmentKey ?: return if (sessions.mayEdit(roomId)) FormAccess.WRITE else FormAccess.NONE

        return runCatching {
            val case = access.requireVisible(room.caseId.toString())
            forCompartment(
                case,
                compartmentKey,
                CurrentUser.username(),
                CurrentUser.realmRoles(),
                values = { valtimo.formValues(case.id, it.tab, it.widget) },
                openTasks = { valtimo.tasks(ALL_TASKS) },
            )
        }.onFailure { logger.info { "Refusing a socket on compartment $compartmentKey of room $roomId: ${it.message}" } }
            .getOrDefault(FormAccess.NONE)
    }

    /** The caller has already proven the case visible, so only the compartment is re-resolved. */
    fun recheck(
        room: PpRoom,
        case: ValtimoCaseRow,
        username: String,
        roles: Set<String>,
        accessToken: String,
    ): FormAccess {
        val compartmentKey = room.compartmentKey ?: return FormAccess.WRITE
        return forCompartment(
            case,
            compartmentKey,
            username,
            roles,
            values = { valtimo.formValuesAs(case.id, it.tab, it.widget, accessToken) },
            openTasks = { valtimo.tasksAs(ALL_TASKS, accessToken) },
        )
    }

    /**
     * A room belongs to one instance of one form. Once that instance is no longer the running one,
     * the room is history, and nobody is let into it any more. Waiting for one's turn is no access
     * as far as a socket is concerned: the owner has nothing to see yet.
     */
    private fun forCompartment(
        case: ValtimoCaseRow,
        compartmentKey: String,
        username: String,
        roles: Set<String>,
        values: (FormWidget) -> JsonNode,
        openTasks: () -> List<ValtimoTask>,
    ): FormAccess {
        val key = FormRoomKey.parse(compartmentKey)
        val definition = definitions.form(props.case.definitionKey, key.formKey) ?: return FormAccess.NONE
        val compartment = definition.compartment(key.compartmentKey) ?: return FormAccess.NONE
        val widgetValues = values(definition.widget)
        if (access.instanceOf(definition, widgetValues) != key.instance) return FormAccess.NONE

        val context = access.contextOf(case, definition, widgetValues, key.instance, openTasks())
        return when (val granted = access.accessFor(compartment, context, username, roles)) {
            FormAccess.WRITE, FormAccess.READ -> granted
            else -> FormAccess.NONE
        }
    }

    private companion object {
        private val logger = KotlinLogging.logger {}
    }
}
