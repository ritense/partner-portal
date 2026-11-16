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

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Makes sure the browser actually receives an `XSRF-TOKEN` cookie.
 *
 * Spring Security loads the CSRF token lazily: `CsrfFilter` puts a *supplier* on the request and
 * `CookieCsrfTokenRepository` only writes the cookie when something calls `getToken()`. Nothing
 * in this app ever does — the SPA renders no server-side form — so a session that has only made
 * GETs would hold no token, and its first upload would be refused with nothing to recover from.
 * Resolving the token here, on every request, is the documented answer for a single-page app.
 *
 * It sits after `CsrfFilter` in the chain, which is where that request attribute is set.
 */
class CsrfCookieFilter : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        // Rendering the value is the point: it is what triggers the repository to save the cookie.
        (request.getAttribute(CsrfToken::class.java.name) as? CsrfToken)?.token
        filterChain.doFilter(request, response)
    }
}
