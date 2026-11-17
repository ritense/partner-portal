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

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

/**
 * Read at startup rather than per request: a definition that does not parse, or that names a
 * compartment twice, is a deployment mistake, and the moment to find out is the one where nobody
 * is looking at a half-rendered form.
 */
@Component
class FormDefinitionLoader(
    mapper: ObjectMapper,
) {
    private val definitions: Map<String, FormDefinition> =
        PathMatchingResourcePatternResolver()
            .getResources(LOCATION)
            .map { resource -> parse(mapper, resource.filename ?: LOCATION, resource.contentAsByteArray) }
            .also { loaded -> logger.info { "Loaded form definition(s) for ${loaded.map { it.caseDefinitionKey }}" } }
            .associateBy { it.caseDefinitionKey }

    fun forCaseDefinition(caseDefinitionKey: String): FormDefinition =
        definitions[caseDefinitionKey]
            ?: error("No form definition is deployed for case definition $caseDefinitionKey")

    companion object {
        const val LOCATION = "classpath:forms/*.form.json"

        private val logger = KotlinLogging.logger {}

        fun parse(
            mapper: ObjectMapper,
            source: String,
            json: ByteArray,
        ): FormDefinition =
            try {
                mapper.readValue(json, FormDefinition::class.java)
            } catch (invalid: RuntimeException) {
                // Named by its source, so a failure says which file to go and look at.
                throw IllegalStateException("Form definition $source could not be read: ${invalid.message}", invalid)
            }
    }
}
