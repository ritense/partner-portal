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
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizedClientManager
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor
import org.springframework.web.client.RestClient
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.http.HttpClient

@Configuration
class ValtimoClientConfig {
    /**
     * Attaches the *end user's* access token to every Valtimo call, server-side, and refreshes it
     * when it lapses. The browser never holds a token. Because Valtimo validates signature and
     * expiry only — no issuer, no audience (grepped: zero validators in the backend) — the same
     * access token works against it unchanged; no RFC 8693 token exchange is needed.
     *
     * [OAuth2ClientHttpRequestInterceptor]'s default `principalResolver` is
     * `SecurityContextHolderPrincipalResolver` (verified by inspecting Spring Security 7.1.0's
     * class file: the no-arg constructor path installs it directly), so it resolves the
     * authenticated principal from `SecurityContextHolder` without any extra wiring. The suspend
     * Wirespec handlers in this app run on the servlet request thread (the existing
     * `exchange-rebuild` scaffold already reads `SecurityContextHolder` from inside its own
     * suspend controller functions), so the thread-local security context is present when this
     * interceptor fires. No manual fallback was needed.
     */
    @Bean
    fun valtimoRestClient(
        builder: RestClient.Builder,
        authorizedClientManager: OAuth2AuthorizedClientManager,
        @Value("\${partnerportal.valtimo.base-url}") baseUrl: String,
    ): RestClient {
        val interceptor = OAuth2ClientHttpRequestInterceptor(authorizedClientManager)
        interceptor.setClientRegistrationIdResolver { _ -> REGISTRATION_ID }
        return builder.baseUrl(baseUrl).requestInterceptor(interceptor).build()
    }

    /**
     * The same Valtimo, asked from a thread that has no security context: the scheduled
     * re-authorization of open editor sockets.
     *
     * [valtimoRestClient] cannot serve that call. Its interceptor resolves the principal from
     * `SecurityContextHolder`, which is empty on a scheduler thread, and the authorized-client
     * store it reads is reached through the servlet request. So this client has the base URL and
     * nothing else, and the one caller that uses it — `ValtimoClient.searchCasesAs` — supplies
     * the bearer token itself, out of the credential the handshake copied onto the socket. There
     * is no second identity here and no service account: it is still the user's own token, asked
     * on the user's own behalf, which is the only way the answer means the same thing as the one
     * the handshake got.
     */
    @Bean
    fun valtimoBackgroundRestClient(
        builder: RestClient.Builder,
        @Value("\${partnerportal.valtimo.base-url}") baseUrl: String,
    ): RestClient = builder.baseUrl(baseUrl).build()

    /**
     * For the second hop of a download: the pre-signed URL Valtimo mints, fetched server-side.
     *
     * Deliberately bare — no base URL, no interceptor, no credential. The URL already carries
     * its own SigV4 signature in the query string, and sending an `Authorization` header
     * alongside it is how an S3 implementation decides a request has two conflicting auth
     * mechanisms. The portal holds no bucket credentials and never will; see [ValtimoClient].
     *
     * One operational note: the URL names the object store by its compose service name, because
     * the signature covers the Host header and so the URL cannot be re-pointed. Inside the
     * network that resolves. On the host (the dev loop) it does not, so `connect-to` sends the
     * request to the published port as if that were an HTTP proxy: the URL and its Host stay
     * untouched, only the TCP connection moves — the JVM equivalent of the scripts' `curl
     * --resolve`.
     */
    @Bean
    fun objectStoreRestClient(
        builder: RestClient.Builder,
        @Value("\${partnerportal.object-store.connect-to:}") connectTo: String,
    ): RestClient {
        if (connectTo.isBlank()) return builder.build()
        val (host, port) = connectTo.split(":", limit = 2)
        val http = HttpClient.newBuilder().proxy(ProxySelector.of(InetSocketAddress(host, port.toInt()))).build()
        return builder.requestFactory(JdkClientHttpRequestFactory(http)).build()
    }

    @Bean
    fun authorizedClientManager(
        clients: ClientRegistrationRepository,
        authorizedClients: OAuth2AuthorizedClientRepository,
    ): OAuth2AuthorizedClientManager =
        DefaultOAuth2AuthorizedClientManager(clients, authorizedClients).apply {
            setAuthorizedClientProvider(
                OAuth2AuthorizedClientProviderBuilder
                    .builder()
                    .authorizationCode()
                    .refreshToken()
                    .build(),
            )
        }

    companion object {
        /**
         * The one OIDC registration this app has. Named here rather than spelled as a literal in
         * three places, because the WebSocket handshake now loads an authorized client by it too
         * and a typo there would fail closed and silently.
         */
        const val REGISTRATION_ID = "keycloak"
    }
}
