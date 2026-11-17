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
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import com.ritense.partnerportal.valtimo.ValtimoClient
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.util.UUID

/**
 * What the relay is allowed to do for one socket. The room id is all a socket carries, so this is
 * where a room id becomes an access level — `WRITE` and `READ` both join, `NONE` is never let in,
 * and the relay itself never learns why.
 *
 * A document room keeps the single question it always had, because a file has no compartments.
 */
@Service
class RoomAccessService(
    private val rooms: PpRoomRepository,
    private val sessions: DocumentSessionService,
    private val definitions: FormDefinitionLoader,
    private val access: FormAccessService,
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
) {
    /**
     * The handshake's question, answered without throwing: a WebSocket upgrade has no exception
     * handler behind it, so a refusal has to be a level rather than a 500 the browser cannot read.
     */
    @Transactional(readOnly = true)
    fun forRoom(roomId: UUID): FormAccess {
        val room = rooms.findById(roomId).orElse(null) ?: return FormAccess.NONE
        val compartmentKey = room.compartmentKey ?: return if (sessions.mayEdit(roomId)) FormAccess.WRITE else FormAccess.NONE

        return runCatching {
            val case = access.requireVisible(room.caseId.toString())
            forCompartment(case, compartmentKey, CurrentUser.username(), CurrentUser.realmRoles(), valtimo.formValues(case.id))
        }.onFailure { logger.info { "Refusing a socket on compartment $compartmentKey of room $roomId: ${it.message}" } }
            .getOrDefault(FormAccess.NONE)
    }

    /**
     * The same question on the re-authorization sweep, where the credential is supplied rather
     * than ambient. The case has already been proven visible by the caller, which is why only the
     * compartment is re-resolved here.
     */
    fun recheck(
        room: PpRoom,
        case: ValtimoCaseRow,
        username: String,
        roles: Set<String>,
        accessToken: String,
    ): FormAccess {
        val compartmentKey = room.compartmentKey ?: return FormAccess.WRITE
        return forCompartment(case, compartmentKey, username, roles, valtimo.formValuesAs(case.id, accessToken))
    }

    private fun forCompartment(
        case: ValtimoCaseRow,
        compartmentKey: String,
        username: String,
        roles: Set<String>,
        values: JsonNode,
    ): FormAccess {
        val definition = definitions.forCaseDefinition(props.case.definitionKey)
        val compartment = definition.compartment(compartmentKey) ?: return FormAccess.NONE
        return access.accessFor(compartment, access.contextOf(case, definition, values), username, roles) ?: FormAccess.NONE
    }

    private companion object {
        private val logger = KotlinLogging.logger {}
    }
}
