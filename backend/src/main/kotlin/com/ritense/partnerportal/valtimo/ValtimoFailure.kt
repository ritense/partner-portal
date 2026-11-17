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

package com.ritense.partnerportal.valtimo

/**
 * Valtimo answers failures two ways and they must not be conflated:
 *  - thrown failures (403 PBAC, 404, 409 optimistic lock) arrive as RFC 7807 problem documents;
 *  - business failures on the form and process-document endpoints arrive as **200 or 400 with an
 *    `errors` array in the body**. Treating the second as success is the most likely silent bug.
 */
sealed interface ValtimoFailure {
    data object Denied : ValtimoFailure // 403 → the PP's 403

    data object NotFound : ValtimoFailure // 404

    data object Conflict : ValtimoFailure // 409, a genuine @Version optimistic lock

    data class FieldErrors(
        val errors: List<String>,
    ) : ValtimoFailure

    data class Technical(
        val cause: Throwable,
    ) : ValtimoFailure
}

/** Reaches the browser as a 500: the portal composes every write, so a rejection is its own bug. */
class ValtimoRejectedException(
    val failure: ValtimoFailure,
) : RuntimeException("Valtimo refused the write: $failure")
