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
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

/** Read at startup, not per request: a definition that does not parse is a deployment mistake. */
@Component
class FormDefinitionLoader(
    definitions: List<FormDefinition>,
) {
    @Autowired
    constructor(mapper: ObjectMapper) : this(
        PathMatchingResourcePatternResolver()
            .getResources(LOCATION)
            .map { resource -> parse(mapper, resource.filename ?: LOCATION, resource.contentAsByteArray) }
            .also { loaded -> logger.info { "Loaded form definition(s) ${loaded.map { "${it.caseDefinitionKey}/${it.key}" }}" } },
    )

    private val byCase: Map<String, List<FormDefinition>> = definitions.groupBy { it.caseDefinitionKey }

    init {
        val duplicates =
            definitions
                .groupingBy { it.caseDefinitionKey to it.key }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        check(duplicates.isEmpty()) { "Duplicate form definition(s) $duplicates" }
    }

    /** Every form of a case definition, in no particular order; empty when it has none. */
    fun forCase(caseDefinitionKey: String): List<FormDefinition> = byCase[caseDefinitionKey].orEmpty()

    fun form(
        caseDefinitionKey: String,
        key: String,
    ): FormDefinition? = forCase(caseDefinitionKey).firstOrNull { it.key == key }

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
                throw IllegalStateException("Form definition $source could not be read: ${invalid.message}", invalid)
            }
    }
}
