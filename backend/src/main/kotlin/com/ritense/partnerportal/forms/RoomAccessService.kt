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
import com.ritense.partnerportal.documents.DocumentSessionService
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class RoomAccessService(
    private val rooms: PpRoomRepository,
    private val sessions: DocumentSessionService,
    private val tabs: FormTabService,
    private val access: FormAccessService,
) {
    /** Never throws: a WebSocket upgrade has no exception handler behind it, so refusal is a level. */
    @Transactional(readOnly = true)
    fun forRoom(roomId: UUID): FormAccess {
        val room = rooms.findById(roomId).orElse(null) ?: return FormAccess.NONE
        val compartmentKey = room.compartmentKey ?: return if (sessions.mayEdit(roomId)) FormAccess.WRITE else FormAccess.NONE

        return runCatching {
            val case = access.requireVisible(room.caseId.toString())
            val username = CurrentUser.username()
            val roles = CurrentUser.realmRoles()
            forCompartment(case, compartmentKey, username, roles, room.formKey?.let { tabs.tab(case.id, it, username, roles) })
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
        val tab = room.formKey?.let { tabs.tabAs(case.id, it, username, roles, accessToken) }
        return forCompartment(case, compartmentKey, username, roles, tab)
    }

    private fun forCompartment(
        case: ValtimoCaseRow,
        compartmentKey: String,
        username: String,
        roles: Set<String>,
        tab: FormTab?,
    ): FormAccess {
        if (tab == null) return FormAccess.NONE
        val compartment = tab.definition.compartment(compartmentKey) ?: return FormAccess.NONE
        return access.accessFor(compartment, access.contextOf(case, tab.key, tab.sections), username, roles) ?: FormAccess.NONE
    }

    private companion object {
        private val logger = KotlinLogging.logger {}
    }
}
