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

import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.user.OidcUser

/**
 * Who is making this request, spelled the way the rest of the system spells people.
 *
 * `Authentication.getName()` is **not** that spelling: for an OIDC login it is the `sub` claim, a
 * Keycloak UUID. Every username that means anything here is `preferred_username` — it is what
 * Valtimo's `$.participants` rule matches against, what Valtimo records as a file's `createdBy`,
 * and what the `Betrokken:` line and the presence bar show. A row written with `getName()` would
 * hold an identifier nothing else in the stack uses, and would quietly say a UUID committed a
 * version.
 */
object CurrentUser {
    /** The signed-in partner, or `unknown` on a thread with no security context (the scheduler). */
    fun username(): String {
        val authentication = SecurityContextHolder.getContext().authentication ?: return UNKNOWN
        return (authentication.principal as? OidcUser)?.preferredUsername
            ?: authentication.name
            ?: UNKNOWN
    }

    /** The Keycloak `sub`, which is what Valtimo stores as a task's assignee id. */
    fun subject(): String =
        (SecurityContextHolder.getContext().authentication?.principal as? OidcUser)?.subject
            ?: error("No OIDC session to take a subject from")

    private const val UNKNOWN = "unknown"
}
