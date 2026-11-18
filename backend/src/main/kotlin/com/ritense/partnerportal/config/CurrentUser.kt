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

import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.user.OidcUser

/**
 * Who is making this request, spelled the way the rest of the stack spells people.
 * `Authentication.getName()` is not that spelling: for an OIDC login it is the `sub` claim, a
 * Keycloak UUID. Every username that means anything here — what `$.participants` matches, what
 * Valtimo records as `createdBy` — is `preferred_username`.
 */
object CurrentUser {
    /** The signed-in partner, or `unknown` on a thread with no security context (the scheduler). */
    fun username(): String = usernameOf(SecurityContextHolder.getContext().authentication)

    fun usernameOf(authentication: Authentication?): String =
        (authentication?.principal as? OidcUser)?.preferredUsername
            ?: authentication?.name
            ?: UNKNOWN

    fun realmRoles(): Set<String> = realmRolesOf(SecurityContextHolder.getContext().authentication)

    /** Off the ID token, which needs a second Keycloak mapper: the stock one writes the access token. */
    fun realmRolesOf(authentication: Authentication?): Set<String> {
        val realmAccess = (authentication?.principal as? OidcUser)?.claims?.get(REALM_ACCESS) as? Map<*, *> ?: return emptySet()
        val roles = realmAccess[ROLES] as? Collection<*> ?: return emptySet()
        return roles.filterIsInstance<String>().toSet()
    }

    /** The Keycloak `sub`, which is what Valtimo stores as a task's assignee id. */
    fun subject(): String =
        (SecurityContextHolder.getContext().authentication?.principal as? OidcUser)?.subject
            ?: error("No OIDC session to take a subject from")

    private const val UNKNOWN = "unknown"
    private const val REALM_ACCESS = "realm_access"
    private const val ROLES = "roles"
}
