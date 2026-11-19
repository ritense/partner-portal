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

import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode

object FormIoDefinitionMapper {
    private const val SOURCE_PREFIX = "doc:"

    private val veldTypes = mapOf("textarea" to "textarea", "textfield" to "text", "datagrid" to FormVeld.TYPE_RIJEN)
    private val kolomTypes = mapOf("textfield" to FormKolom.TYPE_TEKST, "day" to FormKolom.TYPE_DATUM)

    fun toDefinition(
        caseDefinitionKey: String,
        form: JsonNode,
    ): FormDefinition {
        val panels = form.path("components").componentList()
        // Valtimo prefills by component key across the whole form: a repeated key reads back empty.
        val repeated =
            panels
                .flatMap { it.path("components").componentList() }
                .groupingBy { it.path("key").asString() }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        require(repeated.isEmpty()) { "Field key(s) $repeated repeat across panels; prefix them with the panel key" }
        return FormDefinition(caseDefinitionKey = caseDefinitionKey, compartments = panels.map(::compartment))
    }

    fun tabTitle(form: JsonNode): String =
        requireNotNull(
            form
                .path("components")
                .path(0)
                .path("properties")
                .stringOrNull("tabTitle"),
        ) {
            "The form's first panel needs a properties.tabTitle"
        }

    /** Compartment key -> field key -> value, read from the prefill: text as a string, rijen as rows of declared columns. */
    fun values(
        definition: FormDefinition,
        form: JsonNode,
    ): Map<String, ObjectNode> {
        val panels = form.path("components").componentList().associateBy { it.path("key").asString() }
        return definition.compartments.associate { compartment ->
            val fields =
                panels[compartment.key]
                    ?.path("components")
                    ?.componentList()
                    .orEmpty()
                    .associateBy { fieldKey(it.path("key").asString(), compartment.key) }
            val waarden = JsonNodeFactory.instance.objectNode()
            compartment.velden.forEach { veld ->
                val prefill = fields[veld.key]?.path("defaultValue")
                if (veld.rijen) {
                    val rows = waarden.putArray(veld.key)
                    prefill?.takeIf { it.isArray }?.componentList()?.forEach { row ->
                        val out = rows.addObject()
                        veld.kolommen.forEach { kolom -> out.put(kolom.key, row.path(kolom.key).scalarOrEmpty()) }
                    }
                } else {
                    waarden.put(veld.key, prefill?.scalarOrEmpty().orEmpty())
                }
            }
            compartment.key to waarden
        }
    }

    private fun compartment(panel: JsonNode): FormCompartment {
        val key = panel.requiredString("key")
        require(panel.path("type").asString() == "panel") { "Top-level component $key must be a panel" }
        val properties = panel.path("properties")
        return FormCompartment(
            key = key,
            titel = panel.requiredString("title"),
            sectie = properties.stringOrNull("sectie"),
            audience = FormAudience(write = clauses(properties.path("write")), read = clauses(properties.path("read"))),
            velden = panel.path("components").componentList().map { veld(it, key) },
        )
    }

    private fun veld(
        component: JsonNode,
        panelKey: String,
    ): FormVeld {
        val key = fieldKey(component.requiredString("key"), panelKey)
        val type = component.path("type").asString()
        val sourceKey = component.path("properties").stringOrNull("sourceKey")
        require(sourceKey != null && sourceKey.startsWith(SOURCE_PREFIX)) {
            "Field $key needs a properties.sourceKey starting with '$SOURCE_PREFIX'"
        }
        return FormVeld(
            key = key,
            pointer = sourceKey.removePrefix(SOURCE_PREFIX),
            label = component.requiredString("label"),
            type = veldTypes[type] ?: throw IllegalArgumentException("Field $key has an unsupported component type '$type'"),
            kolommen = if (type == "datagrid") component.path("components").componentList().map(::kolom) else emptyList(),
        )
    }

    private fun kolom(component: JsonNode): FormKolom {
        val key = component.requiredString("key")
        val type = component.path("type").asString()
        return FormKolom(
            key = key,
            label = component.requiredString("label"),
            type = kolomTypes[type] ?: throw IllegalArgumentException("Column $key has an unsupported component type '$type'"),
        )
    }

    private fun fieldKey(
        componentKey: String,
        panelKey: String,
    ): String = componentKey.removePrefix("${panelKey}_")

    private fun clauses(node: JsonNode): List<String> =
        node
            .takeIf {
                it.isString
            }?.asString()
            .orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun JsonNode.scalarOrEmpty(): String = if (isValueNode && !isNull) asString() else ""

    private fun JsonNode.componentList(): List<JsonNode> = (0 until size()).map { get(it) }

    private fun JsonNode.stringOrNull(field: String): String? = path(field).takeIf { it.isString }?.asString()?.takeIf { it.isNotBlank() }

    private fun JsonNode.requiredString(field: String): String =
        requireNotNull(stringOrNull(field)) { "Component is missing '$field': $this" }
}
