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
 * single `issuer-uri`.
 *
 * The containerised BFF (`demo` profile) uses this bean instead, and points it at **the same
 * single host the browser uses**, `localhost:8081` — all four URIs below, not just the two the
 * browser navigates to.
 *
 * That is the fix for a bug worth stating plainly. These four used to name two hosts:
 * `localhost:8081` for `issuerUri`/`authorizationUri`, `keycloak:8081` for `tokenUri`/`jwkSetUri`,
 * on the reasoning that the browser cannot resolve a Docker service name and this container
 * cannot resolve the browser's. Both halves of that are true and the conclusion was still wrong,
 * because Keycloak runs in dynamic-hostname mode: it stamps `iss` with the host that made the
 * front-channel request and then refuses any token whose `iss` is not the issuer it resolves for
 * the request presenting it. The authorization-code exchange survived that (there is no incoming
 * token to check). The *refresh* did not:
 *
 *     invalid_grant: Invalid token issuer. Expected 'http://keycloak:8081/auth/realms/valtimo'
 *
 * so every session died the first time its 300s access token needed renewing — from 240s, once
 * Spring's 60s clock skew is allowed for. Far enough in to be missed by a smoke test that
 * finishes in under a minute, and exactly far enough in to ruin a demo.
 *
 * `localhost:8081` is not a fiction in this container: `entrypoint.sh` forwards 127.0.0.1:8081 to
 * Keycloak (`KEYCLOAK_BACKCHANNEL_UPSTREAM`). So this bean names one Keycloak once, sends the
 * same `Host` the browser sent, and gets back tokens Keycloak will still recognise as its own
 * four minutes later. Keycloak's own hostname is left alone, which it has to be —
 * `docker-compose.yaml` has the long version of why pinning it breaks valtimo-backend's boot,
 * and why pinning it to a third name both sides resolve breaks `scripts/smoke.sh` instead.
 *
 * There is still deliberately **no `userInfoUri`**, now purely as an economy rather than a
 * workaround. There is nothing `getCurrentUser` needs that the ID token does not already carry —
 * `preferred_username`/`given_name`/`family_name` come from the `profile` scope, and the
 * `organisatie` protocol mapper has `id.token.claim=true` — so leaving it unset makes Spring
 * Security skip the round trip and build the `OidcUser` from the ID token's claims alone.
 * (It used to be a necessity too: Keycloak's userinfo endpoint rejected a `localhost:8081`-issued
 * token presented at `keycloak:8081` with `invalid_token: Token verification failed` — the same
 * mismatch one endpoint over. Going through the forwarder it would now work. There is still no
 * reason to make the call.)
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
                // Discovery would have supplied this. Built by hand there is no metadata map, and
                // OidcClientInitiatedLogoutSuccessHandler answers a missing end_session_endpoint by
                // redirecting home instead of failing: the portal session ends, Keycloak's does not,
                // and the next page load signs the same person straight back in.
                .providerConfigurationMetadata(
                    mapOf("end_session_endpoint" to "$issuerUri/protocol/openid-connect/logout"),
                ).clientName("Keycloak")
                .build(),
        )
}
