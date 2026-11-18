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

/** Portal-side rather than in the case bundle: Valtimo offers no way to read such a file back. */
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

/** A compartment whose [sectie] is absent from `formConfig.sections` is not offered at all. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FormCompartment(
    val key: String,
    val titel: String,
    val audience: FormAudience,
    val velden: List<FormVeld>,
    val sectie: String? = null,
) {
    init {
        val duplicates =
            velden
                .groupingBy { it.key }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        require(duplicates.isEmpty()) { "Duplicate field key(s) $duplicates in compartment $key" }
        require(sectie != null || audience.clauses.none { it == FormAudience.OWNER }) {
            "Compartment $key has an 'owner' clause but no sectie to read a behandelaar from"
        }
    }
}

/** `owner` resolves to `secties.<key>.behandelaar`, `participants` to the case's `$.participants`. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FormAudience(
    val write: List<String> = emptyList(),
    val read: List<String> = emptyList(),
) {
    val clauses: List<String> get() = write + read

    init {
        val unknown = clauses.filterNot { it == OWNER || it == PARTICIPANTS || it.startsWith(ROLE_PREFIX) }
        require(unknown.isEmpty()) { "Unknown audience clause(s) $unknown" }
    }

    companion object {
        const val OWNER = "owner"
        const val PARTICIPANTS = "participants"
        const val ROLE_PREFIX = "role:"
    }
}

@JsonIgnoreProperties(ignoreUnknown = true)
data class FormVeld(
    val key: String,
    val pointer: String,
    val label: String,
    val type: String,
    val kolommen: List<FormKolom> = emptyList(),
) {
    val rijen: Boolean get() = type == TYPE_RIJEN

    init {
        require(pointer.startsWith("/")) { "Field $key's pointer must be a JSON Pointer, not '$pointer'" }
        require(rijen == kolommen.isNotEmpty()) { "Field $key is '$type' but ${kolommen.size} kolom(men) were declared" }
    }

    companion object {
        const val TYPE_RIJEN = "rijen"
    }
}

@JsonIgnoreProperties(ignoreUnknown = true)
data class FormKolom(
    val key: String,
    val label: String,
    val type: String = TYPE_TEKST,
) {
    init {
        require(type in TYPES) { "Column $key has an unknown type '$type'" }
    }

    companion object {
        const val TYPE_TEKST = "tekst"

        // Valtimo holds these as `"format": "date"`, which only accepts yyyy-MM-dd. A free-text
        // cell is how a reader's "volgende week" became a rejected write at gereedmelding.
        const val TYPE_DATUM = "datum"
        val TYPES = setOf(TYPE_TEKST, TYPE_DATUM)
    }
}

/** Compartment-prefixed: one widget carries every compartment's fields, and keys repeat. */
fun columnKey(
    compartment: FormCompartment,
    veld: FormVeld,
): String = "${compartment.key}.${veld.key}"

/** A dash rather than [columnKey]'s dot, because this one is a path segment. */
fun rowsWidgetKey(
    compartment: FormCompartment,
    veld: FormVeld,
): String = "${compartment.key}-${veld.key}"

const val SECTIONS_COLUMN = "meta.sections"

fun behandelaarColumn(sectie: String): String = "meta.behandelaar.$sectie"
