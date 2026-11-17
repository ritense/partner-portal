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

/**
 * [sectie] names the `secties.<key>` subtree this compartment owns, which is both what an `owner`
 * clause resolves against and what decides whether the compartment applies to a case at all: one
 * absent from `formConfig.sections` is not offered, rather than offered and refused.
 */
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

/**
 * Who may write and who may read, as clauses resolved per request. Three forms, and only three:
 * `owner` is the username in this compartment's `secties.<key>.behandelaar`, `participants` is
 * everyone in the case's `$.participants`, and `role:X` is a realm-role test.
 */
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

/**
 * [pointer] is the field's identity in both directions: the seed reads the current value out of
 * the case document with it, and the write-back walks it to build a partial `content` object that
 * touches exactly the keys it names.
 *
 * A `rijen` field is the one non-scalar: it owns a whole array, and [kolommen] names the keys of
 * the objects in it.
 */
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
)

/**
 * The widget column a scalar field's value arrives under. Prefixed with the compartment, because
 * one widget carries every compartment's fields and two compartments may well both have a
 * `plaatsbepaling`.
 */
fun columnKey(
    compartment: FormCompartment,
    veld: FormVeld,
): String = "${compartment.key}.${veld.key}"

/** A dash rather than [columnKey]'s dot, because this one is a path segment. */
fun rowsWidgetKey(
    compartment: FormCompartment,
    veld: FormVeld,
): String = "${compartment.key}-${veld.key}"

/** The widget columns carrying the access data rather than a form value. */
const val SECTIONS_COLUMN = "meta.sections"

fun behandelaarColumn(sectie: String): String = "meta.behandelaar.$sectie"
