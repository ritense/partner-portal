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

package com.ritense.partnerportal.comments

import com.ritense.partnerportal.api.generated.model.CommentReadStateDto
import com.ritense.partnerportal.api.generated.model.RoomCommentDto
import com.ritense.partnerportal.api.generated.model.RoomCommentListDto
import com.ritense.partnerportal.cases.CaseDetailService
import com.ritense.partnerportal.collab.DocumentRoomRegistry
import com.ritense.partnerportal.collab.YFrames
import com.ritense.partnerportal.comments.persistence.PpMessage
import com.ritense.partnerportal.comments.persistence.PpMessageRepository
import com.ritense.partnerportal.comments.persistence.PpReadState
import com.ritense.partnerportal.comments.persistence.PpReadStateRepository
import com.ritense.partnerportal.comments.persistence.PpThread
import com.ritense.partnerportal.comments.persistence.PpThreadRepository
import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.config.nameOf
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.documents.persistence.PpRoomRepository
import com.ritense.partnerportal.forms.FormAccess
import com.ritense.partnerportal.forms.RoomAccessService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/**
 * Opmerkingen: a thread per room, authorized by the same predicate the room itself is — a thread
 * belongs to a room, a room to a case, and `searchCases()` answers whether the caller may see that
 * case. A compartment room asks the second question too, so a remark about a confidential section
 * is refused to exactly the people its values are.
 *
 * `@Pakketinstituut` is plain text styled by the browser; mentions notify nobody. Comments are not
 * editable or versioned, only tagged with the document version they were written against.
 */
@Service
class CommentService(
    private val rooms: PpRoomRepository,
    private val threads: PpThreadRepository,
    private val messages: PpMessageRepository,
    private val readStates: PpReadStateRepository,
    private val caseDetail: CaseDetailService,
    private val props: PartnerPortalProperties,
    private val registry: DocumentRoomRegistry,
    private val access: RoomAccessService,
) {
    @Transactional(readOnly = true)
    fun list(roomId: UUID): RoomCommentListDto {
        val room = visibleRoom(roomId)
        val thread = threads.findByRoomIdAndFieldKeyIsNull(room.id) ?: return EMPTY

        val comments = messages.findAllByThreadIdOrderByCreatedOnAscIdAsc(thread.id)
        return RoomCommentListDto(
            comments = comments.map { it.toDto() },
            unreadCount = unreadCount(comments, thread.id, CurrentUser.username()).toLong(),
        )
    }

    /**
     * Totals for a room's badge. No visibility check of its own: the only caller is the form,
     * which has already resolved the compartment's access and asks for nothing it may not see.
     */
    @Transactional(readOnly = true)
    fun summaryOf(roomId: UUID): CommentSummary {
        val thread = threads.findByRoomIdAndFieldKeyIsNull(roomId) ?: return CommentSummary.NONE
        val comments = messages.findAllByThreadIdOrderByCreatedOnAscIdAsc(thread.id)
        return CommentSummary(comments.size, unreadCount(comments, thread.id, CurrentUser.username()))
    }

    /** Write a comment, then nudge the room. The thread is created on first use. */
    @Transactional
    fun post(
        roomId: UUID,
        body: String,
    ): RoomCommentDto {
        val room = visibleRoom(roomId)
        val text = body.trim()
        require(text.isNotEmpty()) { "A comment needs a body" }
        require(text.length <= MAX_BODY_LENGTH) { "A comment may be at most $MAX_BODY_LENGTH characters" }

        val thread = threadFor(room)
        val saved =
            messages.saveAndFlush(
                PpMessage(
                    id = UUID.randomUUID(),
                    threadId = thread.id,
                    // CurrentUser, not Authentication.getName(): the latter is the OIDC `sub`,
                    // a Keycloak UUID.
                    author = CurrentUser.username(),
                    body = text,
                    createdOn = Instant.now(),
                    committedVersion = room.committedVersion.takeIf { it > 0 },
                ),
            )

        // The frame carries no text: listeners refetch through the authorized GET, so nobody is
        // sent anybody else's words over a socket that was authorized minutes ago.
        registry.broadcast(roomId, YFrames.commentsChangedFrame())

        logger.debug { "Comment ${saved.id} posted in room $roomId by ${saved.author}" }
        return saved.toDto()
    }

    /**
     * Everything in this thread has now been seen by this reader. The marker is the newest
     * message's id rather than a count or a timestamp, both of which go stale.
     */
    @Transactional
    fun markRead(roomId: UUID): CommentReadStateDto {
        val room = visibleRoom(roomId)
        val thread = threads.findByRoomIdAndFieldKeyIsNull(room.id) ?: return READ
        val newest = messages.findAllByThreadIdOrderByCreatedOnAscIdAsc(thread.id).lastOrNull() ?: return READ

        readStates.save(
            PpReadState(
                id = PpReadState.Key(username = CurrentUser.username(), threadId = thread.id),
                lastReadMessageId = newest.id,
            ),
        )
        return READ
    }

    /**
     * How many messages this reader has not seen, counted over the list already loaded rather than
     * in SQL. Own messages never count.
     */
    private fun unreadCount(
        comments: List<PpMessage>,
        threadId: UUID,
        username: String,
    ): Int {
        val lastRead =
            readStates
                .findById(PpReadState.Key(username = username, threadId = threadId))
                .orElse(null)
                ?.lastReadMessageId

        // -1 covers both "never read" and a marker pointing at a message that is gone.
        val seenUpTo = comments.indexOfFirst { it.id == lastRead }
        return comments.drop(seenUpTo + 1).count { it.author != username }
    }

    private fun threadFor(room: PpRoom): PpThread =
        threads.findByRoomIdAndFieldKeyIsNull(room.id)
            ?: try {
                threads.saveAndFlush(
                    PpThread(
                        id = UUID.randomUUID(),
                        // Kept alongside room_id so the authorization question can be asked
                        // without a join.
                        caseId = room.caseId,
                        roomId = room.id,
                        createdOn = Instant.now(),
                    ),
                )
            } catch (conflict: DataIntegrityViolationException) {
                logger.debug(conflict) { "Lost the thread-create race for room ${room.id}" }
                threads.findByRoomIdAndFieldKeyIsNull(room.id) ?: throw conflict
            }

    /**
     * The room, if the caller may be in it. An unknown id is refused rather than reported missing,
     * so a 404 cannot confirm which room ids exist.
     *
     * A compartment's audience is resolved instead of, not after, case visibility: that resolution
     * begins with the same `requireVisible` call, and asking twice costs a second Valtimo search.
     */
    private fun visibleRoom(roomId: UUID): PpRoom {
        val room =
            rooms.findById(roomId).orElse(null)
                ?: throw AccessDeniedException("Room $roomId does not exist")

        if (room.compartmentKey == null) {
            caseDetail.requireVisible(room.caseId.toString())
        } else if (access.forRoom(roomId) == FormAccess.NONE) {
            throw AccessDeniedException("Room $roomId is not visible to the current user")
        }
        return room
    }

    private fun PpMessage.toDto() =
        RoomCommentDto(
            id = id.toString(),
            author = author,
            authorLabel = props.nameOf(author),
            body = body,
            createdOn = createdOn.toString(),
            committedVersion = committedVersion?.toLong(),
        )

    companion object {
        /** A product limit, not a storage one — the column is `TEXT`. */
        const val MAX_BODY_LENGTH = 4000

        private val EMPTY = RoomCommentListDto(comments = emptyList(), unreadCount = 0)
        private val READ = CommentReadStateDto(unreadCount = 0)

        private val logger = KotlinLogging.logger {}
    }
}

data class CommentSummary(
    val total: Int,
    val unread: Int,
) {
    companion object {
        val NONE = CommentSummary(total = 0, unread = 0)
    }
}
