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

package com.ritense.partnerportal.collab

import com.ritense.partnerportal.documents.persistence.PpDocument
import com.ritense.partnerportal.documents.persistence.PpDocumentRepository
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.OAuth2AccessToken
import org.springframework.web.socket.WebSocketSession
import java.time.Instant
import java.util.Optional
import java.util.UUID

/**
 * The re-check, over a room that really contains two people.
 *
 * The seam is [SocketAuthorization] — "does this credential still see this case?" — because that
 * is the one part of the pass that needs a live Valtimo and a live Keycloak to answer honestly,
 * and mocking anything nearer would stop the test exercising the thing that is actually easy to
 * get wrong: that the pass asks **once per user and not once per socket**, and that the sockets
 * it closes are only that user's.
 */
class CollabReauthorizerTest {
    private val documentId: UUID = UUID.fromString("7dd2f1cd-0f37-4fa3-9d6e-8a1c0b4b2f10")
    private val caseId: UUID = UUID.fromString("f4e7dbb1-9b60-4b4b-8a01-9f0f2a2d3c44")

    private val documents: PpDocumentRepository = mock()
    private val authorization: SocketAuthorization = mock()
    private val rooms = DocumentRoomRegistry()
    private val reauthorizer = CollabReauthorizer(rooms, documents, authorization)

    @Test
    fun `the lapsed user's sockets are closed with 1008 and everybody else keeps typing`() {
        givenTheDocumentExists()

        // Two tabs for the partner who has just been removed from the case, one for the colleague
        // who has not. Two tabs matter: the pass must ask Valtimo about a *user*, not a socket.
        val lapsedA = socketOf("j.jansen@farmabv.nl")
        val lapsedB = socketOf("j.jansen@farmabv.nl")
        val staying = socketOf("m.devries@neurologie.nl")

        whenever(authorization.check(any(), any())).thenAnswer { invocation ->
            if ((invocation.arguments[0] as SocketIdentity).username == "j.jansen@farmabv.nl") {
                SocketVerdict.DENIED
            } else {
                SocketVerdict.ALLOWED
            }
        }

        reauthorizer.reauthorizeOpenSockets()

        verify(lapsedA).close(YRelayHandler.DENIED)
        verify(lapsedB).close(YRelayHandler.DENIED)
        verify(staying, never()).close(any())

        // One call per distinct user: two for the two people in the room, not three for the three
        // sockets. Valtimo is the thing this pass is not allowed to be expensive against.
        verify(authorization, times(2)).check(any(), any())
    }

    @Test
    fun `nobody is disturbed while everybody still has access`() {
        givenTheDocumentExists()
        val a = socketOf("j.jansen@farmabv.nl")
        val b = socketOf("m.devries@neurologie.nl")
        whenever(authorization.check(any(), any())).thenReturn(SocketVerdict.ALLOWED)

        reauthorizer.reauthorizeOpenSockets()

        verify(a, never()).close(any())
        verify(b, never()).close(any())
    }

    @Test
    fun `an unprovable user is told to sign in again, not that they were refused`() {
        givenTheDocumentExists()
        val expired = socketOf("j.jansen@farmabv.nl")
        whenever(authorization.check(any(), any())).thenReturn(SocketVerdict.UNPROVABLE)

        reauthorizer.reauthorizeOpenSockets()

        // 4401, not 1008. Nothing here says this partner is off the case — only that the portal
        // has stopped being able to ask, which is a round trip through Keycloak, not a refusal.
        verify(expired).close(YRelayHandler.EXPIRED)
    }

    @Test
    fun `a socket whose handshake captured no credential is closed rather than trusted`() {
        givenTheDocumentExists()
        val unprovable = socketOf(username = "p.willems@hoofdpijnvereniging.nl", withCredential = false)

        reauthorizer.reauthorizeOpenSockets()

        verify(unprovable).close(YRelayHandler.EXPIRED)
        // It is never even asked about: there is nothing to ask with.
        verify(authorization, never()).check(any(), any())
    }

    @Test
    fun `a room whose document has been deleted is closed, not left open`() {
        whenever(documents.findById(documentId)).thenReturn(Optional.empty())
        val orphan = socketOf("j.jansen@farmabv.nl")

        reauthorizer.reauthorizeOpenSockets()

        verify(orphan).close(YRelayHandler.DENIED)
        verify(authorization, never()).check(any(), any())
    }

    private fun givenTheDocumentExists() {
        whenever(documents.findById(documentId)).thenReturn(
            Optional.of(
                PpDocument(
                    id = documentId,
                    caseId = caseId,
                    valtimoResourceId = "b629bd8b-6696-4dc8-b749-01d76f174424",
                    createdBy = "j.jansen@farmabv.nl",
                    createdOn = Instant.parse("2026-11-16T10:00:00Z"),
                ),
            ),
        )
    }

    /** A socket as the handshake leaves it: an identity in the attributes, and nothing else. */
    private fun socketOf(
        username: String,
        withCredential: Boolean = true,
    ): WebSocketSession {
        val session: WebSocketSession = mock()
        val attributes =
            mutableMapOf<String, Any>(
                CollabHandshakeInterceptor.ATTR_DOCUMENT_ID to documentId,
                CollabHandshakeInterceptor.ATTR_USERNAME to username,
                CollabHandshakeInterceptor.ATTR_AUTHORIZED to true,
            )
        if (withCredential) {
            attributes[CollabHandshakeInterceptor.ATTR_IDENTITY] = identityOf(username)
        }
        whenever(session.attributes).thenReturn(attributes)
        whenever(session.id).thenReturn(UUID.randomUUID().toString())
        rooms.join(documentId, session)
        return session
    }

    private fun identityOf(username: String) =
        SocketIdentity(
            username = username,
            principal = TestingAuthenticationToken(username, "n/a"),
            authorizedClient =
                OAuth2AuthorizedClient(
                    CLIENT_REGISTRATION,
                    username,
                    OAuth2AccessToken(
                        OAuth2AccessToken.TokenType.BEARER,
                        "a-token-for-$username",
                        Instant.now(),
                        Instant.now().plusSeconds(300),
                    ),
                ),
        )

    private companion object {
        private val CLIENT_REGISTRATION: ClientRegistration =
            ClientRegistration
                .withRegistrationId("keycloak")
                .clientId("partner-portal")
                .clientSecret("secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://localhost:3000/login/oauth2/code/keycloak")
                .authorizationUri("http://localhost:8081/auth/realms/valtimo/protocol/openid-connect/auth")
                .tokenUri("http://localhost:8081/auth/realms/valtimo/protocol/openid-connect/token")
                .build()
    }
}
