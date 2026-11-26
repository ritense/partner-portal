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

import io.kotest.matchers.shouldBe
import jakarta.servlet.http.Cookie
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error

class LoginFailureHandlerTest {
    private val handler = LoginFailureHandler(SecurityConfig.AUTHORIZATION_URI, SecurityConfig.FAILURE_URL)

    private val failure =
        OAuth2AuthenticationException(
            OAuth2Error("authorization_request_not_found", "This session is not holding that state", null),
        )

    private fun failOn(vararg cookies: Cookie): MockHttpServletResponse {
        val response = MockHttpServletResponse()
        handler.onAuthenticationFailure(MockHttpServletRequest().apply { setCookies(*cookies) }, response, failure)
        return response
    }

    private val MockHttpServletResponse.retriedCookie: Cookie? get() = getCookie("PP-LOGIN-RETRIED")

    /** The workaround a person performs by hand — clicking the link on Spring's page — performed for them. */
    @Test
    fun `the first failure starts the flow over`() {
        val response = failOn()

        response.redirectedUrl shouldBe "/oauth2/authorization/keycloak"
        response.retriedCookie?.maxAge shouldBe 60
        response.retriedCookie?.isHttpOnly shouldBe true
    }

    /** Bounded: a secret that is wrong is not transient, and must not bounce the browser for ever. */
    @Test
    fun `a failure that repeats stops at the error page and forgets the retry`() {
        val response = failOn(Cookie("PP-LOGIN-RETRIED", "1"))

        response.redirectedUrl shouldBe "/login?error"
        response.retriedCookie?.maxAge shouldBe 0
    }

    @Test
    fun `somebody else's cookies are not a retry`() {
        val response = failOn(Cookie("JSESSIONID", "1"), Cookie("XSRF-TOKEN", "2"))

        response.redirectedUrl shouldBe "/oauth2/authorization/keycloak"
    }
}
