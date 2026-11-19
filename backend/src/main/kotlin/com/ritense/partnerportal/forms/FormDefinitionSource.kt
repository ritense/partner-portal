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

import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.valtimo.ValtimoClient
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpClientErrorException
import tools.jackson.databind.JsonNode

@Component
class FormDefinitionSource(
    private val valtimo: ValtimoClient,
    private val props: PartnerPortalProperties,
) {
    fun forCase(caseId: String): FormDefinition = read(caseId) { valtimo.formDefinition(caseId, props.case.formKey) }

    fun forCaseAs(
        caseId: String,
        accessToken: String,
    ): FormDefinition = read(caseId) { valtimo.formDefinitionAs(caseId, props.case.formKey, accessToken) }

    private fun read(
        caseId: String,
        fetch: () -> JsonNode,
    ): FormDefinition {
        val form =
            try {
                fetch()
            } catch (missing: HttpClientErrorException.NotFound) {
                throw IllegalStateException("Valtimo has no form '${props.case.formKey}' for the definition of case $caseId", missing)
            }
        return try {
            FormIoDefinitionMapper.toDefinition(props.case.definitionKey, form)
        } catch (invalid: IllegalArgumentException) {
            throw IllegalStateException("Valtimo form '${props.case.formKey}' could not be read: ${invalid.message}", invalid)
        }
    }
}
