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

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import java.time.Instant

/**
 * The claim shapes a real Keycloak ID token arrives in. `realm_access` is a nested object rather
 * than a flat list, and it is absent from a partner's token entirely — which is the ordinary case,
 * not an error.
 */
class CurrentUserTest {
    @AfterEach
    fun tearDown() = SecurityContextHolder.clearContext()

    @Test
    fun `realm roles are read off realm_access roles`() {
        signIn(mapOf("realm_access" to mapOf("roles" to listOf("ROLE_USER", "ROLE_ZIN_COORDINATOR"))))

        CurrentUser.realmRoles() shouldBe setOf("ROLE_USER", "ROLE_ZIN_COORDINATOR")
    }

    @Test
    fun `an absent realm_access claim is an empty set`() {
        signIn(emptyMap())

        CurrentUser.realmRoles().shouldBeEmpty()
    }

    @Test
    fun `a claim that is not shaped like realm_access is an empty set rather than a failure`() {
        signIn(mapOf("realm_access" to "ROLE_USER"))

        CurrentUser.realmRoles().shouldBeEmpty()
    }

    @Test
    fun `a request with no security context has no roles`() {
        CurrentUser.realmRoles().shouldBeEmpty()
        CurrentUser.realmRolesOf(null).shouldBeEmpty()
    }

    @Test
    fun `a principal that is not an OIDC user has no roles`() {
        // The scheduler's own threads, and every test that signs in with a plain token.
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken("j.jansen@farmabv.nl", "n/a", emptyList())

        CurrentUser.realmRoles().shouldBeEmpty()
    }

    private fun signIn(claims: Map<String, Any>) {
        val token =
            OidcIdToken(
                "token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                claims + mapOf("sub" to "7f1d9b2c-0a4e-4c2a-9c62-1d7e3b4f5a60", "preferred_username" to "r.dekker@zinl.nl"),
            )
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(DefaultOidcUser(emptyList(), token, "sub"), "n/a", emptyList())
    }
}
