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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties

/**
 * One case definition's compartments, as deployed configuration. It lives in the portal rather
 * than in the case bundle because Valtimo cannot enforce field-level access and offers no way to
 * read such a file back. Only the static half is here: which sections a *particular* case has and
 * who handles each is read off the case document at request time.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FormDefinition(
    val caseDefinitionKey: String,
    val compartments: List<FormCompartment>,
) {
    init {
        val duplicates =
            compartments
                .groupingBy { it.key }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        require(duplicates.isEmpty()) { "Duplicate compartment key(s) $duplicates in $caseDefinitionKey" }
    }

    private val byKey = compartments.associateBy { it.key }

    fun compartment(key: String): FormCompartment? = byKey[key]
}

@JsonIgnoreProperties(ignoreUnknown = true)
data class FormCompartment(
    val key: String,
    val titel: String,
    val velden: List<FormVeld>,
) {
    init {
        val duplicates =
            velden
                .groupingBy { it.key }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        require(duplicates.isEmpty()) { "Duplicate field key(s) $duplicates in compartment $key" }
    }
}

/**
 * [pointer] is the field's identity in both directions: the seed reads the current value out of
 * the case document with it, and the write-back walks it to build a partial `content` object that
 * touches exactly the keys it names.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FormVeld(
    val key: String,
    val pointer: String,
    val label: String,
    val type: String,
) {
    init {
        require(pointer.startsWith("/")) { "Field $key's pointer must be a JSON Pointer, not '$pointer'" }
    }
}

/**
 * The widget column a field's value arrives under. Prefixed with the compartment, because one
 * widget carries every compartment's fields and two compartments may well both have a `planning`.
 */
fun columnKey(
    compartment: FormCompartment,
    veld: FormVeld,
): String = "${compartment.key}.${veld.key}"
