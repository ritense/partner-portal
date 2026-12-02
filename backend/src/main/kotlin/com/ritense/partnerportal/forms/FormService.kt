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
import com.ritense.partnerportal.config.nameOf
import com.ritense.partnerportal.config.organisationOf
import com.ritense.partnerportal.documents.DocumentUploadService
import com.ritense.partnerportal.documents.displayName
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.forms.persistence.PpForm
import com.ritense.partnerportal.forms.persistence.PpFormId
import com.ritense.partnerportal.forms.persistence.PpFormRepository
import com.ritense.partnerportal.tasks.UnsupportedAttachmentTypeException
import com.ritense.partnerportal.valtimo.ValtimoClient
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.MediaType
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.socket.CloseStatus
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
    private val tabs: FormTabService,
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
    private val mapper: ObjectMapper,
    private val comments: CommentService,
    private val uploads: DocumentUploadService,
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
        valtimo.modifyDocument(
            caseId,
            FormContent.partialContent(compartment, mapper.readTree(waarden), mapper, filesOnCase(caseId, listOf(compartment))),
        )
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
        if (!access.mayFinalise(form.roles)) throw AccessDeniedException("$caseId may not be finalised by the current user")
        if (form.context.finalisedOn != null) throw FormFinalisationException.AlreadyFinalised(caseId)

        val open =
            form.tab.definition.compartments
                .filter { it.sectie != null && it.sectie in form.context.sections }
                .filter { roomFor(form, it.key).readyOn == null }
                .map { it.key }
        if (open.isNotEmpty()) throw FormFinalisationException.NotReady(caseId, open)

        val posted = states.associateBy { it.key }
        val writable =
            form.tab.definition.compartments.filter {
                it.key in posted && access.accessFor(it, form.context, form.username, form.roles) == FormAccess.WRITE
            }
        writeRemaining(form, writable, posted)

        form.tab.taskIds.forEach { valtimo.completeTask(it) }

        val now = Instant.now()
        formRow(form, now)
        if (forms.finalise(form.caseUuid, form.tab.key, form.username, now) == 0) {
            throw FormFinalisationException.AlreadyFinalised(caseId)
        }

        closeRooms(form, writable.associate { it.key to posted.getValue(it.key).baseline })
        // Its tasks are completed, so the tab is gone for everyone; there is nothing left to resolve.
        return formOf(form.copy(context = form.context.copy(finalisedOn = now, finalisedBy = form.username)))
    }

    private fun writeRemaining(
        form: ResolvedForm,
        writable: List<FormCompartment>,
        posted: Map<String, CompartmentStateDto>,
    ) {
        val content = mapper.createObjectNode()
        val onCase = filesOnCase(form.caseId, writable)
        writable.forEach { FormContent.addTo(content, it, mapper.readTree(posted.getValue(it.key).waarden), mapper, onCase) }
        if (!content.isEmpty) valtimo.modifyDocument(form.caseId, content)
    }

    /**
     * The case's files by resource id, read once per write and only when something is going to be
     * written that names one. A form of nothing but text fields — which is every form this bundle
     * ships but Risicoduiding — should not pay a Valtimo round trip for a lookup nobody does.
     */
    private fun filesOnCase(
        caseId: String,
        compartments: List<FormCompartment>,
    ): Map<String, FormFile> {
        if (compartments.none { compartment -> compartment.velden.any { it.bestanden } }) return emptyMap()
        return valtimo.caseFiles(caseId).associate {
            it.fileId to FormFile(resourceId = it.fileId, naam = it.fileName, grootte = it.sizeInBytes, type = "")
        }
    }

    /**
     * A file for one `bestanden` field: stored, registered and attached to the case in one go, the
     * way the Documenten tab's upload does it, because a co-editor has to be able to open it the
     * moment it appears in the field — and the portal's download refuses a resource that is not on
     * the case. The field itself is only the record of *which* of the case's files answer this
     * question; the bytes belong to the case either way.
     *
     * Nothing is written into the room here. The browser puts the returned entry into the shared
     * value, which is what makes it appear for everyone else, and `vaststellen` writes the list
     * through [FormContent] — where a resource id that is not on this case is refused.
     */
    @Transactional
    fun uploadFile(
        caseId: String,
        formKey: String,
        sectionKey: String,
        veldKey: String,
        file: MultipartFile,
    ): FormFile {
        val (_, compartment, _) = writableCompartment(caseId, formKey, sectionKey)
        val veld =
            compartment.velden.firstOrNull { it.key == veldKey && it.bestanden }
                ?: throw CaseNotFoundException(caseId)

        val name = file.displayName()
        if (!veld.accepts(name)) throw UnsupportedAttachmentTypeException(name)

        val bytes = file.bytes
        val resourceId = uploads.store(caseId, name, bytes)
        return FormFile(
            resourceId = resourceId,
            naam = name,
            grootte = bytes.size.toLong(),
            type = file.contentType ?: MediaType.APPLICATION_OCTET_STREAM_VALUE,
        )
    }

    /**
     * Only a writer's baseline replaces a log, as on the relay; every section room was already
     * compacted by the gereedmelding finalisation insists on. A socket keeps the access level it
     * was admitted with, so closing it is what makes the form read-only without a reload.
     */
    private fun closeRooms(
        form: ResolvedForm,
        baselines: Map<String, String>,
    ) {
        rooms.findAllByCaseIdAndFormKey(form.caseUuid, form.tab.key).forEach { room ->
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
        form: ResolvedForm,
        now: Instant,
    ): PpForm {
        val id = PpFormId(form.caseUuid, form.tab.key)
        return forms.findById(id).orElse(null)
            ?: try {
                forms.saveAndFlush(PpForm(caseId = form.caseUuid, formKey = form.tab.key, createdBy = form.username, createdOn = now))
            } catch (conflict: DataIntegrityViolationException) {
                logger.debug(conflict) { "Lost the create race for form ${form.tab.key} on ${form.caseId}" }
                forms.findById(id).orElseThrow { conflict }
            }
    }

    private fun formOf(form: ResolvedForm): CaseFormDto =
        CaseFormDto(
            compartments =
                form.tab.definition.compartments.mapNotNull { compartment ->
                    val granted = access.accessFor(compartment, form.context, form.username, form.roles) ?: return@mapNotNull null
                    val room = roomFor(form, compartment.key)
                    toDto(form, compartment, granted, room, room.readyOn, room.readyBy)
                },
            finalisedOn = form.context.finalisedOn?.toString(),
            finalisedDoor = form.context.finalisedBy?.let { props.nameOf(it) },
            mayFinalise = access.mayFinalise(form.roles) && form.context.finalisedOn == null,
        )

    /** A tab this user does not see is a neutral 404, like a case they do not see. */
    private fun resolve(
        caseId: String,
        formKey: String,
    ): ResolvedForm {
        val case = access.requireVisible(caseId)
        val username = CurrentUser.username()
        val roles = CurrentUser.realmRoles()
        val tab = tabs.tab(caseId, formKey, username, roles) ?: throw CaseNotFoundException(caseId)

        return ResolvedForm(
            caseId = caseId,
            caseUuid = caseUuid(caseId),
            tab = tab,
            context = access.contextOf(case, tab.key, tab.sections),
            username = username,
            roles = roles,
        )
    }

    private fun writableCompartment(
        caseId: String,
        formKey: String,
        sectionKey: String,
    ): Triple<ResolvedForm, FormCompartment, PpRoom> {
        val form = resolve(caseId, formKey)
        val compartment = form.tab.definition.compartment(sectionKey) ?: throw CaseNotFoundException(caseId)
        val granted = access.accessFor(compartment, form.context, form.username, form.roles)
        if (granted != FormAccess.WRITE) {
            throw AccessDeniedException("$sectionKey is not writable by the current user")
        }

        return Triple(form, compartment, roomFor(form, compartment.key))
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
            waarden = if (visible) form.tab.values[compartment.key]?.toString() ?: EMPTY_WAARDEN else EMPTY_WAARDEN,
            readyOn = readyOn?.toString(),
            readyDoor = readyBy?.let { props.nameOf(it) },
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
            extensies = extensies,
            opties = opties.map { FormOptieDto(waarde = it.waarde, label = it.label) },
        )

    /**
     * A named behandelaar speaks for their organisation; an unclaimed section is held by its team.
     *
     * A behandelaar the config does not know is named by the team Valtimo offered the section to —
     * which is the organisation, said by Valtimo rather than by `application.yml` — and only then
     * by their own name. Never by their e-mail address: see `ParticipantLabels`.
     */
    private fun eigenaarOf(
        compartment: FormCompartment,
        context: FormContext,
    ): String? {
        val holder = context.holders[compartment.sectie] ?: return null
        val assignee = holder.assignee ?: return holder.team?.title
        return props.participants[assignee]?.organisation ?: holder.team?.title ?: props.organisationOf(assignee)
    }

    /** `uq_pp_room_case_compartment` settles the race: two ids for one compartment would be two CRDT logs. */
    private fun roomFor(
        form: ResolvedForm,
        compartmentKey: String,
    ): PpRoom {
        val caseId = form.caseUuid
        rooms.findByCaseIdAndFormKeyAndCompartmentKey(caseId, form.tab.key, compartmentKey)?.let { return it }

        return try {
            rooms.saveAndFlush(
                PpRoom(
                    id = UUID.randomUUID(),
                    caseId = caseId,
                    kind = PpRoom.KIND_COMPARTMENT,
                    formKey = form.tab.key,
                    compartmentKey = compartmentKey,
                    createdBy = CurrentUser.username(),
                    createdOn = Instant.now(),
                ),
            )
        } catch (conflict: DataIntegrityViolationException) {
            logger.debug(conflict) { "Lost the create race for compartment $compartmentKey on $caseId" }
            rooms.findByCaseIdAndFormKeyAndCompartmentKey(caseId, form.tab.key, compartmentKey) ?: throw conflict
        }
    }

    private fun caseUuid(caseId: String): UUID =
        runCatching { UUID.fromString(caseId) }
            .getOrElse { throw AccessDeniedException("Case $caseId is not a known case") }

    private data class ResolvedForm(
        val caseId: String,
        val caseUuid: UUID,
        val tab: FormTab,
        val context: FormContext,
        val username: String,
        val roles: Set<String>,
    )

    private companion object {
        private const val EMPTY_WAARDEN = "{}"

        private val logger = KotlinLogging.logger {}
    }
}
