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
import com.ritense.partnerportal.api.generated.model.DocumentCommentDto
import com.ritense.partnerportal.api.generated.model.DocumentCommentListDto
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
import com.ritense.partnerportal.documents.persistence.PpDocument
import com.ritense.partnerportal.documents.persistence.PpDocumentRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/**
 * Opmerkingen: document-level comments, authorized by the same predicate as everything else —
 * a thread belongs to a document, a document to a case, and `searchCases()` answers whether the
 * caller may see that case.
 *
 * `@Zorginstituut` is plain text styled by the browser; mentions notify nobody. Comments are not
 * editable or versioned, only tagged with the document version they were written against.
 */
@Service
class CommentService(
    private val documents: PpDocumentRepository,
    private val threads: PpThreadRepository,
    private val messages: PpMessageRepository,
    private val readStates: PpReadStateRepository,
    private val caseDetail: CaseDetailService,
    private val props: PartnerPortalProperties,
    private val rooms: DocumentRoomRegistry,
) {
    @Transactional(readOnly = true)
    fun list(documentId: UUID): DocumentCommentListDto {
        val document = visibleDocument(documentId)
        val thread = threads.findByDocumentId(document.id) ?: return EMPTY

        val comments = messages.findAllByThreadIdOrderByCreatedOnAscIdAsc(thread.id)
        return DocumentCommentListDto(
            comments = comments.map { it.toDto() },
            unreadCount = unreadCount(comments, thread.id, CurrentUser.username()).toLong(),
        )
    }

    /** Write a comment, then nudge the room. The thread is created on first use. */
    @Transactional
    fun post(
        documentId: UUID,
        body: String,
    ): DocumentCommentDto {
        val document = visibleDocument(documentId)
        val text = body.trim()
        require(text.isNotEmpty()) { "A comment needs a body" }
        require(text.length <= MAX_BODY_LENGTH) { "A comment may be at most $MAX_BODY_LENGTH characters" }

        val thread = threadFor(document)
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
                    committedVersion = document.committedVersion.takeIf { it > 0 },
                ),
            )

        // The frame carries no text: listeners refetch through the authorized GET, so nobody is
        // sent anybody else's words over a socket that was authorized minutes ago.
        rooms.broadcast(documentId, YFrames.commentsChangedFrame())

        logger.debug { "Comment ${saved.id} posted on document $documentId by ${saved.author}" }
        return saved.toDto()
    }

    /**
     * Everything in this thread has now been seen by this reader. The marker is the newest
     * message's id rather than a count or a timestamp, both of which go stale.
     */
    @Transactional
    fun markRead(documentId: UUID): CommentReadStateDto {
        val document = visibleDocument(documentId)
        val thread = threads.findByDocumentId(document.id) ?: return READ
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

    private fun threadFor(document: PpDocument): PpThread =
        threads.findByDocumentId(document.id)
            ?: try {
                threads.saveAndFlush(
                    PpThread(
                        id = UUID.randomUUID(),
                        // Kept alongside document_id so the authorization question can be asked
                        // without a join.
                        caseId = document.caseId,
                        documentId = document.id,
                        createdOn = Instant.now(),
                    ),
                )
            } catch (conflict: DataIntegrityViolationException) {
                logger.debug(conflict) { "Lost the thread-create race for document ${document.id}" }
                threads.findByDocumentId(document.id) ?: throw conflict
            }

    /**
     * The document, if the caller may see the case it belongs to. An unknown id is refused rather
     * than reported missing, so a 404 cannot confirm which document ids exist.
     */
    private fun visibleDocument(documentId: UUID): PpDocument {
        val document =
            documents.findById(documentId).orElse(null)
                ?: throw AccessDeniedException("Document $documentId does not exist")
        caseDetail.requireVisible(document.caseId.toString())
        return document
    }

    private fun PpMessage.toDto() =
        DocumentCommentDto(
            id = id.toString(),
            author = author,
            authorLabel = props.participants[author]?.name ?: AuthorLabel.derive(author),
            body = body,
            createdOn = createdOn.toString(),
            committedVersion = committedVersion?.toLong(),
        )

    companion object {
        /** A product limit, not a storage one — the column is `TEXT`. */
        const val MAX_BODY_LENGTH = 4000

        private val EMPTY = DocumentCommentListDto(comments = emptyList(), unreadCount = 0)
        private val READ = CommentReadStateDto(unreadCount = 0)

        private val logger = KotlinLogging.logger {}
    }
}
