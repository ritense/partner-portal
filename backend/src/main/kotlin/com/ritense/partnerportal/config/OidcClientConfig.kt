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

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames

/**
 * The dev loop (no profile) lets Spring Boot autoconfigure the `ClientRegistrationRepository`
 * from `spring.security.oauth2.client.*` in `application.yml`: it does OIDC discovery against a
 * single `issuer-uri`, which works because the BFF runs on the host and so shares the browser's
 * view of Keycloak (`localhost:8081`).
 *
 * The containerised BFF (`demo` profile) cannot do that: it must redirect the *browser* to an
 * authorization endpoint the browser can resolve (`localhost:8081`), but it does everything else
 * itself, from inside its own container — the token endpoint and JWKS, only reachable at
 * `keycloak:8081`.
 *
 * Keycloak itself is left in the **same fully dynamic-hostname mode as Phases 1-4** (no
 * `KC_HOSTNAME`). Empirically (verified by running the full authorization-code flow end to end
 * with a curl cookie jar, logging in as a partner): for that flow, the `iss` Keycloak mints is
 * pinned to whichever host made the *front-channel* authorization request — the browser's
 * `localhost:8081` — regardless of which host later redeems the code at the token endpoint. (A
 * bare direct-access-grant token request, with no browser session behind it, resolves
 * dynamically per-request instead; that is a different code path and does not apply to login.)
 * So `issuerUri` is pinned to the same browser-facing value as `authorizationUri` below, while
 * `tokenUri`/`jwkSetUri` stay container-facing, because those are literal network calls this
 * bean makes itself, from inside its own container.
 *
 * There is deliberately **no `userInfoUri`**. Keycloak's own resource endpoints — userinfo
 * included — reject a bearer token whose `iss` does not match *that endpoint's own* dynamically
 * resolved issuer for the request that presents it: a token minted with
 * `iss=http://localhost:8081/...` (the browser's session, per above) gets
 * `invalid_token: Token verification failed` when presented to
 * `http://keycloak:8081/.../userinfo` (verified empirically — this is a second, independent
 * instance of the same two-hostname problem, internal to Keycloak itself, that `KC_HOSTNAME`
 * cannot fix without breaking valtimo-backend, below). The fix is simpler than another hostname
 * split: there is nothing `getCurrentUser` needs that the ID token does not already carry —
 * `preferred_username`/`given_name`/`family_name` come from the `profile` scope, and the
 * `organisatie` protocol mapper has `id.token.claim=true` — so leaving `userInfoUri` unset makes
 * Spring Security skip the userinfo round trip entirely and build the `OidcUser` from the ID
 * token's claims alone, which is also strictly fewer calls than the dev loop's
 * discovery-and-userinfo-fetching default makes.
 *
 * The `ClientRegistration` is built by hand rather than via `issuer-uri` + discovery for a
 * different reason again: this bean never calls `/.well-known/openid-configuration` at all, so
 * it never has to reconcile a discovery document's `issuer` field against the URI used to fetch
 * it the way `ClientRegistrations.fromIssuerLocation` would. (That reconciliation is exactly
 * what broke when `KC_HOSTNAME` + `KC_HOSTNAME_BACKCHANNEL_DYNAMIC` — the plan's originally
 * prescribed fix — was tried: valtimo-backend's own `keycloakjwt`/`keycloakapi` registrations
 * *do* go through Spring Boot's standard issuer-uri discovery against `keycloak:8081` at boot,
 * and with `KC_HOSTNAME` pinned, the `issuer` field that discovery document reports is
 * unconditionally the browser-facing value — a mismatch against the `keycloak:8081` URI used to
 * fetch it, which Spring rejects outright and Valtimo refuses to boot. See the `keycloak`
 * service's comment in `docker-compose.yaml`.)
 *
 * Defining this bean makes Spring Boot's own `ClientRegistrationRepository` autoconfiguration
 * back off (`@ConditionalOnMissingBean`), so the `issuer-uri` left in `application.yml` for the
 * dev loop is simply never used to do discovery while this profile is active.
 */
@Configuration
@Profile("demo")
class OidcClientConfig(
    @param:Value("\${partnerportal.keycloak.client-id}") private val clientId: String,
    @param:Value("\${partnerportal.keycloak.client-secret}") private val clientSecret: String,
    @param:Value("\${partnerportal.keycloak.issuer-uri}") private val issuerUri: String,
    @param:Value("\${partnerportal.keycloak.authorization-uri}") private val authorizationUri: String,
    @param:Value("\${partnerportal.keycloak.token-uri}") private val tokenUri: String,
    @param:Value("\${partnerportal.keycloak.jwk-set-uri}") private val jwkSetUri: String,
    @param:Value("\${partnerportal.public-url}") private val publicUrl: String,
) {
    @Bean
    fun clientRegistrationRepository(): ClientRegistrationRepository =
        InMemoryClientRegistrationRepository(
            ClientRegistration
                .withRegistrationId("keycloak")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("$publicUrl/login/oauth2/code/{registrationId}")
                .scope("openid", "profile", "email")
                .authorizationUri(authorizationUri)
                .tokenUri(tokenUri)
                .jwkSetUri(jwkSetUri)
                .userNameAttributeName(IdTokenClaimNames.SUB)
                .issuerUri(issuerUri)
                .clientName("Keycloak")
                .build(),
        )
}
