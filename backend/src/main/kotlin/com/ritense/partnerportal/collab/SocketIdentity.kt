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
 * that opened it is gone: **a copy of the user's OAuth2 tokens, held in memory for as long as
 * their editor is open.** A scheduled task has no request and no security context, so without
 * this it could ask Valtimo nothing at all.
 *
 * Two consequences worth knowing. The refreshed client is deliberately not written back into the
 * authorized-client store — the realm's `revokeRefreshToken: false` is what makes the two
 * independent refresh paths safe side by side. And refreshing renews the user's Keycloak SSO
 * session, so an editor left open keeps them logged in past the 30-minute idle timeout.
 */
class SocketIdentity(
    val username: String,
    /** The `OAuth2AuthenticationToken` the handshake ran under; the refresh grant needs it. */
    val principal: Authentication,
    /** Read and replaced from the scheduler thread, written from the handshake thread. */
    @field:Volatile var authorizedClient: OAuth2AuthorizedClient,
)
