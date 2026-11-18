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
import com.ritense.partnerportal.api.generated.model.CompartmentStateDto
import com.ritense.partnerportal.api.generated.model.FormCompartmentDto
import com.ritense.partnerportal.api.generated.model.FormKolomDto
import com.ritense.partnerportal.api.generated.model.FormVeldDto
import com.ritense.partnerportal.collab.DocumentRoomRegistry
import com.ritense.partnerportal.collab.DocumentUpdateStore
import com.ritense.partnerportal.collab.YFrames
import com.ritense.partnerportal.comments.CommentService
import com.ritense.partnerportal.comments.CommentSummary
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.forms.persistence.PpForm
import com.ritense.partnerportal.forms.persistence.PpFormRepository
import com.ritense.partnerportal.valtimo.ValtimoClient
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.socket.CloseStatus
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** Once a room is seeded the CRDT is the working copy; `waarden` is only its starting point. */
@Service
class FormService(
    private val rooms: PpRoomRepository,
    private val forms: PpFormRepository,
    private val updates: PpDocUpdateRepository,
    private val store: DocumentUpdateStore,
    private val sockets: DocumentRoomRegistry,
    private val access: FormAccessService,
    private val definitions: FormDefinitionLoader,
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
    private val mapper: ObjectMapper,
    private val comments: CommentService,
) {
    @Transactional
    fun form(caseId: String): CaseFormDto = formOf(resolve(caseId))

    /** Valtimo first, our flag second: a refusal must leave an unready section, not an unwritten ready one. */
    @Transactional
    fun markReady(
        caseId: String,
        sectionKey: String,
        waarden: String,
        baseline: String,
    ): FormCompartmentDto {
        val (form, compartment, room) = writableCompartment(caseId, sectionKey)
        if (room.readyOn != null) return toDto(form, compartment, FormAccess.WRITE, room, room.readyOn, room.readyBy)

        val now = Instant.now()
        valtimo.modifyDocument(caseId, FormContent.partialContent(compartment, mapper.readTree(waarden), mapper))
        rooms.setReady(room.id, readyOn = now, readyBy = form.username, updatedBy = form.username, updatedOn = now)
        compact(room.id, baseline)
        notify(room.id)

        return toDto(form, compartment, FormAccess.WRITE, room, now, form.username)
    }

    @Transactional
    fun withdrawReady(
        caseId: String,
        sectionKey: String,
    ): FormCompartmentDto {
        val (form, compartment, room) = writableCompartment(caseId, sectionKey)
        if (room.readyOn != null) {
            rooms.setReady(room.id, readyOn = null, readyBy = null, updatedBy = form.username, updatedOn = Instant.now())
            notify(room.id)
        }

        return toDto(form, compartment, FormAccess.WRITE, room, readyOn = null, readyBy = null)
    }

    /** The conditional UPDATE is what makes this run once: Valtimo 500s on a second task completion. */
    @Transactional
    fun finalise(
        caseId: String,
        states: List<CompartmentStateDto>,
    ): CaseFormDto {
        val form = resolve(caseId)
        if (!access.mayFinalise(form.roles)) throw AccessDeniedException("$caseId may not be finalised by the current user")
        if (form.context.finalisedOn != null) throw FormFinalisationException.AlreadyFinalised(caseId)

        val open =
            form.definition.compartments
                .filter { it.sectie != null && it.sectie in form.context.sections }
                .filter { roomFor(form.caseUuid, it.key).readyOn == null }
                .map { it.key }
        if (open.isNotEmpty()) throw FormFinalisationException.NotReady(caseId, open)

        val posted = states.associateBy { it.key }
        val writable =
            form.definition.compartments.filter {
                it.key in posted && access.accessFor(it, form.context, form.username, form.roles) == FormAccess.WRITE
            }
        writeRemaining(form, writable, posted)

        valtimo
            .openTasks()
            .filter { it.caseDocumentId == caseId && it.taskDefinitionKey.orEmpty().startsWith(props.tasks.sectionTaskPrefix) }
            .forEach { valtimo.completeTask(it.id) }

        val now = Instant.now()
        formRow(form.caseUuid, form.username, now)
        if (forms.finalise(form.caseUuid, form.username, now) == 0) throw FormFinalisationException.AlreadyFinalised(caseId)

        closeRooms(form.caseUuid, writable.associate { it.key to posted.getValue(it.key).baseline })
        return formOf(resolve(caseId))
    }

    private fun writeRemaining(
        form: ResolvedForm,
        writable: List<FormCompartment>,
        posted: Map<String, CompartmentStateDto>,
    ) {
        val content = mapper.createObjectNode()
        writable.forEach { FormContent.addTo(content, it, mapper.readTree(posted.getValue(it.key).waarden), mapper) }
        if (!content.isEmpty) valtimo.modifyDocument(form.caseId, content)
    }

    /**
     * Only a writer's baseline replaces a log, as on the relay; every section room was already
     * compacted by the gereedmelding finalisation insists on. A socket keeps the access level it
     * was admitted with, so closing it is what makes the form read-only without a reload.
     */
    private fun closeRooms(
        caseId: UUID,
        baselines: Map<String, String>,
    ) {
        rooms.findAllByCaseIdAndKind(caseId, PpRoom.KIND_COMPARTMENT).forEach { room ->
            room.compartmentKey?.let { key -> baselines[key]?.let { compact(room.id, it) } }
            notify(room.id)
            sockets.closeAll(room.id, CloseStatus.NORMAL)
        }
    }

    /** An unusable baseline is skipped, not thrown: a written and locked form must not come apart over it. */
    private fun compact(
        roomId: UUID,
        baseline: String,
    ) {
        val bytes = runCatching { Base64.getDecoder().decode(baseline) }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            logger.warn { "No usable compaction baseline for room $roomId; leaving its log alone" }
            return
        }
        store.compact(roomId, bytes)
    }

    private fun formRow(
        caseId: UUID,
        username: String,
        now: Instant,
    ): PpForm =
        forms.findById(caseId).orElse(null)
            ?: try {
                forms.saveAndFlush(PpForm(caseId = caseId, createdBy = username, createdOn = now))
            } catch (conflict: DataIntegrityViolationException) {
                logger.debug(conflict) { "Lost the create race for the form on $caseId" }
                forms.findById(caseId).orElseThrow { conflict }
            }

    private fun formOf(form: ResolvedForm): CaseFormDto =
        CaseFormDto(
            compartments =
                form.definition.compartments.mapNotNull { compartment ->
                    val granted = access.accessFor(compartment, form.context, form.username, form.roles) ?: return@mapNotNull null
                    val room = roomFor(form.caseUuid, compartment.key)
                    toDto(form, compartment, granted, room, room.readyOn, room.readyBy)
                },
            finalisedOn = form.context.finalisedOn?.toString(),
            finalisedDoor = form.context.finalisedBy?.let { props.participants[it]?.name ?: it },
            mayFinalise = access.mayFinalise(form.roles) && form.context.finalisedOn == null,
        )

    private fun resolve(caseId: String): ResolvedForm {
        val case = access.requireVisible(caseId)
        val definition = definitions.forCaseDefinition(props.case.definitionKey)
        val values = valtimo.formValues(caseId)

        return ResolvedForm(
            caseId = caseId,
            caseUuid = caseUuid(caseId),
            definition = definition,
            values = values,
            context = access.contextOf(case, definition, values),
            username = CurrentUser.username(),
            roles = CurrentUser.realmRoles(),
        )
    }

    private fun writableCompartment(
        caseId: String,
        sectionKey: String,
    ): Triple<ResolvedForm, FormCompartment, PpRoom> {
        val form = resolve(caseId)
        val compartment = form.definition.compartment(sectionKey) ?: throw CaseNotFoundException(caseId)
        val granted = access.accessFor(compartment, form.context, form.username, form.roles)
        if (granted != FormAccess.WRITE) {
            throw AccessDeniedException("$sectionKey is not writable by the current user")
        }

        return Triple(form, compartment, roomFor(form.caseUuid, compartment.key))
    }

    private fun notify(roomId: UUID) = sockets.broadcast(roomId, YFrames.commentsChangedFrame())

    private fun toDto(
        form: ResolvedForm,
        compartment: FormCompartment,
        granted: FormAccess,
        room: PpRoom,
        readyOn: Instant?,
        readyBy: String?,
    ): FormCompartmentDto {
        val visible = granted != FormAccess.NONE
        // A compartment this reader is not in has no thread as far as they are concerned, and a
        // count is itself information about it.
        val summary = if (visible) comments.summaryOf(room.id) else CommentSummary.NONE
        return FormCompartmentDto(
            key = compartment.key,
            titel = compartment.titel,
            roomId = room.id.toString(),
            access = granted.wire,
            eigenaar = eigenaarOf(compartment, form.context),
            // `seeded_on` is set before the values reach the log and stays set if the send fails.
            seeded = visible && room.seededOn != null && updates.hasUpdates(room.id),
            velden = if (visible) compartment.velden.map { it.toDto() } else emptyList(),
            waarden = if (visible) waardenOf(form.caseId, compartment, form.values) else EMPTY_WAARDEN,
            readyOn = readyOn?.toString(),
            readyDoor = readyBy?.let { props.participants[it]?.name ?: it },
            opmerkingen = summary.total.toLong(),
            ongelezen = summary.unread.toLong(),
        )
    }

    private fun FormVeld.toDto() =
        FormVeldDto(
            key = key,
            label = label,
            veldType = type,
            pointer = pointer,
            kolommen = kolommen.map { FormKolomDto(key = it.key, label = it.label, kolomType = it.type) },
        )

    private fun eigenaarOf(
        compartment: FormCompartment,
        context: FormContext,
    ): String? {
        val behandelaar = context.behandelaars[compartment.sectie] ?: return null
        return props.participants[behandelaar]?.organisation ?: behandelaar
    }

    /** `uq_pp_room_case_compartment` settles the race: two ids for one compartment would be two CRDT logs. */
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

    private data class ResolvedForm(
        val caseId: String,
        val caseUuid: UUID,
        val definition: FormDefinition,
        val values: JsonNode,
        val context: FormContext,
        val username: String,
        val roles: Set<String>,
    )

    private companion object {
        private const val EMPTY_WAARDEN = "{}"

        private val logger = KotlinLogging.logger {}
    }
}
