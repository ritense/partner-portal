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

/**
 * One compartment's values as a partial `content` object for `PUT /api/v1/document`, which diffs
 * what it is sent against what is stored and applies only the difference. So the object built here
 * is exactly the write: a key it does not name is a key Valtimo leaves alone, which is what keeps
 * one compartment's write out of another's subtree and off `behandelaar` entirely.
 *
 * Only the definition's own fields are walked, never the posted object's keys — a browser that
 * invented a field would otherwise be writing to the case document.
 */
object FormContent {
    fun partialContent(
        compartment: FormCompartment,
        waarden: JsonNode,
        mapper: ObjectMapper,
    ): ObjectNode {
        val content = mapper.createObjectNode()
        compartment.velden.forEach { veld ->
            val value = waarden.path(veld.key)
            place(content, veld.pointer, if (veld.rijen) rows(veld, value, mapper) else text(value))
        }
        return content
    }

    /**
     * Clearing a field writes `""`, never null and never a removal: null fails `"type": "string"`
     * against the draft-07 schema, and object-key removals are dropped by Valtimo's patch filter
     * anyway, so a removal would silently leave the old value standing.
     */
    private fun text(value: JsonNode): JsonNode = StringNode.valueOf(if (value.isValueNode && !value.isNull) value.asString() else "")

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
}
