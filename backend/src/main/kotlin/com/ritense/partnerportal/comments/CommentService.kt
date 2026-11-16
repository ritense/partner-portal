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
 * Opmerkingen — the first writer the baseline migration's three tables have ever had.
 *
 * Everything load-bearing here is a repeat of a decision made earlier in this slice, which is the
 * point: there is one authorization predicate in this application and comments do not get a
 * second one. A thread belongs to a document, a document belongs to a case, and whether the
 * caller may read or write it is `searchCases()` answering whether that case is in their list —
 * the same question the Documenten tab, the download, the editing session, the WebSocket
 * handshake and `Versie vastleggen` all ask.
 *
 * Two things are deliberately *not* done, and both would be easy to add later:
 *
 * **A mention notifies nobody.** `@Zorginstituut` is plain text in the body; the browser styles it
 * against the case's own `Betrokken:` organisations and that is the whole feature. There is no
 * mail, no bell and no per-organisation routing, because a mention that silently fails to notify
 * is worse than a mention that visibly does not try.
 *
 * **Comments are not versioned, moderated or editable.** What was written stays written, with the
 * document version it was written against recorded beside it. Editing a remark somebody has
 * already answered is a feature with a design question behind it, not an omission.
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

    /**
     * Write a comment, then tell the room.
     *
     * The thread is created on first use rather than when the document is opened, so a document
     * nobody has remarked on carries no row at all — and the create races exactly like
     * `pp_document`'s does, with the partial unique index settling it and the loser reading the
     * winner's thread. Two threads would split one conversation in half with nothing on screen
     * to say so.
     */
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
                    // CurrentUser, not Authentication.getName(): the latter is the OIDC `sub`, a
                    // Keycloak UUID, and a panel attributing remarks to UUIDs would be a bug
                    // nobody could read their way out of.
                    author = CurrentUser.username(),
                    body = text,
                    createdOn = Instant.now(),
                    // 0 means "no version has been committed", and the column records absence as
                    // NULL so the prefix is simply not drawn.
                    committedVersion = document.committedVersion.takeIf { it > 0 },
                ),
            )

        // The nudge. Everyone with this document open hears that the thread changed and refetches
        // it through the ordinary authorized GET; nobody is sent anybody else's text over a socket
        // that was authorized minutes ago. Sending it inside the transaction is the one wrinkle:
        // a listener that refetches before this commits would miss the new row and be nudged for
        // nothing. The panel is idempotent about that — the next nudge or the next open corrects
        // it — and the alternative, an after-commit hook, is machinery for a race measured in
        // microseconds against a round trip measured in milliseconds.
        rooms.broadcast(documentId, YFrames.commentsChangedFrame())

        logger.debug { "Comment ${saved.id} posted on document $documentId by ${saved.author}" }
        return saved.toDto()
    }

    /**
     * Everything in this thread has now been seen by this reader.
     *
     * The marker is the newest message's id rather than a count or a timestamp: a count is wrong
     * for everybody else and a timestamp invites clock questions, whereas "I had this message on
     * screen" stays true forever. A reader who opens an empty thread records no marker at all,
     * which costs nothing — the first comment they see afterwards is unread, correctly.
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
     * How many messages this reader has not seen, counted over the list the panel already loaded
     * rather than in SQL.
     *
     * A document-level thread is a handful of remarks and the caller holds all of them, so a
     * second round trip to count them would be the expensive option. Own messages never count:
     * writing something is reading it.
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

        // -1 for "never read" and for a marker pointing at a message that is no longer there,
        // which both mean the same thing: start counting from the beginning.
        val seenUpTo = comments.indexOfFirst { it.id == lastRead }
        return comments.drop(seenUpTo + 1).count { it.author != username }
    }

    private fun threadFor(document: PpDocument): PpThread =
        threads.findByDocumentId(document.id)
            ?: try {
                threads.saveAndFlush(
                    PpThread(
                        id = UUID.randomUUID(),
                        // Kept alongside document_id, not derived from it: access to a thread is
                        // decided by asking Valtimo about the case, and that question should not
                        // need a join to ask.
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
     * The document, if the caller may see the case it belongs to.
     *
     * A document id that names nothing is refused rather than reported missing, for the reason
     * [com.ritense.partnerportal.documents.DocumentVersionService] gives: a 404 here would confirm
     * which document ids exist to somebody enumerating them.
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
        /**
         * Long enough for a paragraph of reasoning, short enough that the column is not a place to
         * paste a document into. The body is `TEXT`, so this is a product decision rather than a
         * storage one.
         */
        const val MAX_BODY_LENGTH = 4000

        private val EMPTY = DocumentCommentListDto(comments = emptyList(), unreadCount = 0)
        private val READ = CommentReadStateDto(unreadCount = 0)

        private val logger = KotlinLogging.logger {}
    }
}
