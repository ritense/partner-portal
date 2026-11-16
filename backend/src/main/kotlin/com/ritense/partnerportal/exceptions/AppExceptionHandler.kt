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

package com.ritense.partnerportal.exceptions

import com.ritense.partnerportal.api.generated.model.ErrorResponseDto
import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.oauth2.client.ClientAuthorizationException
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.client.RestClientResponseException

/**
 * Translates Valtimo's status straight through the BFF: a 403 from Valtimo is the PP's 403.
 * Valtimo raises thrown failures (403 PBAC, 404, 409 optimistic lock) as RFC 7807 problem
 * documents — this reads the `detail` field off that body where present — and every non-2xx
 * response is always rendered as the Wirespec-advertised `ErrorResponseDto { message }` shape,
 * which is what the frontend's `customFetch` unwraps.
 *
 * The slice only reads, so only this thrown-failure branch can fire; Valtimo's other idiom
 * (business failures as 200/400 with an `errors` array in the body, see [ValtimoFailure]) applies
 * only to the form/process-document endpoints a later plan adds.
 */
@ControllerAdvice
class AppExceptionHandler {
    @ExceptionHandler(RestClientResponseException::class)
    fun handleValtimoFailure(exception: RestClientResponseException): ResponseEntity<ErrorResponseDto> {
        val status = HttpStatus.resolve(exception.statusCode.value()) ?: HttpStatus.BAD_GATEWAY
        if (status.is5xxServerError) {
            logger.error(exception) { "Valtimo responded ${exception.statusCode}" }
        } else {
            logger.warn { "Valtimo responded ${exception.statusCode}: ${exception.message}" }
        }
        return ResponseEntity
            .status(status)
            .body(ErrorResponseDto(message = problemDetail(exception) ?: "Valtimo request failed"))
    }

    /**
     * A 403 raised by this app's own Spring Security filter chain (not by Valtimo) — none of the
     * read endpoints in this slice trigger one today, since every authenticated user is
     * authorized, but the handler is kept so a future role check fails the same way Valtimo's own
     * denials do.
     */
    @ExceptionHandler(AccessDeniedException::class)
    fun handleAccessDenied(): ResponseEntity<ErrorResponseDto> =
        ResponseEntity.status(HttpStatus.FORBIDDEN).body(ErrorResponseDto(message = "Forbidden"))

    /**
     * The session outlived its authorization: Keycloak's SSO session hit `ssoSessionIdleTimeout`
     * (30 minutes in the demo realm), so the refresh token died with it and the access token can
     * no longer be renewed. Spring raises this from the client manager, deep inside a Valtimo call.
     *
     * It must answer **401**, not 500. The SPA re-authenticates on a 401 and only on a 401 — a 500
     * leaves a logged-out user staring at a page that never loads, which is exactly what happens
     * to a demo laptop left idle between the rehearsal and the room.
     *
     * The session is invalidated first so the next request starts a clean authorization-code flow
     * rather than reusing a half-dead one.
     */
    @ExceptionHandler(ClientAuthorizationException::class)
    fun handleAuthorizationExpired(
        exception: ClientAuthorizationException,
        request: HttpServletRequest,
    ): ResponseEntity<ErrorResponseDto> {
        logger.info { "Authorization lapsed (${exception.error.errorCode}); session invalidated" }
        request.getSession(false)?.invalidate()
        return ResponseEntity
            .status(HttpStatus.UNAUTHORIZED)
            .body(ErrorResponseDto(message = "Authorization expired"))
    }

    /**
     * A single-case lookup resolved nothing the partner may see. Answered as a neutral 404 with no
     * hint of whether the case exists — the same guarantee the list gives by simply not returning
     * the row. Never a 403, which would confirm the case is real.
     */
    @ExceptionHandler(CaseNotFoundException::class)
    fun handleCaseNotFound(exception: CaseNotFoundException): ResponseEntity<ErrorResponseDto> {
        logger.info { "Case not found or not accessible: ${exception.caseId}" }
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ErrorResponseDto(message = "Case not found"))
    }

    @ExceptionHandler(Exception::class)
    fun handleUnexpected(exception: Exception): ResponseEntity<ErrorResponseDto> {
        logger.error(exception) { "Unexpected error" }
        return ResponseEntity.internalServerError().body(ErrorResponseDto(message = "Unexpected error"))
    }

    private fun problemDetail(exception: RestClientResponseException): String? =
        exception.responseBodyAsString
            .takeIf { it.isNotBlank() }
            ?.let { DETAIL_PATTERN.find(it)?.groupValues?.get(1) }

    companion object {
        private val logger = KotlinLogging.logger {}
        private val DETAIL_PATTERN = Regex(""""detail"\s*:\s*"((?:[^"\\]|\\.)*)"""")
    }
}
