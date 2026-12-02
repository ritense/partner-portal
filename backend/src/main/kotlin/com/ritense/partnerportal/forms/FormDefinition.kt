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

/** Read from Valtimo's FormIO form by [FormIoDefinitionMapper]. */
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
    /** A `bestanden` field's `filePattern`, lower-cased and without the dot. Empty accepts anything. */
    val extensies: List<String> = emptyList(),
    /** A `keuze` or `keuzerondjes` field's options, in the form's order. */
    val opties: List<FormOptie> = emptyList(),
) {
    val rijen: Boolean get() = type == TYPE_RIJEN

    val bestanden: Boolean get() = type == TYPE_BESTANDEN

    /** One of a fixed set of values: a FormIO `select` (drawn as a dropdown) or `radio`. */
    val keuze: Boolean get() = type == TYPE_KEUZE || type == TYPE_KEUZERONDJES

    init {
        require(pointer.startsWith("/")) { "Field $key's pointer must be a JSON Pointer, not '$pointer'" }
        require(rijen == kolommen.isNotEmpty()) { "Field $key is '$type' but ${kolommen.size} kolom(men) were declared" }
        require(bestanden || extensies.isEmpty()) { "Field $key is '$type' and cannot declare a filePattern" }
        require(keuze == opties.isNotEmpty()) { "Field $key is '$type' but ${opties.size} optie(s) were declared" }
        require(opties.map { it.waarde }.toSet().size == opties.size) { "Field $key repeats an option value" }
    }

    /** What a `keuze` field may be written as: one of its options, or nothing. */
    fun allows(waarde: String): Boolean = waarde.isEmpty() || opties.any { it.waarde == waarde }

    /** Advisory in the browser, decided here: an upload whose extension is not declared is refused. */
    fun accepts(fileName: String): Boolean = extensies.isEmpty() || fileName.substringAfterLast('.', "").lowercase() in extensies

    companion object {
        const val TYPE_RIJEN = "rijen"

        // A FormIO `file`. The values are Valtimo resource ids: the bytes are on the case, in the
        // same registry the Documenten tab lists, and the field records which of them answer it.
        const val TYPE_BESTANDEN = "bestanden"

        // A FormIO `select` and `radio` with fixed `values`: the value stored is the option's
        // value, the label is only shown. The two differ in how they are drawn, not in what they hold.
        const val TYPE_KEUZE = "keuze"
        const val TYPE_KEUZERONDJES = "keuzerondjes"
    }
}

/** One option of a `keuze` field: the value written to the case, and the text shown for it. */
data class FormOptie(
    val waarde: String,
    val label: String,
)

/**
 * One file on a `bestanden` field, flat, as the portal carries it in a room and over the wire.
 *
 * Valtimo's own shape is nested (`{name, originalName, size, type, storage, data: {resourceId}}`)
 * and is composed in [FormContent] at the moment of writing, from the registry rather than from
 * the browser — [naam] and [grootte] are facts about the resource, and only [type] is the
 * uploader's word.
 */
data class FormFile(
    val resourceId: String,
    val naam: String,
    val grootte: Long,
    val type: String,
)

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
