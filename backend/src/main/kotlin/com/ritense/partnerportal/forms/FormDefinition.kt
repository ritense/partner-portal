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
 * Portal-side rather than in the case bundle: Valtimo offers no way to read such a file back.
 *
 * A case may carry several forms, each keyed by [key] within its case definition. Its values come
 * from the Valtimo widget [widget]; its sections are completed by vaststellen, which completes the
 * open Valtimo tasks whose `taskDefinitionKey` is [taskKey] — and while none is open, the form is
 * closed. With an [instanceColumn] a form runs in rounds: that widget column names the running
 * round, and a blank one means there is none. With an [orderColumn] holding `sequentieel`, a
 * section is writable only once every section before it in `meta.sections` is ready.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FormDefinition(
    val caseDefinitionKey: String,
    val key: String,
    val titel: String,
    val widget: FormWidget,
    val taskKey: String,
    val compartments: List<FormCompartment>,
    val instanceColumn: String? = null,
    val orderColumn: String? = null,
) {
    init {
        val duplicates =
            compartments
                .groupingBy { it.key }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        require(duplicates.isEmpty()) { "Duplicate compartment key(s) $duplicates in $caseDefinitionKey/$key" }
        require(SAFE_KEY.matches(key)) { "Form key '$key' must be letters, digits and dashes" }
        compartments.forEach { require(SAFE_KEY.matches(it.key)) { "Compartment key '${it.key}' must be letters, digits and dashes" } }
    }

    private val byKey = compartments.associateBy { it.key }

    fun compartment(key: String): FormCompartment? = byKey[key]

    private companion object {
        // A form, instance and compartment key are joined with `/` into a room's compartment key.
        val SAFE_KEY = Regex("[A-Za-z0-9_-]+")
    }
}

/** The Valtimo widget a form's values are read from: `widget-tab/{tab}/widget/{widget}`. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FormWidget(
    val tab: String,
    val widget: String,
)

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
    val opties: List<FormOptie> = emptyList(),
) {
    val rijen: Boolean get() = type == TYPE_RIJEN
    val keuze: Boolean get() = type == TYPE_KEUZE

    init {
        require(pointer.startsWith("/")) { "Field $key's pointer must be a JSON Pointer, not '$pointer'" }
        require(rijen == kolommen.isNotEmpty()) { "Field $key is '$type' but ${kolommen.size} kolom(men) were declared" }
        require(keuze == opties.isNotEmpty()) { "Field $key is '$type' but ${opties.size} optie(s) were declared" }
    }

    companion object {
        const val TYPE_RIJEN = "rijen"
        const val TYPE_KEUZE = "keuze"
    }
}

@JsonIgnoreProperties(ignoreUnknown = true)
data class FormOptie(
    val waarde: String,
    val label: String,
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

/** The value of a definition's `orderColumn` that makes its sections take turns. */
const val SEQUENTIAL = "sequentieel"

fun behandelaarColumn(sectie: String): String = "meta.behandelaar.$sectie"

/** The form whose rooms predate form keys: without an instance, its rooms keep the bare compartment key. */
const val LEGACY_FORM_KEY = "risicoduiding"

/**
 * What `pp_room.compartment_key` holds for a form room: `<formKey>/<instance>/<compartmentKey>`,
 * or the bare compartment key for [LEGACY_FORM_KEY] without an instance, which is how every room
 * created before forms had keys is already stored. Form and compartment keys cannot hold a `/`
 * (see [FormDefinition]), so an instance that does still parses back.
 */
data class FormRoomKey(
    val formKey: String,
    val instance: String,
    val compartmentKey: String,
) {
    val stored: String
        get() = if (formKey == LEGACY_FORM_KEY && instance.isEmpty()) compartmentKey else "$formKey/$instance/$compartmentKey"

    companion object {
        fun parse(stored: String): FormRoomKey =
            if ('/' !in stored) {
                FormRoomKey(LEGACY_FORM_KEY, "", stored)
            } else {
                FormRoomKey(
                    formKey = stored.substringBefore('/'),
                    instance = stored.substringAfter('/').substringBeforeLast('/', ""),
                    compartmentKey = stored.substringAfterLast('/'),
                )
            }
    }
}
