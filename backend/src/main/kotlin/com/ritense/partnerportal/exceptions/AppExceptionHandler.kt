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
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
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
