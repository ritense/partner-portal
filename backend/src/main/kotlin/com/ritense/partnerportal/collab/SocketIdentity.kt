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

import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient

/**
 * Who opened a socket, and the credential that can still ask Valtimo about them once the request
 * that opened it is long gone.
 *
 * This is the piece that makes a scheduled re-authorization possible at all, and it is worth
 * being blunt about what it is: **a copy of the user's OAuth2 tokens, held in memory for as long
 * as their editor is open.** Everywhere else in this portal the access token lives only in the
 * OAuth2 authorized-client store and is reached through `SecurityContextHolder` on a request
 * thread. A scheduled task has no request and no security context, so without this it could ask
 * Valtimo nothing at all — and the alternatives are worse: a service account with enough rights
 * to answer questions about other people's cases, or re-deriving Valtimo's `$.participants` rule
 * inside the portal, which is not the same check and would drift from it silently.
 *
 * The cost, stated rather than hidden:
 *
 * - The tokens outlive the HTTP request and are only as safe as this process's heap. They are
 *   never written down and never leave the JVM except as a bearer header to Valtimo.
 * - [authorizedClient] is replaced in place when [SocketAuthorization] refreshes it, so the
 *   socket's credential tracks the user forward. The refreshed client is deliberately *not*
 *   written back into the authorized-client store: the background pass is a reader of the user's
 *   session, not an author of it. The realm's `revokeRefreshToken: false` is what makes the two
 *   independent refresh paths safe to run side by side.
 * - Refreshing also renews the user's Keycloak SSO session, so an editor left open keeps someone
 *   logged in past the 30-minute idle timeout. That is the behaviour an open editor should have,
 *   but it is a behaviour, not an accident.
 */
class SocketIdentity(
    val username: String,
    /** The `OAuth2AuthenticationToken` the handshake ran under; the refresh grant needs it. */
    val principal: Authentication,
    /** Read and replaced from the scheduler thread, written from the handshake thread. */
    @field:Volatile var authorizedClient: OAuth2AuthorizedClient,
)
