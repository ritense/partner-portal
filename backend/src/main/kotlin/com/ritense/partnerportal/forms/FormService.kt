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

import com.ritense.partnerportal.api.generated.model.CaseFormDto
import com.ritense.partnerportal.api.generated.model.FormCompartmentDto
import com.ritense.partnerportal.api.generated.model.FormKolomDto
import com.ritense.partnerportal.api.generated.model.FormVeldDto
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.valtimo.ValtimoClient
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.UUID

/**
 * The Risicoduiding tab's one call. `waarden` is only a starting point: once a room is seeded the
 * CRDT is the working copy and this projection is no longer what anyone is typing into.
 */
@Service
class FormService(
    private val rooms: PpRoomRepository,
    private val updates: PpDocUpdateRepository,
    private val access: FormAccessService,
    private val definitions: FormDefinitionLoader,
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
    private val mapper: ObjectMapper,
) {
    @Transactional
    fun form(caseId: String): CaseFormDto {
        val case = access.requireVisible(caseId)
        val definition = definitions.forCaseDefinition(props.case.definitionKey)
        val values = valtimo.formValues(caseId)
        val context = access.contextOf(case, definition, values)
        val username = CurrentUser.username()
        val caseUuid = caseUuid(caseId)

        return CaseFormDto(
            compartments =
                definition.compartments.mapNotNull { compartment ->
                    val granted = access.accessFor(compartment, context, username) ?: return@mapNotNull null
                    val room = roomFor(caseUuid, compartment.key)
                    // A compartment this user is not in gives up its shape as well as its values:
                    // the room id survives only because the handshake, not the response, is what
                    // keeps them out of it.
                    val visible = granted != FormAccess.NONE
                    FormCompartmentDto(
                        key = compartment.key,
                        titel = compartment.titel,
                        roomId = room.id.toString(),
                        access = granted.wire,
                        eigenaar = eigenaarOf(compartment, context),
                        // A claim is not a delivery: `seeded_on` is set before the values reach
                        // the log and stays set if the send fails, so the log is the evidence.
                        seeded = visible && room.seededOn != null && updates.hasUpdates(room.id),
                        velden = if (visible) compartment.velden.map { it.toDto() } else emptyList(),
                        waarden = if (visible) waardenOf(caseId, compartment, values) else EMPTY_WAARDEN,
                    )
                },
        )
    }

    private fun FormVeld.toDto() =
        FormVeldDto(
            key = key,
            label = label,
            veldType = type,
            pointer = pointer,
            kolommen = kolommen.map { FormKolomDto(key = it.key, label = it.label) },
        )

    /** The organisation behind the section's `behandelaar`, so a locked card can name its owner. */
    private fun eigenaarOf(
        compartment: FormCompartment,
        context: FormContext,
    ): String? {
        val behandelaar = context.behandelaars[compartment.sectie] ?: return null
        return props.participants[behandelaar]?.organisation ?: behandelaar
    }

    /**
     * Get-or-create, with `uq_pp_room_case_compartment` settling the race rather than a
     * read-then-write. Two room ids for one compartment would be two CRDT logs: two people typing
     * into the same section and never seeing each other.
     */
    private fun roomFor(
        caseId: UUID,
        compartmentKey: String,
    ): PpRoom {
        rooms.findByCaseIdAndCompartmentKey(caseId, compartmentKey)?.let { return it }

        return try {
            rooms.saveAndFlush(
                PpRoom(
                    id = UUID.randomUUID(),
                    caseId = caseId,
                    kind = PpRoom.KIND_COMPARTMENT,
                    compartmentKey = compartmentKey,
                    createdBy = CurrentUser.username(),
                    createdOn = Instant.now(),
                ),
            )
        } catch (conflict: DataIntegrityViolationException) {
            logger.debug(conflict) { "Lost the create race for compartment $compartmentKey on $caseId" }
            rooms.findByCaseIdAndCompartmentKey(caseId, compartmentKey) ?: throw conflict
        }
    }

    /**
     * One compartment's slice of the widget's flat answer, re-keyed from [columnKey] back to the
     * plain field key the browser's `Y.Map` uses.
     *
     * A scalar with no value is `""` rather than absent or null: the browser writes every key into
     * the map on seeding, and null is not a value the draft-07 schema would take back. A `rijen`
     * field costs a second call, so it is made only for a compartment this user is actually in.
     */
    private fun waardenOf(
        caseId: String,
        compartment: FormCompartment,
        values: JsonNode,
    ): String {
        val waarden = mapper.createObjectNode()
        compartment.velden.forEach { veld ->
            if (veld.rijen) {
                waarden.set(veld.key, valtimo.formRows(caseId, rowsWidgetKey(compartment, veld)))
            } else {
                val value = values.path(columnKey(compartment, veld))
                waarden.put(veld.key, if (value.isValueNode && !value.isNull) value.asString() else "")
            }
        }
        return waarden.toString()
    }

    private fun caseUuid(caseId: String): UUID =
        runCatching { UUID.fromString(caseId) }
            .getOrElse { throw AccessDeniedException("Case $caseId is not a known case") }

    private companion object {
        private const val EMPTY_WAARDEN = "{}"

        private val logger = KotlinLogging.logger {}
    }
}
