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
import com.ritense.partnerportal.documents.SeedAlreadyClaimedException
import com.ritense.partnerportal.documents.VersionAlreadyCommittedException
import com.ritense.partnerportal.forms.FormFinalisationException
import com.ritense.partnerportal.tasks.SectionTaskException
import com.ritense.partnerportal.tasks.TaskAlreadyClaimedException
import com.ritense.partnerportal.tasks.TaskNotClaimedException
import com.ritense.partnerportal.tasks.TaskNotFoundException
import com.ritense.partnerportal.tasks.TaskSubmissionRefusedException
import com.ritense.partnerportal.tasks.UnsupportedAttachmentTypeException
import com.ritense.partnerportal.valtimo.ValtimoFailure
import com.ritense.partnerportal.valtimo.ValtimoRejectedException
import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.oauth2.client.ClientAuthorizationException
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.client.RestClientResponseException
import org.springframework.web.multipart.MaxUploadSizeExceededException

/**
 * Translates Valtimo's status straight through the BFF: a 403 from Valtimo is the PP's 403.
 * Valtimo raises thrown failures (403 PBAC, 404, 409 optimistic lock) as RFC 7807 problem
 * documents — this reads the `detail` field off that body where present — and every non-2xx
 * response is always rendered as the Wirespec-advertised `ErrorResponseDto { message }` shape,
 * which is what the frontend's `customFetch` unwraps.
 *
 * Valtimo's body-reported failures (see [ValtimoFailure]) are read in `ValtimoClient` and reach
 * this class as ordinary exceptions.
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
     * A 403 raised by this app itself rather than by Valtimo: a case that is absent from the
     * caller's search result, or a resource id that is not among that case's files. Valtimo's
     * list denials are silent, so the portal is the one that has to turn an absence into a
     * refusal — and it answers with the same status Valtimo would have.
     */
    @ExceptionHandler(AccessDeniedException::class)
    fun handleAccessDenied(): ResponseEntity<ErrorResponseDto> =
        ResponseEntity.status(HttpStatus.FORBIDDEN).body(ErrorResponseDto(message = "Forbidden"))

    /**
     * Over the multipart ceiling (`spring.servlet.multipart.*`, set to match Valtimo's own). A
     * 413 rather than a 500, because the browser can say something useful about it — and the
     * upload modal checks the same limit before it sends, so this is the backstop, not the
     * first line.
     */
    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun handleUploadTooLarge(exception: MaxUploadSizeExceededException): ResponseEntity<ErrorResponseDto> {
        logger.warn { "Upload refused: ${exception.message}" }
        return ResponseEntity
            .status(HttpStatus.CONTENT_TOO_LARGE)
            .body(ErrorResponseDto(message = "The uploaded file is too large"))
    }

    /**
     * Somebody else won the seed claim. Expected, not exceptional — every client but the first
     * gets this — but it has to be a status the browser can tell apart from success, because a
     * loser that imported anyway would duplicate the document's contents permanently.
     */
    @ExceptionHandler(SeedAlreadyClaimedException::class)
    fun handleSeedAlreadyClaimed(exception: SeedAlreadyClaimedException): ResponseEntity<ErrorResponseDto> {
        logger.debug { exception.message }
        return ResponseEntity
            .status(HttpStatus.CONFLICT)
            .body(ErrorResponseDto(message = "This document has already been imported"))
    }

    /**
     * Two people committed the same version number. Also a 409, and for the same reason as the
     * one above: the browser has to tell it apart from success, because a client that believed
     * its commit landed would show a version that is somebody else's text.
     */
    @ExceptionHandler(VersionAlreadyCommittedException::class)
    fun handleVersionConflict(exception: VersionAlreadyCommittedException): ResponseEntity<ErrorResponseDto> {
        logger.warn { exception.message }
        return ResponseEntity
            .status(HttpStatus.CONFLICT)
            .body(ErrorResponseDto(message = "Someone else committed a version of this document"))
    }

    /** A 409 for both causes: the browser's answer to either is to refetch the form. */
    @ExceptionHandler(FormFinalisationException::class)
    fun handleFinalisationRefused(exception: FormFinalisationException): ResponseEntity<ErrorResponseDto> {
        logger.info { exception.message }
        val message =
            when (exception) {
                is FormFinalisationException.AlreadyFinalised -> "This form has already been finalised"
                is FormFinalisationException.NotReady -> "Not every section has been marked ready"
            }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ErrorResponseDto(message = message))
    }

    /**
     * A value the schema refused. The portal composes the write, but the *values* in it are the
     * caller's, so this is their 400 and not the portal's 500 — and the field errors go back, or
     * nobody can tell which cell is wrong.
     */
    @ExceptionHandler(ValtimoRejectedException::class)
    fun handleValtimoRejection(exception: ValtimoRejectedException): ResponseEntity<ErrorResponseDto> {
        val failure = exception.failure
        if (failure !is ValtimoFailure.FieldErrors) throw exception

        logger.info { "Valtimo refused the write: ${failure.errors}" }
        return ResponseEntity
            .badRequest()
            .body(ErrorResponseDto(message = failure.errors.joinToString("; ")))
    }

    /** A malformed request this app rejected itself — an upload part with no filename, today. */
    @ExceptionHandler(IllegalArgumentException::class)
    fun handleBadRequest(exception: IllegalArgumentException): ResponseEntity<ErrorResponseDto> {
        logger.warn { "Bad request: ${exception.message}" }
        return ResponseEntity
            .badRequest()
            .body(ErrorResponseDto(message = exception.message ?: "Bad request"))
    }

    /**
     * The session outlived its authorization: Spring's client manager could not renew the access
     * token, and raises this from deep inside a Valtimo call.
     *
     * The legitimate cause is Keycloak's SSO session hitting `ssoSessionIdleTimeout` (30 minutes
     * in the demo realm), which kills the refresh token with it. For a long time it had a second,
     * illegitimate cause that this comment used to blame the first for: in the containerised
     * demo profile *every* refresh was refused, four minutes into every session, because the
     * token's `iss` named the host the browser logged in at and the BFF redeemed it at another —
     * `invalid_grant: Invalid token issuer`. That is fixed where it belonged, in the BFF's own
     * container (see `OidcClientConfig`), so reaching this handler now means what it says. If it
     * starts firing in minutes rather than half-hours again, read the `errorCode` and
     * description logged below before believing the word "idle".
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
        logger.info {
            "Authorization lapsed (${exception.error.errorCode}: ${exception.error.description}); session invalidated"
        }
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

    @ExceptionHandler(TaskNotFoundException::class)
    fun handleTaskNotFound(exception: TaskNotFoundException): ResponseEntity<ErrorResponseDto> {
        logger.info { "Task not found or not accessible: ${exception.taskId}" }
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ErrorResponseDto(message = "Task not found"))
    }

    @ExceptionHandler(TaskAlreadyClaimedException::class)
    fun handleTaskAlreadyClaimed(exception: TaskAlreadyClaimedException): ResponseEntity<ErrorResponseDto> {
        logger.info { exception.message }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ErrorResponseDto(message = "Task is already claimed"))
    }

    @ExceptionHandler(TaskNotClaimedException::class)
    fun handleTaskNotClaimed(exception: TaskNotClaimedException): ResponseEntity<ErrorResponseDto> {
        logger.info { exception.message }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ErrorResponseDto(message = "Claim the task first"))
    }

    @ExceptionHandler(SectionTaskException::class)
    fun handleSectionTask(exception: SectionTaskException): ResponseEntity<ErrorResponseDto> {
        logger.info { exception.message }
        return ResponseEntity
            .status(HttpStatus.CONFLICT)
            .body(ErrorResponseDto(message = "This task is completed through the Risicoduiding form"))
    }

    @ExceptionHandler(TaskSubmissionRefusedException::class)
    fun handleSubmissionRefused(exception: TaskSubmissionRefusedException): ResponseEntity<ErrorResponseDto> {
        logger.warn { exception.message }
        return ResponseEntity
            .status(HttpStatus.UNPROCESSABLE_CONTENT)
            .body(ErrorResponseDto(message = "De taak kon niet worden afgerond"))
    }

    @ExceptionHandler(UnsupportedAttachmentTypeException::class)
    fun handleUnsupportedAttachmentType(exception: UnsupportedAttachmentTypeException): ResponseEntity<ErrorResponseDto> {
        logger.warn { exception.message }
        return ResponseEntity
            .status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
            .body(ErrorResponseDto(message = "This file type is not allowed"))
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
