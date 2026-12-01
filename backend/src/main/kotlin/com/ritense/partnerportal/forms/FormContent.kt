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
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.databind.node.StringNode

/** `PUT /api/v1/document` applies only the difference, so an unnamed key is one Valtimo leaves alone. */
object FormContent {
    fun partialContent(
        compartment: FormCompartment,
        waarden: JsonNode,
        mapper: ObjectMapper,
        onCase: Map<String, FormFile> = emptyMap(),
    ): ObjectNode = addTo(mapper.createObjectNode(), compartment, waarden, mapper, onCase)

    /**
     * [onCase] is the case's own files by resource id — Valtimo's `relatedFiles`. It is both the
     * allowlist and the source of each entry's name and size: the browser sends resource ids, and
     * one that is not on this case is refused rather than written.
     */
    fun addTo(
        content: ObjectNode,
        compartment: FormCompartment,
        waarden: JsonNode,
        mapper: ObjectMapper,
        onCase: Map<String, FormFile> = emptyMap(),
    ): ObjectNode {
        compartment.velden.forEach { veld ->
            val value = waarden.path(veld.key)
            val written =
                when {
                    veld.rijen -> rows(veld, value, mapper)
                    veld.bestanden -> files(value, mapper, onCase)
                    veld.keuze -> choice(veld, value)
                    else -> text(value)
                }
            place(content, veld.pointer, written)
        }
        return content
    }

    /**
     * FormIO's own file shape, so a field written here reads back in Valtimo's renderer — and in
     * [FormIoDefinitionMapper.values], which parses exactly this.
     */
    private fun files(
        value: JsonNode,
        mapper: ObjectMapper,
        onCase: Map<String, FormFile>,
    ): ArrayNode {
        val files = mapper.createArrayNode()
        if (!value.isArray) return files
        value.forEach { entry ->
            val resourceId = entry.path("resourceId").asStringOrEmpty()
            val file =
                requireNotNull(onCase[resourceId]) {
                    "Bijlage '$resourceId' is niet aan dit dossier gekoppeld"
                }
            files.addObject().apply {
                put("name", file.naam)
                put("originalName", file.naam)
                put("size", file.grootte)
                // The uploader's word, and only cosmetic: nothing reads it back but a renderer's
                // icon. The name and the size are the registry's.
                put("type", entry.path("type").asStringOrEmpty().ifBlank { DEFAULT_TYPE })
                put("storage", "url")
                putObject("data").put("resourceId", file.resourceId)
            }
        }
        return files
    }

    /** Clearing writes `""`: null fails the draft-07 `"type": "string"`, and Valtimo's patch filter drops removals. */
    private fun text(value: JsonNode): JsonNode = StringNode.valueOf(value.asStringOrEmpty())

    /** A value that is not one of the field's options is written as nothing rather than passed on. */
    private fun choice(
        veld: FormVeld,
        value: JsonNode,
    ): JsonNode = StringNode.valueOf(value.asStringOrEmpty().takeIf(veld::allows).orEmpty())

    private fun rows(
        veld: FormVeld,
        value: JsonNode,
        mapper: ObjectMapper,
    ): ArrayNode {
        val rows = mapper.createArrayNode()
        if (!value.isArray) return rows
        value.forEach { row ->
            val entry = mapper.createObjectNode()
            veld.kolommen.forEach { kolom -> entry.set(kolom.key, text(row.path(kolom.key))) }
            rows.add(entry)
        }
        return rows
    }

    private fun JsonNode.asStringOrEmpty(): String = if (isValueNode && !isNull) asString() else ""

    /** Descends into an existing child rather than replacing it, so sibling compartments survive. */
    private fun place(
        content: ObjectNode,
        pointer: String,
        value: JsonNode,
    ) {
        val segments = pointer.trim('/').split('/')
        val parent =
            segments.dropLast(1).fold(content) { node, segment ->
                node.path(segment) as? ObjectNode ?: node.putObject(segment)
            }
        parent.set(segments.last(), value)
    }

    private const val DEFAULT_TYPE = "application/octet-stream"
}
