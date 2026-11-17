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

import com.ritense.partnerportal.config.CurrentUser
import com.ritense.partnerportal.documents.persistence.PpRoom
import com.ritense.partnerportal.forms.FormAccess
import com.ritense.partnerportal.forms.RoomAccessService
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
 * request that opened it ended. The same `searchCases()` predicate as the handshake and as every
 * REST read, asked with the user's own token rather than a service account's — the cost of
 * carrying which is set out on [SocketIdentity]. Access tokens live five minutes and the re-check
 * runs every five, so the refresh is the normal path rather than an edge case.
 */
@Component
class SocketAuthorization(
    private val valtimo: ValtimoClient,
    private val access: RoomAccessService,
) {
    private val refresh = RefreshTokenOAuth2AuthorizedClientProvider()

    /**
     * Two nested questions, both answered as one verdict: the case, which every room asks, and
     * then the compartment, which only a form room has. A `behandelaar` change costs someone a
     * section without costing them the case, and that is still a denial of this socket.
     */
    fun check(
        identity: SocketIdentity,
        room: PpRoom,
    ): SocketVerdict {
        val caseId = room.caseId.toString()
        val token = bearer(identity) ?: return SocketVerdict.UNPROVABLE

        return try {
            val case = valtimo.searchCasesAs(token).firstOrNull { it.id == caseId } ?: return SocketVerdict.DENIED
            val username = CurrentUser.usernameOf(identity.principal)
            if (access.recheck(room, case, username, CurrentUser.realmRolesOf(identity.principal), token) == FormAccess.NONE) {
                SocketVerdict.DENIED
            } else {
                SocketVerdict.ALLOWED
            }
        } catch (refused: RestClientResponseException) {
            // Not an ordinary PBAC denial: that is filtered in SQL and shows up as absence from
            // the result above. Reaching here means Valtimo rejected the credential itself.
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

    /** A Valtimo that cannot be reached has denied nobody, so the socket survives to the next pass. */
    private fun unreachable(
        identity: SocketIdentity,
        caseId: String,
        cause: Exception,
    ): SocketVerdict {
        logger.warn(cause) { "Could not re-check ${identity.username} on case $caseId; leaving the socket open" }
        return SocketVerdict.ALLOWED
    }

    /**
     * The access token to ask with, refreshed in place if Keycloak has aged it out. Null means the
     * portal can no longer speak for this user, which is not a denial.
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
 * Not a boolean, because "no" and "I can no longer ask" are different facts: collapsing them would
 * tell a user who was merely logged out that they had lost access to the document.
 */
enum class SocketVerdict {
    ALLOWED,

    /** Valtimo no longer returns this case for this user: they are off the case. */
    DENIED,

    /** The access token expired and the refresh was refused. Says nothing about the case. */
    UNPROVABLE,
}
