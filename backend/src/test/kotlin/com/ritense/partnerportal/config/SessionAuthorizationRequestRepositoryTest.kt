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

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest

class SessionAuthorizationRequestRepositoryTest {
    private val repository = SessionAuthorizationRequestRepository()
    private val response = MockHttpServletResponse()

    /** One session, shared by every request below, as a browser would have. */
    private val browserSession = MockHttpServletRequest().session!!

    private fun requestOf(state: String) =
        OAuth2AuthorizationRequest
            .authorizationCode()
            .authorizationUri("http://localhost:8081/auth/realms/valtimo/protocol/openid-connect/auth")
            .clientId("partner-portal")
            .redirectUri("http://localhost:3000/login/oauth2/code/keycloak")
            .state(state)
            .build()

    /** The authorization endpoint saves; the callback carries the state back as a query parameter. */
    private fun save(state: String) =
        repository.saveAuthorizationRequest(requestOf(state), MockHttpServletRequest().withSession(), response)

    private fun callbackFor(state: String) = MockHttpServletRequest().withSession().apply { setParameter("state", state) }

    private fun MockHttpServletRequest.withSession(): MockHttpServletRequest = apply { setSession(browserSession) }

    /**
     * The sign-in this class exists for: three queries answered 401 at once, so three requests were
     * saved before the browser left, and the one it left with has to still be there when it returns.
     */
    @Test
    fun `a request is still there after later ones were saved beside it`() {
        save("first")
        save("second")
        save("third")

        repository.loadAuthorizationRequest(callbackFor("first"))?.state shouldBe "first"
        repository.loadAuthorizationRequest(callbackFor("third"))?.state shouldBe "third"
    }

    @Test
    fun `a state nobody saved is not a request`() {
        save("first")

        repository.loadAuthorizationRequest(callbackFor("elsewhere")).shouldBeNull()
        repository.loadAuthorizationRequest(MockHttpServletRequest().withSession()).shouldBeNull()
    }

    @Test
    fun `a consumed request is used once and gone`() {
        save("first")
        save("second")

        repository.removeAuthorizationRequest(callbackFor("first"), response)?.state shouldBe "first"
        repository.removeAuthorizationRequest(callbackFor("first"), response).shouldBeNull()
        repository.loadAuthorizationRequest(callbackFor("second"))?.state shouldBe "second"
    }

    /** Bounded: a browser cannot grow one session by starting the flow over and over. */
    @Test
    fun `only the most recent few are kept`() {
        (1..7).forEach { save("state-$it") }

        repository.loadAuthorizationRequest(callbackFor("state-1")).shouldBeNull()
        repository.loadAuthorizationRequest(callbackFor("state-2")).shouldBeNull()
        repository.loadAuthorizationRequest(callbackFor("state-3"))?.state shouldBe "state-3"
        repository.loadAuthorizationRequest(callbackFor("state-7"))?.state shouldBe "state-7"
    }

    @Test
    fun `a session that never started a flow answers nothing`() {
        repository.loadAuthorizationRequest(MockHttpServletRequest().apply { setParameter("state", "first") }).shouldBeNull()
        repository
            .removeAuthorizationRequest(MockHttpServletRequest().apply { setParameter("state", "first") }, response)
            .shouldBeNull()
    }
}
