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

package com.ritense.partnerportal.valtimoapp

import com.ritense.partnerportal.collab.DocumentRoomRegistry
import com.ritense.partnerportal.collab.DocumentUpdateStore
import com.ritense.partnerportal.collab.YFrames
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.documents.pdf.GotenbergClient
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import com.ritense.partnerportal.documents.persistence.PpDocumentVersion
import com.ritense.partnerportal.documents.persistence.PpDocumentVersionRepository
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.valtimo.ValtimoRelatedFile
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The portal's documents, as the Valtimo tab sees them: the same rooms, the same update log and
 * the same versions as the portal's editor, so both ends type into one document.
 *
 * The difference is the transport. The tab runs in a sandboxed iframe whose only line out is
 * Valtimo's parent proxy, so it cannot hold a socket: it polls [updatesSince] about once a second
 * and posts its own edits to [push], which hands them to the portal's open sockets at once.
 *
 * Every entry point checks the case against Valtimo as the tab's user ([requireVisible]); the
 * portal-side services cannot be reused for that, because they ask with the portal's session.
 */
@Service
class ValtimoAppDocumentService(
    private val gateway: ValtimoAppGateway,
    private val rooms: PpRoomRepository,
    private val updates: PpDocUpdateRepository,
    private val store: DocumentUpdateStore,
    private val sockets: DocumentRoomRegistry,
    private val versions: PpDocumentVersionRepository,
    private val gotenberg: GotenbergClient,
    private val props: PartnerPortalProperties,
) {
    private val visible = ConcurrentHashMap<String, Instant>()

    data class Document(
        val resourceId: String,
        val naam: String,
        val bewerkbaar: Boolean,
        val grootte: Long,
        val datum: String?,
        val door: String?,
    )

    fun documents(
        call: ValtimoAppGateway.Call,
        caseId: String,
    ): List<Document> =
        gateway
            .caseFiles(call, caseId)
            .also { markVisible(call, caseId) }
            .sortedBy { it.fileName.lowercase() }
            .map {
                Document(
                    resourceId = it.fileId,
                    naam = it.fileName,
                    bewerkbaar = editable(it.fileName),
                    grootte = it.sizeInBytes,
                    datum = it.createdOn,
                    door = it.createdBy,
                )
            }

    /** Get-or-create, settled by the unique constraint, exactly like the portal's own open. */
    @Transactional
    fun open(
        call: ValtimoAppGateway.Call,
        caseId: String,
        resourceId: String,
    ): Map<String, Any> {
        val file = file(call, caseId, resourceId)
        if (!editable(file.fileName)) throw ValtimoAppException(403, "Dit bestand kan niet worden bewerkt")
        val caseUuid = UUID.fromString(caseId)
        val room =
            rooms.findByCaseIdAndValtimoResourceId(caseUuid, resourceId)
                ?: try {
                    rooms.saveAndFlush(
                        PpRoom(
                            id = UUID.randomUUID(),
                            caseId = caseUuid,
                            kind = PpRoom.KIND_DOCUMENT,
                            valtimoResourceId = resourceId,
                            createdBy = call.username,
                            createdOn = Instant.now(),
                        ),
                    )
                } catch (conflict: DataIntegrityViolationException) {
                    rooms.findByCaseIdAndValtimoResourceId(caseUuid, resourceId) ?: throw conflict
                }
        return mapOf(
            "roomId" to room.id.toString(),
            "seeded" to (room.seededOn != null && updates.hasUpdates(room.id)),
            "versie" to room.committedVersion,
        )
    }

    /** The stored file, for importing into an empty document or for a read-only view. */
    fun content(
        call: ValtimoAppGateway.Call,
        caseId: String,
        resourceId: String,
    ): Map<String, Any> {
        file(call, caseId, resourceId)
        val content = gateway.resourceBytes(call, resourceId)
        return mapOf("naam" to content.fileName, "inhoud" to Base64.getEncoder().encodeToString(content.bytes))
    }

    /** Any file on the case as PDF, through Gotenberg, for the preview. */
    fun preview(
        call: ValtimoAppGateway.Call,
        caseId: String,
        resourceId: String,
    ): Map<String, Any> {
        if (!gotenberg.enabled) throw ValtimoAppException(503, "Geen PDF-voorbeeld beschikbaar")
        file(call, caseId, resourceId)
        val content = gateway.resourceBytes(call, resourceId)
        return mapOf("pdf" to Base64.getEncoder().encodeToString(gotenberg.toPdf(content.fileName, content.bytes)))
    }

    /** See `DocumentSessionService.claimSeed`: the first opener of an empty document imports it. */
    @Transactional
    fun claimSeed(
        call: ValtimoAppGateway.Call,
        caseId: String,
        roomId: UUID,
    ): Map<String, Any> {
        room(call, caseId, roomId)
        if (updates.hasUpdates(roomId)) return mapOf("claimed" to false)
        val now = Instant.now()
        return mapOf("claimed" to (rooms.claimSeed(roomId, call.username, now, now.minus(SEED_LEASE)) > 0))
    }

    @Transactional(readOnly = true)
    fun updatesSince(
        call: ValtimoAppGateway.Call,
        caseId: String,
        roomId: UUID,
        since: Long,
    ): Map<String, Any> {
        room(call, caseId, roomId)
        val rows = updates.findAllByDocumentIdAndSeqGreaterThanOrderBySeqAsc(roomId, since)
        return mapOf(
            "updates" to rows.map { Base64.getEncoder().encodeToString(it.payload) },
            "seq" to (rows.lastOrNull()?.seq ?: since),
        )
    }

    /** Stored, then relayed to every portal socket in the room, as the socket relay does. */
    fun push(
        call: ValtimoAppGateway.Call,
        caseId: String,
        roomId: UUID,
        update: String,
    ): Map<String, Any> {
        room(call, caseId, roomId)
        val bytes = runCatching { Base64.getDecoder().decode(update) }.getOrNull()
        if (bytes == null || bytes.isEmpty()) throw ValtimoAppException(400, "Geen geldige wijziging")
        val seq = store.append(roomId, bytes)
        sockets.broadcast(roomId, YFrames.updateFrame(bytes))
        return mapOf("seq" to seq)
    }

    /**
     * `Versie vastleggen` from Valtimo: the same as the portal's (an HTML file and, with
     * Gotenberg, a PDF/A on the case), attached as the user so Valtimo's PBAC decides.
     */
    @Transactional
    fun commit(
        call: ValtimoAppGateway.Call,
        caseId: String,
        roomId: UUID,
        html: String,
    ): Map<String, Any> {
        val room = room(call, caseId, roomId)
        val live = file(call, caseId, checkNotNull(room.valtimoResourceId))
        val next = room.committedVersion + 1
        val base = live.fileName.substringBeforeLast('.', live.fileName)
        val resourceId = gateway.store(call, caseId, "$base v$next.html", html.toByteArray(Charsets.UTF_8))
        val now = Instant.now()
        if (rooms.commitVersion(roomId, next, call.username, now) == 0) {
            throw ValtimoAppException(409, "Iemand anders legde net een versie vast")
        }
        versions.saveAndFlush(
            PpDocumentVersion(
                id = UUID.randomUUID(),
                documentId = roomId,
                version = next,
                valtimoResourceId = resourceId,
                createdBy = call.username,
                createdOn = now,
            ),
        )
        if (gotenberg.enabled) {
            runCatching { gateway.store(call, caseId, "$base v$next.pdf", gotenberg.htmlToPdfA(html)) }
                .onFailure { logger.warn(it) { "No PDF/A for version $next of '${live.fileName}': ${it.message}" } }
        }
        logger.info { "Version $next of document $roomId committed from Valtimo by ${call.username}" }
        return mapOf("versie" to next, "resourceId" to resourceId)
    }

    private fun file(
        call: ValtimoAppGateway.Call,
        caseId: String,
        resourceId: String,
    ): ValtimoRelatedFile =
        gateway.caseFiles(call, caseId).also { markVisible(call, caseId) }.firstOrNull { it.fileId == resourceId }
            ?: throw ValtimoAppException(404, "Dit bestand hoort niet bij dit dossier")

    /** The room must be a document on *this* case, and the case visible to this user. */
    private fun room(
        call: ValtimoAppGateway.Call,
        caseId: String,
        roomId: UUID,
    ): PpRoom {
        val room =
            rooms.findById(roomId).orElse(null)?.takeIf { it.kind == PpRoom.KIND_DOCUMENT && it.caseId.toString() == caseId }
                ?: throw ValtimoAppException(404, "Onbekend document")
        requireVisible(call, caseId)
        return room
    }

    /** Asked of Valtimo at most every [VISIBILITY_TTL] per user and case: the tab polls every second. */
    private fun requireVisible(
        call: ValtimoAppGateway.Call,
        caseId: String,
    ) {
        val key = "${call.username}|$caseId"
        val now = Instant.now()
        if (visible[key]?.isAfter(now) == true) return
        gateway.caseFiles(call, caseId)
        markVisible(call, caseId)
    }

    private fun markVisible(
        call: ValtimoAppGateway.Call,
        caseId: String,
    ) {
        val now = Instant.now()
        visible.entries.removeIf { it.value.isBefore(now) }
        visible["${call.username}|$caseId"] = now.plus(VISIBILITY_TTL)
    }

    private fun editable(fileName: String): Boolean = fileName.substringAfterLast('.', "").lowercase() in props.documents.editableExtensions

    private companion object {
        val SEED_LEASE: Duration = Duration.ofSeconds(30)
        val VISIBILITY_TTL: Duration = Duration.ofSeconds(30)
        val logger = KotlinLogging.logger {}
    }
}

/** A refusal the tab shows as such: [status] becomes the HTTP status of the `/data` answer. */
class ValtimoAppException(
    val status: Int,
    override val message: String,
) : RuntimeException(message)
