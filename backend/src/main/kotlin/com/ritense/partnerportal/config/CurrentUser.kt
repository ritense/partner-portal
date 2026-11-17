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

    /**
     * The same spelling for an `Authentication` carried somewhere else — a socket's captured
     * identity, re-asked about from the scheduler long after its request thread ended.
     */
    fun usernameOf(authentication: Authentication?): String =
        (authentication?.principal as? OidcUser)?.preferredUsername
            ?: authentication?.name
            ?: UNKNOWN

    private const val UNKNOWN = "unknown"
}
