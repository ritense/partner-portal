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

import com.ritense.partnerportal.config.ValtimoClientConfig
import com.ritense.partnerportal.documents.DocumentSessionService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.http.HttpStatus
import org.springframework.http.server.ServerHttpRequest
import org.springframework.http.server.ServerHttpResponse
import org.springframework.http.server.ServletServerHttpRequest
import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository
import org.springframework.web.socket.WebSocketHandler
import org.springframework.web.socket.server.HandshakeInterceptor
import java.util.UUID

/**
 * Everything that has to be decided while the upgrade is still an HTTP request.
 *
 * This is the last moment a Valtimo call can borrow the user's token: the handshake runs through
 * the servlet filter chain, so `SecurityContextHolder` is populated, whereas every later callback
 * is a bare container thread. Asking "may this user see this case?" anywhere downstream would mean
 * giving the relay its own credential, which is precisely what this portal's architecture avoids.
 *
 * It is also where the socket's one CSRF-shaped hole is closed. CSRF protection, on since Phase 3,
 * covers non-GET requests — and a WebSocket handshake is a GET. The session cookie is `SameSite=Lax`,
 * which is sent on top-level navigations, so a page on another origin could open this socket with
 * the user's own session and read every keystroke in the room. Nothing but the `Origin` check below
 * stops that.
 *
 * And it is where the user's credential is *copied* out of the request, because the check has to
 * be repeatable: a socket lives for hours on the strength of one verdict, and
 * [CollabReauthorizer] re-asks every few minutes from a thread that has none of the above. See
 * [SocketIdentity] for what that copy costs.
 */
class CollabHandshakeInterceptor(
    private val sessions: DocumentSessionService,
    private val authorizedClients: OAuth2AuthorizedClientRepository,
    /** `partnerportal.public-url` — the one origin the SPA is ever served from. */
    private val allowedOrigin: String,
) : HandshakeInterceptor {
    override fun beforeHandshake(
        request: ServerHttpRequest,
        response: ServerHttpResponse,
        wsHandler: WebSocketHandler,
        attributes: MutableMap<String, Any>,
    ): Boolean {
        // Browsers always send Origin on a WebSocket handshake, so a *mismatched* one is a
        // cross-site page and is refused. An absent one is not a browser — the smoke test and the
        // integration test among them — and it still has to present a valid session cookie,
        // which no cross-site attacker can read.
        val origin = request.headers.origin
        if (origin != null && origin != allowedOrigin) {
            logger.warn { "Refusing a WebSocket handshake from origin $origin" }
            response.setStatusCode(HttpStatus.FORBIDDEN)
            return false
        }

        val documentId = documentIdOf(request.uri.path)
        if (documentId == null) {
            response.setStatusCode(HttpStatus.NOT_FOUND)
            return false
        }

        attributes[ATTR_DOCUMENT_ID] = documentId
        attributes[ATTR_USERNAME] = request.principal?.name.orEmpty()
        // Recorded rather than enforced here: a refused handshake is an opaque failed upgrade,
        // and the browser deserves a close code it can act on. YRelayHandler closes with 1008.
        attributes[ATTR_AUTHORIZED] = sessions.mayEdit(documentId)
        identityOf(request)?.let { attributes[ATTR_IDENTITY] = it }
        return true
    }

    /**
     * The user's authorized client, lifted out of the request so a scheduled thread can still
     * speak for them.
     *
     * In practice this never comes back null on a socket that was authorized: `mayEdit` above
     * called Valtimo with this very credential a line earlier, so if that worked, it is here. The
     * null branch is therefore not a tolerated gap — [CollabReauthorizer] closes a socket it
     * cannot re-ask about, which is the only answer that is not a guess.
     */
    private fun identityOf(request: ServerHttpRequest): SocketIdentity? {
        val servletRequest = (request as? ServletServerHttpRequest)?.servletRequest ?: return null
        val authentication: Authentication = SecurityContextHolder.getContext().authentication ?: return null
        val client =
            runCatching {
                authorizedClients.loadAuthorizedClient<OAuth2AuthorizedClient>(
                    ValtimoClientConfig.REGISTRATION_ID,
                    authentication,
                    servletRequest,
                )
            }.onFailure { logger.warn(it) { "Could not read the authorized client for ${authentication.name}" } }
                .getOrNull() ?: return null

        return SocketIdentity(username = authentication.name, principal = authentication, authorizedClient = client)
    }

    override fun afterHandshake(
        request: ServerHttpRequest,
        response: ServerHttpResponse,
        wsHandler: WebSocketHandler,
        exception: Exception?,
    ) = Unit

    /** `/ws/documents/{id}` — the last segment, and only if it really is a UUID. */
    private fun documentIdOf(path: String): UUID? = runCatching { UUID.fromString(path.substringAfterLast('/')) }.getOrNull()

    companion object {
        const val ATTR_DOCUMENT_ID = "pp.documentId"

        /** Kept beside [ATTR_IDENTITY] so a socket with no usable credential can still be named. */
        const val ATTR_USERNAME = "pp.username"
        const val ATTR_AUTHORIZED = "pp.authorized"
        const val ATTR_IDENTITY = "pp.identity"

        private val logger = KotlinLogging.logger {}
    }
}
