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
import com.ritense.partnerportal.api.generated.model.FormOptieDto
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
import com.ritense.partnerportal.forms.persistence.PpFormId
import com.ritense.partnerportal.forms.persistence.PpFormRepository
import com.ritense.partnerportal.tasks.ALL_TASKS
import com.ritense.partnerportal.valtimo.ValtimoClient
import com.ritense.partnerportal.valtimo.ValtimoTask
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

/** Once a room is seeded the CRDT is the working copy; the widget's values are only its starting point. */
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
    fun form(
        caseId: String,
        formKey: String,
    ): CaseFormDto = formOf(resolve(caseId, formKey))

    /** Valtimo first, our flag second: a refusal must leave an unready section, not an unwritten ready one. */
    @Transactional
    fun markReady(
        caseId: String,
        formKey: String,
        sectionKey: String,
        waarden: String,
        baseline: String,
    ): FormCompartmentDto {
        val (form, compartment, room) = writableCompartment(caseId, formKey, sectionKey)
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
        formKey: String,
        sectionKey: String,
    ): FormCompartmentDto {
        val (form, compartment, room) = writableCompartment(caseId, formKey, sectionKey)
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
        formKey: String,
        states: List<CompartmentStateDto>,
    ): CaseFormDto {
        val form = resolve(caseId, formKey)
        if (!access.isCoordinator(form.roles)) throw AccessDeniedException("$caseId may not be finalised by the current user")
        if (form.context.finalisedOn != null) throw FormFinalisationException.AlreadyFinalised(caseId)
        val instance = form.instance ?: throw FormFinalisationException.Closed(caseId, formKey)
        if (form.context.closed) throw FormFinalisationException.Closed(caseId, formKey)

        val open =
            form.definition.compartments
                .filter { it.sectie != null && it.sectie in form.context.sections }
                .filter { roomFor(form, it).readyOn == null }
                .map { it.key }
        if (open.isNotEmpty()) throw FormFinalisationException.NotReady(caseId, open)

        val posted = states.associateBy { it.key }
        val writable =
            form.definition.compartments.filter {
                it.key in posted && access.accessFor(it, form.context, form.username, form.roles) == FormAccess.WRITE
            }
        writeRemaining(form, writable, posted)

        form.openTasks
            .filter { it.caseDocumentId == caseId && it.taskDefinitionKey == form.definition.taskKey }
            .forEach { valtimo.completeTask(it.id) }

        val now = Instant.now()
        formRow(PpFormId(form.caseUuid, form.definition.key, instance), form.username, now)
        if (forms.finalise(form.caseUuid, form.definition.key, instance, form.username, now) == 0) {
            throw FormFinalisationException.AlreadyFinalised(caseId)
        }

        closeRooms(form, instance, writable.associate { it.key to posted.getValue(it.key).baseline })
        return formOf(resolve(caseId, formKey))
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
     * was admitted with, so closing it is what makes the form read-only without a reload. Only
     * this form's rooms of this instance: another form on the case, or another round, stays open.
     */
    private fun closeRooms(
        form: ResolvedForm,
        instance: String,
        baselines: Map<String, String>,
    ) {
        rooms.findAllByCaseIdAndKind(form.caseUuid, PpRoom.KIND_COMPARTMENT).forEach { room ->
            val key = room.compartmentKey?.let { FormRoomKey.parse(it) } ?: return@forEach
            if (key.formKey != form.definition.key || key.instance != instance) return@forEach
            baselines[key.compartmentKey]?.let { compact(room.id, it) }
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
        id: PpFormId,
        username: String,
        now: Instant,
    ): PpForm =
        forms.findById(id).orElse(null)
            ?: try {
                forms.saveAndFlush(
                    PpForm(caseId = id.caseId, formKey = id.formKey, instance = id.instance, createdBy = username, createdOn = now),
                )
            } catch (conflict: DataIntegrityViolationException) {
                logger.debug(conflict) { "Lost the create race for form $id" }
                forms.findById(id).orElseThrow { conflict }
            }

    /** No running instance is an empty form, not an error: the browser says no round is running. */
    private fun formOf(form: ResolvedForm): CaseFormDto =
        CaseFormDto(
            key = form.definition.key,
            titel = form.definition.titel,
            instance = form.instance,
            compartments =
                if (form.instance == null) {
                    emptyList()
                } else {
                    form.definition.compartments.mapNotNull { compartment ->
                        val granted = access.accessFor(compartment, form.context, form.username, form.roles) ?: return@mapNotNull null
                        val room = roomFor(form, compartment)
                        toDto(form, compartment, granted, room, room.readyOn, room.readyBy)
                    }
                },
            finalisedOn = form.context.finalisedOn?.toString(),
            finalisedDoor = form.context.finalisedBy?.let { props.participants[it]?.name ?: it },
            closed = form.context.closed,
            mayFinalise = form.instance != null && access.mayFinalise(form.roles, form.context),
        )

    /** The case first: a stranger learns nothing, not even which forms the case definition has. */
    private fun resolve(
        caseId: String,
        formKey: String,
    ): ResolvedForm {
        val case = access.requireVisible(caseId)
        val definition = definitions.form(props.case.definitionKey, formKey) ?: throw CaseNotFoundException(caseId)
        val values = valtimo.formValues(caseId, definition.widget.tab, definition.widget.widget)
        val instance = access.instanceOf(definition, values)
        val openTasks = valtimo.tasks(ALL_TASKS)
        val context = access.contextOf(case, definition, values, instance.orEmpty(), openTasks)

        return ResolvedForm(
            caseId = caseId,
            caseUuid = caseUuid(caseId),
            definition = definition,
            values = values,
            instance = instance,
            context = if (instance == null) context.copy(closed = true) else context,
            openTasks = openTasks,
            username = CurrentUser.username(),
            roles = CurrentUser.realmRoles(),
        )
    }

    private fun writableCompartment(
        caseId: String,
        formKey: String,
        sectionKey: String,
    ): Triple<ResolvedForm, FormCompartment, PpRoom> {
        val form = resolve(caseId, formKey)
        val compartment = form.definition.compartment(sectionKey) ?: throw CaseNotFoundException(caseId)
        if (form.instance == null) throw CaseNotFoundException(caseId)
        val granted = access.accessFor(compartment, form.context, form.username, form.roles)
        if (granted != FormAccess.WRITE) {
            throw AccessDeniedException("$sectionKey is not writable by the current user")
        }

        return Triple(form, compartment, roomFor(form, compartment))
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
        // A section waiting its turn shows its owner no more than a locked one: not yet theirs.
        val visible = granted == FormAccess.WRITE || granted == FormAccess.READ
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
            waarden = if (visible) waardenOf(form, compartment) else EMPTY_WAARDEN,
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
            opties = opties.map { FormOptieDto(waarde = it.waarde, label = it.label) },
        )

    private fun eigenaarOf(
        compartment: FormCompartment,
        context: FormContext,
    ): String? {
        val behandelaar = context.behandelaars[compartment.sectie] ?: return null
        return props.participants[behandelaar]?.organisation ?: behandelaar
    }

    private fun roomFor(
        form: ResolvedForm,
        compartment: FormCompartment,
    ): PpRoom = roomFor(form.caseUuid, FormRoomKey(form.definition.key, form.instance.orEmpty(), compartment.key).stored)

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
        form: ResolvedForm,
        compartment: FormCompartment,
    ): String {
        val waarden = mapper.createObjectNode()
        compartment.velden.forEach { veld ->
            if (veld.rijen) {
                waarden.set(veld.key, valtimo.formRows(form.caseId, form.definition.widget.tab, rowsWidgetKey(compartment, veld)))
            } else {
                val value = form.values.path(columnKey(compartment, veld))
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
        val instance: String?,
        val context: FormContext,
        val openTasks: List<ValtimoTask>,
        val username: String,
        val roles: Set<String>,
    )

    private companion object {
        private const val EMPTY_WAARDEN = "{}"

        private val logger = KotlinLogging.logger {}
    }
}
