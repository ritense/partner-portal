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

import com.ritense.partnerportal.cases.CaseDetailService
import com.ritense.partnerportal.cases.testProperties
import com.ritense.partnerportal.collab.DocumentRoomRegistry
import com.ritense.partnerportal.collab.YFrames
import com.ritense.partnerportal.comments.persistence.PpMessage
import com.ritense.partnerportal.comments.persistence.PpMessageRepository
import com.ritense.partnerportal.comments.persistence.PpReadState
import com.ritense.partnerportal.comments.persistence.PpReadStateRepository
import com.ritense.partnerportal.comments.persistence.PpThread
import com.ritense.partnerportal.comments.persistence.PpThreadRepository
import com.ritense.partnerportal.documents.persistence.PpDocument
import com.ritense.partnerportal.documents.persistence.PpDocumentRepository
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.StandardClaimNames
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import java.time.Instant
import java.util.Optional
import java.util.UUID

/**
 * Opmerkingen with the database, Valtimo and the socket mocked out.
 *
 * Three things are actually under test, and they are the three the panel would be wrong about if
 * they broke silently: a document has exactly one thread however many people open it at once, an
 * unread count is a fact about one reader rather than about the thread, and a comment is
 * attributed to the username the rest of the stack uses rather than to Keycloak's `sub`.
 */
class CommentServiceTest {
    private val documents: PpDocumentRepository = mock()
    private val threads: PpThreadRepository = mock()
    private val messages: PpMessageRepository = mock()
    private val readStates: PpReadStateRepository = mock()
    private val caseDetail: CaseDetailService = mock()
    private val rooms: DocumentRoomRegistry = mock()
    private lateinit var service: CommentService

    private val caseId = UUID.fromString("a93c63fa-a9f4-4f48-b7ac-63d03a046ee5")
    private val documentId = UUID.fromString("2c1e3b8a-1f8a-4f52-9c5f-6e2f0a31bb11")
    private val threadId = UUID.fromString("7b3e5c91-2a4d-4f18-9e63-0d5a1c7f9b42")

    private val me = "j.jansen@farmabv.nl"
    private val other = "m.devries@neurologie.nl"

    private fun document(committedVersion: Int = 0) =
        PpDocument(
            id = documentId,
            caseId = caseId,
            valtimoResourceId = "44d42c58-c5e2-47e1-bc20-858b91442571",
            createdBy = me,
            createdOn = Instant.parse("2026-11-16T15:39:46.840Z"),
            committedVersion = committedVersion,
        )

    private val thread =
        PpThread(
            id = threadId,
            caseId = caseId,
            documentId = documentId,
            createdOn = Instant.parse("2026-11-16T16:00:00Z"),
        )

    private fun message(
        id: String,
        author: String,
        at: String,
    ) = PpMessage(
        id = UUID.fromString(id),
        threadId = threadId,
        author = author,
        body = "Een opmerking",
        createdOn = Instant.parse(at),
    )

    private val first = message("11111111-1111-4111-8111-111111111111", other, "2026-11-16T16:01:00Z")
    private val second = message("22222222-2222-4222-8222-222222222222", other, "2026-11-16T16:02:00Z")
    private val mine = message("33333333-3333-4333-8333-333333333333", me, "2026-11-16T16:03:00Z")

    @BeforeEach
    fun setUp() {
        service = CommentService(documents, threads, messages, readStates, caseDetail, testProperties(), rooms)
        signedInAs(me)
        whenever(documents.findById(documentId)).thenReturn(Optional.of(document()))
        whenever(caseDetail.requireVisible(caseId.toString())).thenReturn(ValtimoCaseRow(id = caseId.toString()))
        whenever(messages.saveAndFlush(any())).thenAnswer { it.arguments[0] }
        whenever(readStates.findById(any())).thenReturn(Optional.empty())
    }

    @AfterEach
    fun tearDown() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `the first comment creates the thread and the second reuses it`() {
        whenever(threads.findByDocumentId(documentId)).thenReturn(null).thenReturn(thread)
        whenever(threads.saveAndFlush(any())).thenAnswer { it.arguments[0] }

        service.post(documentId, "Eerste opmerking")
        service.post(documentId, "Tweede opmerking")

        // One thread, two messages. Two threads would split one conversation in half with nothing
        // on screen to say so.
        verify(threads).saveAndFlush(any())
        verify(messages, times(2)).saveAndFlush(any())
    }

    @Test
    fun `losing the thread-create race reads the winner's thread rather than failing`() {
        whenever(threads.findByDocumentId(documentId)).thenReturn(null).thenReturn(thread)
        whenever(threads.saveAndFlush(any())).thenThrow(DataIntegrityViolationException("duplicate key"))

        service.post(documentId, "Tegelijk getypt")

        argumentCaptor<PpMessage>().apply {
            verify(messages).saveAndFlush(capture())
            firstValue.threadId shouldBe threadId
        }
    }

    @Test
    fun `a comment is attributed to the username, not to Keycloak's subject`() {
        whenever(threads.findByDocumentId(documentId)).thenReturn(thread)

        val posted = service.post(documentId, "Wie schreef dit?")

        // The whole reason CurrentUser exists: Authentication.getName() is the `sub` claim, and a
        // panel attributing remarks to UUIDs is a bug nobody can read their way out of.
        posted.author shouldBe me
        posted.authorLabel shouldBe "J. Jansen"
    }

    @Test
    fun `an unmapped author is named from their username rather than shown raw`() {
        whenever(threads.findByDocumentId(documentId)).thenReturn(thread)
        signedInAs("s.bakker@zn.nl")

        service.post(documentId, "Geen configuratie voor mij").authorLabel shouldBe "S. Bakker"
    }

    @Test
    fun `a comment records the version the document had reached, and nothing when it has none`() {
        whenever(threads.findByDocumentId(documentId)).thenReturn(thread)

        service.post(documentId, "Over de concepttekst").committedVersion shouldBe null

        whenever(documents.findById(documentId)).thenReturn(Optional.of(document(committedVersion = 1)))
        service.post(documentId, "Bij versie 1.0").committedVersion shouldBe 1L
    }

    @Test
    fun `posting nudges everyone in the document rather than sending them the comment`() {
        whenever(threads.findByDocumentId(documentId)).thenReturn(thread)

        service.post(documentId, "Kijk even mee")

        // The frame carries no text and no author: a socket authorized minutes ago is told only
        // that something changed, and the panel then re-reads the thread through the GET, which
        // is authorized on that request.
        verify(rooms).broadcast(eq(documentId), eq(YFrames.commentsChangedFrame()), isNull())
    }

    @Test
    fun `an empty comment is refused before a thread is created`() {
        whenever(threads.findByDocumentId(documentId)).thenReturn(null)

        shouldThrow<IllegalArgumentException> { service.post(documentId, "   ") }

        verify(threads, never()).saveAndFlush(any())
        verify(rooms, never()).broadcast(any(), any(), anyOrNull())
    }

    @Test
    fun `everything is unread until the reader has a marker`() {
        whenever(threads.findByDocumentId(documentId)).thenReturn(thread)
        whenever(messages.findAllByThreadIdOrderByCreatedOnAscIdAsc(threadId))
            .thenReturn(listOf(first, second, mine))

        val listed = service.list(documentId)

        listed.comments.size shouldBe 3
        // Two by somebody else; the third is this reader's own, and writing something is reading it.
        listed.unreadCount shouldBe 2L
    }

    @Test
    fun `the unread count follows the reader's own marker`() {
        whenever(threads.findByDocumentId(documentId)).thenReturn(thread)
        whenever(messages.findAllByThreadIdOrderByCreatedOnAscIdAsc(threadId))
            .thenReturn(listOf(first, second, mine))
        whenever(readStates.findById(PpReadState.Key(username = me, threadId = threadId)))
            .thenReturn(Optional.of(PpReadState(PpReadState.Key(me, threadId), lastReadMessageId = first.id)))

        service.list(documentId).unreadCount shouldBe 1L
    }

    @Test
    fun `marking read records the newest message, so the next one is unread again`() {
        whenever(threads.findByDocumentId(documentId)).thenReturn(thread)
        whenever(messages.findAllByThreadIdOrderByCreatedOnAscIdAsc(threadId))
            .thenReturn(listOf(first, second))

        service.markRead(documentId).unreadCount shouldBe 0L

        argumentCaptor<PpReadState>().apply {
            verify(readStates).save(capture())
            firstValue.id shouldBe PpReadState.Key(username = me, threadId = threadId)
            firstValue.lastReadMessageId shouldBe second.id
        }
    }

    @Test
    fun `a document with no thread yet reads as an empty panel rather than an error`() {
        whenever(threads.findByDocumentId(documentId)).thenReturn(null)

        val listed = service.list(documentId)

        listed.comments shouldBe emptyList()
        listed.unreadCount shouldBe 0L
    }

    @Test
    fun `a non-participant is refused on every call, and writes nothing`() {
        whenever(caseDetail.requireVisible(caseId.toString())).thenThrow(AccessDeniedException("denied"))

        shouldThrow<AccessDeniedException> { service.list(documentId) }
        shouldThrow<AccessDeniedException> { service.post(documentId, "Ik hoor hier niet") }
        shouldThrow<AccessDeniedException> { service.markRead(documentId) }

        verify(messages, never()).saveAndFlush(any())
        verify(readStates, never()).save(any())
        verify(rooms, never()).broadcast(any(), any(), anyOrNull())
    }

    @Test
    fun `a document that does not exist is a refusal, not a 404 that confirms it`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.empty())

        shouldThrow<AccessDeniedException> { service.list(documentId) }
        verify(caseDetail, never()).requireVisible(any())
    }

    /**
     * A real [DefaultOidcUser], because the thing being asserted is that the service reads
     * `preferred_username` rather than `Authentication.getName()` — and with a plain token those
     * two would be the same string and the test would pass for the wrong reason.
     */
    private fun signedInAs(username: String) {
        val idToken =
            OidcIdToken
                .withTokenValue("id-token")
                .subject("f1b0a1c2-3d4e-4f56-8a7b-9c0d1e2f3a4b")
                .claim(StandardClaimNames.PREFERRED_USERNAME, username)
                .build()
        val principal = DefaultOidcUser(listOf(SimpleGrantedAuthority("ROLE_USER")), idToken)
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(principal, "n/a", principal.authorities)
    }
}
