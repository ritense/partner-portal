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

import community.flock.wirespec.kotlin.Wirespec
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.core.type.filter.AssignableTypeFilter
import org.springframework.http.HttpMethod
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext

/**
 * Every endpoint in the Wirespec contract must get past the SecurityConfig allowlist for a
 * logged-in user. No controllers are loaded, so an allowed request ends in 404 and a forgotten
 * one in the chain's trailing denyAll 403.
 */
@SpringJUnitWebConfig(SecurityConfigAllowlistTest.Context::class)
@TestPropertySource(properties = ["partnerportal.public-url=http://localhost:3000"])
class SecurityConfigAllowlistTest {
    @Configuration
    @Import(SecurityConfig::class)
    class Context {
        @Bean
        fun clientRegistrationRepository() =
            InMemoryClientRegistrationRepository(
                ClientRegistration
                    .withRegistrationId("keycloak")
                    .clientId("partner-portal")
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri("http://localhost:3000/login/oauth2/code/keycloak")
                    .authorizationUri("http://keycloak/auth")
                    .tokenUri("http://keycloak/token")
                    .build(),
            )
    }

    @Autowired
    private lateinit var context: WebApplicationContext

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply<DefaultMockMvcBuilder>(springSecurity()).build()
    }

    @Test
    fun `every contract endpoint is allowlisted for an authenticated user`() {
        val endpoints = contractEndpoints()
        endpoints.shouldNotBeEmpty()

        endpoints.forEach { (method, path) ->
            val status = statusOf(method, path.replace(Regex("\\{[^}]+}"), "x"))
            withClue("$method $path") { status shouldNotBe 403 }
        }
    }

    @Test
    fun `a path outside the contract is denied`() {
        statusOf("GET", "/api/v1/not-in-contract") shouldBe 403
    }

    /**
     * The CSRF token rides along on every unsafe method, because the chain under test requires one
     * and would otherwise answer 403 for a reason that has nothing to do with the allowlist — the
     * contract's writes (upload, session, seed claim, version commit, comments) would all look
     * like forgotten matchers. That CSRF really is enforced is asserted where it belongs, against
     * the running stack in `scripts/smoke.sh`.
     */
    private fun statusOf(
        method: String,
        path: String,
    ): Int {
        val verb = HttpMethod.valueOf(method)
        val builder = request(verb, path).with(oauth2Login())
        if (verb != HttpMethod.GET && verb != HttpMethod.HEAD && verb != HttpMethod.OPTIONS) {
            builder.with(csrf())
        }
        return mvc
            .perform(builder)
            .andReturn()
            .response.status
    }

    private fun contractEndpoints(): List<Pair<String, String>> {
        val scanner =
            ClassPathScanningCandidateComponentProvider(false).apply {
                addIncludeFilter(AssignableTypeFilter(Wirespec.Endpoint::class.java))
            }
        return scanner
            .findCandidateComponents("com.ritense.partnerportal.api.generated.endpoint")
            .map { Class.forName("${it.beanClassName}\$Handler") }
            .map { handler ->
                val server = handler.getField("Companion").get(null) as Wirespec.Server<*, *>
                server.method to server.pathTemplate
            }
    }
}
