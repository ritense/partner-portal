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

package com.ritense.partnerportal.forms

/** A 409 and not a 400: the request was well formed, the form is simply not in that state. */
sealed class FormFinalisationException(
    message: String,
) : RuntimeException(message) {
    class AlreadyFinalised(
        caseId: String,
    ) : FormFinalisationException("The form on case $caseId has already been finalised")

    class NotReady(
        caseId: String,
        val sections: List<String>,
    ) : FormFinalisationException("Section(s) $sections of case $caseId are not ready")

    /** No open task with the form's task key, or no round running: there is nothing to vaststellen. */
    class Closed(
        caseId: String,
        formKey: String,
    ) : FormFinalisationException("The form $formKey on case $caseId is closed")
}
