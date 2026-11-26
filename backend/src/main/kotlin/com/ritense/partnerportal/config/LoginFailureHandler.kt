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

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.http.Cookie
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.AuthenticationException
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.web.authentication.AuthenticationFailureHandler

/**
 * A sign-in that fails is tried once more, and says what went wrong.
 *
 * Spring's default lands on `/login?error`, where the generated login page offers *Login with
 * OAuth 2.0 — Invalid credentials* and a link to the provider. Two things are wrong with that as
 * the portal's answer. It is a lie by omission: the page prints "Invalid credentials" for every
 * `OAuth2AuthenticationException` there is, so a lost authorization request, a code redeemed
 * twice, an expired session and a genuinely wrong password all read the same, and nothing is
 * written to the log either. And clicking that link signs the person straight in — which makes the
 * page a dead end whose workaround the portal could have performed itself.
 *
 * So: log the real [OAuth2Error] at WARN, and start the flow over once. The retry is marked with a
 * short-lived cookie rather than trusted to be rare, so a failure that is *not* transient — a
 * client secret that is wrong, a realm that is gone — costs one extra round trip and then stops at
 * the same page it would have stopped at, instead of bouncing the browser between portal and
 * Keycloak for ever.
 */
class LoginFailureHandler(
    private val authorizationUri: String,
    private val failureUrl: String,
) : AuthenticationFailureHandler {
    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        val error = (exception as? OAuth2AuthenticationException)?.error
        val retried = request.cookies?.any { it.name == RETRIED && it.value == "1" } == true

        logger.warn {
            "Sign-in failed: ${error?.errorCode ?: exception.javaClass.simpleName}" +
                (error?.description?.let { " ($it)" } ?: "") +
                if (retried) " — already retried, answering $failureUrl" else " — starting the flow once more"
        }

        if (retried) {
            response.addCookie(retryCookie(value = "", maxAge = 0))
            response.sendRedirect(failureUrl)
        } else {
            response.addCookie(retryCookie(value = "1", maxAge = RETRY_WINDOW_SECONDS))
            response.sendRedirect(authorizationUri)
        }
    }

    /** Not readable by script and not sent cross-site: it says nothing, but it is still ours. */
    private fun retryCookie(
        value: String,
        maxAge: Int,
    ) = Cookie(RETRIED, value).apply {
        path = "/"
        isHttpOnly = true
        this.maxAge = maxAge
        setAttribute("SameSite", "Lax")
    }

    private companion object {
        const val RETRIED = "PP-LOGIN-RETRIED"

        /** One minute: long enough to cover the retry, short enough that the next sign-in is clean. */
        const val RETRY_WINDOW_SECONDS = 60

        private val logger = KotlinLogging.logger {}
    }
}
