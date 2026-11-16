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

import com.ritense.partnerportal.valtimo.ValtimoClient
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.http.HttpStatus
import org.springframework.security.oauth2.client.OAuth2AuthorizationContext
import org.springframework.security.oauth2.client.RefreshTokenOAuth2AuthorizedClientProvider
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClientResponseException
import java.time.Instant

/**
 * "May the person on the other end of this socket still see this case?", asked long after the
 * request that opened it ended.
 *
 * The handshake answers this question through [com.ritense.partnerportal.cases.CaseDetailService]
 * — `searchCases()`, Valtimo's PBAC applied in SQL, absence is the denial. This asks the same
 * question of the same endpoint with the same user's token, and that sameness is the whole point:
 * anything else would be a second access-control model shadowing the first, drifting from it the
 * first time Valtimo's rule changed.
 *
 * What it cannot reuse is *how the token is found*. Three ways out of that were available and two
 * of them are wrong:
 *
 * - **A client-credentials service token.** Valtimo answers PBAC for the token's own user, so a
 *   service account could only answer this by being granted enough rights to read other people's
 *   cases, and the portal would then have to re-implement `$.participants list_contains` itself.
 *   That is a different check that happens to agree today — the thing this codebase set out not
 *   to do.
 * - **Trusting the handshake and never asking again.** The cheapest, and the gap this phase
 *   exists to close.
 * - **The user's own token, carried on the socket and refreshed when it lapses.** Chosen. What it
 *   costs is set out on [SocketIdentity]; in short, the portal holds a copy of the user's tokens
 *   in memory for as long as their editor is open, and refreshing them keeps their Keycloak
 *   session alive. Keycloak's access tokens live five minutes and the re-check runs every five,
 *   so the refresh is not an edge case — it is the normal path.
 */
@Component
class SocketAuthorization(
    private val valtimo: ValtimoClient,
) {
    /**
     * Stateless and thread-safe; it holds only a token-response client and a clock, and the
     * authorized client it works on is passed in. Constructed here rather than injected because
     * nothing else in the app refreshes outside a request.
     */
    private val refresh = RefreshTokenOAuth2AuthorizedClientProvider()

    fun check(
        identity: SocketIdentity,
        caseId: String,
    ): SocketVerdict {
        val token = bearer(identity) ?: return SocketVerdict.UNPROVABLE

        return try {
            if (valtimo.searchCasesAs(token).any { it.id == caseId }) {
                SocketVerdict.ALLOWED
            } else {
                SocketVerdict.DENIED
            }
        } catch (refused: RestClientResponseException) {
            // Note that an ordinary PBAC denial is *not* this: the search is filtered in SQL, so
            // losing access to a case shows up as its absence from the result above. Reaching
            // here means Valtimo rejected the credential itself.
            if (refused.statusCode.value() in UNAUTHENTICATED_STATUSES) {
                logger.info { "Valtimo rejected ${identity.username}'s token on case $caseId: ${refused.statusCode}" }
                SocketVerdict.UNPROVABLE
            } else {
                unreachable(identity, caseId, refused)
            }
        } catch (unavailable: Exception) {
            unreachable(identity, caseId, unavailable)
        }
    }

    /**
     * A Valtimo that cannot be reached has not denied anybody, and closing every open editor in
     * the building because one call timed out would be a worse failure than the one this guards
     * against. The socket survives to the next pass, the reason is logged at WARN rather than
     * swallowed, and the backstop still holds: `Versie vastleggen` goes through Valtimo, where
     * PBAC is applied in SQL, so nothing a lapsed user typed can reach the system of record.
     */
    private fun unreachable(
        identity: SocketIdentity,
        caseId: String,
        cause: Exception,
    ): SocketVerdict {
        logger.warn(cause) { "Could not re-check ${identity.username} on case $caseId; leaving the socket open" }
        return SocketVerdict.ALLOWED
    }

    /**
     * The access token to ask with, refreshed in place if Keycloak has aged it out.
     *
     * Null means the portal can no longer speak for this user — a refresh that Keycloak refused,
     * or a credential that never carried a refresh token. That is not a denial and must not be
     * reported as one: it says nothing about whether they are still on the case, only that we
     * have stopped being able to ask. The caller turns it into "re-authenticate", which is the
     * same answer the SPA already gives a 401.
     */
    private fun bearer(identity: SocketIdentity): String? {
        val context =
            OAuth2AuthorizationContext
                .withAuthorizedClient(identity.authorizedClient)
                .principal(identity.principal)
                .build()

        // Returns null when the access token is still valid *or* when there is no refresh token
        // to use — which is why expiry is checked below rather than inferred from this.
        runCatching { refresh.authorize(context) }
            .onFailure { logger.info(it) { "Could not refresh ${identity.username}'s token" } }
            .getOrNull()
            ?.let { identity.authorizedClient = it }

        val accessToken = identity.authorizedClient.accessToken
        val expiresAt = accessToken.expiresAt
        if (expiresAt != null && Instant.now().isAfter(expiresAt)) {
            logger.info { "${identity.username}'s access token expired at $expiresAt and could not be renewed" }
            return null
        }
        return accessToken.tokenValue
    }

    private companion object {
        private val UNAUTHENTICATED_STATUSES = setOf(HttpStatus.UNAUTHORIZED.value(), HttpStatus.FORBIDDEN.value())
        private val logger = KotlinLogging.logger {}
    }
}

/**
 * The three answers, and the reason this is not a boolean.
 *
 * "No" and "I can no longer ask" are different facts about different things, and collapsing them
 * would tell a user who was merely logged out that they had lost access to a document — and would
 * leave them staring at that sentence instead of logging back in. The portal already draws this
 * line everywhere else: a 403 is a refusal, a 401 is a round trip through Keycloak.
 */
enum class SocketVerdict {
    ALLOWED,

    /** Valtimo no longer returns this case for this user: they are off the case. */
    DENIED,

    /**
     * The portal cannot speak for this user any more — the access token has expired and the
     * refresh was refused. Says nothing about the case; the answer is to re-authenticate.
     */
    UNPROVABLE,
}
