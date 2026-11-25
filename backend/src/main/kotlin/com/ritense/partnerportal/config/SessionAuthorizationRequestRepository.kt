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

package com.ritense.partnerportal.config

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.web.util.WebUtils

/**
 * The authorization requests this session has in flight, keyed by their `state`.
 *
 * Spring's own `HttpSessionOAuth2AuthorizationRequestRepository` keeps exactly one, in one session
 * attribute, and a BFF whose SPA starts the flow from a 401 gets more than one for free. A cold
 * load of Dossiers fires three queries at once — the masthead's `/api/v1/me`, the side nav's badge
 * and the list itself — every one of them answers 401, and every one of them calls
 * `reauthenticate()`. The browser follows whichever navigation commits first; the session keeps
 * whichever request was saved last. Keycloak then sends the user back with a `state` that is no
 * longer in the session, Spring fails the login with `authorization_request_not_found`, and the
 * portal answers its own user with Spring's generated page: *Login with OAuth 2.0 — Invalid
 * credentials*, on `/login?error`. Clicking the link on it signs them straight in, because that is
 * one request and one callback.
 *
 * The SPA now navigates once ([api/mutator.ts]), which closes the race it causes itself. This
 * closes the rest: two tabs of the portal, or a second window opened on a stale bookmark, share
 * one session and race the same way with nothing client-side between them.
 *
 * Several pending requests is not a weaker check than one. Each `state` is still unguessable, still
 * belongs to this session alone, and is still single-use — [removeAuthorizationRequest] takes it
 * out as the callback consumes it. [MAX_PENDING] bounds what a browser can make the session hold.
 */
class SessionAuthorizationRequestRepository : AuthorizationRequestRepository<OAuth2AuthorizationRequest> {
    override fun loadAuthorizationRequest(request: HttpServletRequest): OAuth2AuthorizationRequest? {
        val state = request.stateParameter() ?: return null
        return request.getSession(false)?.let { session ->
            synchronized(WebUtils.getSessionMutex(session)) { session.pending()[state] }
        }
    }

    override fun saveAuthorizationRequest(
        authorizationRequest: OAuth2AuthorizationRequest,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ) {
        val session = request.getSession()
        synchronized(WebUtils.getSessionMutex(session)) {
            // Read, modify and write back under the session's own lock: the races this class
            // exists for are concurrent, so a read-modify-write that is not would lose the same
            // requests again, one window narrower.
            val pending = LinkedHashMap(session.pending())
            pending[authorizationRequest.state] = authorizationRequest
            while (pending.size > MAX_PENDING) pending.remove(pending.keys.first())
            session.setAttribute(ATTRIBUTE, pending)
        }
    }

    override fun removeAuthorizationRequest(
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): OAuth2AuthorizationRequest? {
        val state = request.stateParameter() ?: return null
        val session = request.getSession(false) ?: return null

        return synchronized(WebUtils.getSessionMutex(session)) {
            val pending = LinkedHashMap(session.pending())
            val removed = pending.remove(state)
            if (pending.isEmpty()) session.removeAttribute(ATTRIBUTE) else session.setAttribute(ATTRIBUTE, pending)
            removed
        }
    }

    private fun HttpServletRequest.stateParameter(): String? = getParameter(OAuth2ParameterNames.STATE)

    @Suppress("UNCHECKED_CAST")
    private fun jakarta.servlet.http.HttpSession.pending(): Map<String, OAuth2AuthorizationRequest> =
        getAttribute(ATTRIBUTE) as? Map<String, OAuth2AuthorizationRequest> ?: emptyMap()

    private companion object {
        val ATTRIBUTE: String = "${SessionAuthorizationRequestRepository::class.java.name}.AUTHORIZATION_REQUESTS"

        /** Enough for every tab a person has open, few enough to be no way to grow a session. */
        const val MAX_PENDING = 5
    }
}
