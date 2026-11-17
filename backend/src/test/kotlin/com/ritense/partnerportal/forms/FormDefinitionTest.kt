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

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.nio.file.Files
import java.nio.file.Path

/**
 * `additionalProperties: false` at every level of the case definition means a pointer that
 * addresses nothing would be rejected by Valtimo's schema validation — an opaque 400, the first
 * time somebody marked a section ready. Hence a test rather than a careful read.
 */
class FormDefinitionTest {
    private val mapper = jacksonObjectMapper()

    // Read off disk rather than copied here: a copy is the thing that would stop agreeing with
    // what the bootstrap deploys.
    private val schema: JsonNode =
        mapper.readTree(
            Files.readString(
                Path.of(
                    "..",
                    "valtimo-bootstrap/case/config/case/tsg-instroom/1-0-0",
                    "document/definition/tsg-instroom.schema.document-definition.json",
                ),
            ),
        )

    private val widgetTabs: JsonNode =
        mapper.readTree(
            Files.readString(
                Path.of(
                    "..",
                    "valtimo-bootstrap/case/config/case/tsg-instroom/1-0-0",
                    "case/widget-tab/tsg-instroom.case-widget-tab.json",
                ),
            ),
        )

    private val shipped: FormDefinition =
        FormDefinitionLoader.parse(
            mapper,
            "tsg-instroom.form.json",
            checkNotNull(javaClass.getResourceAsStream("/forms/tsg-instroom.form.json")).readAllBytes(),
        )

    @Test
    fun `every pointer in the shipped definition resolves against the deployed schema`() {
        shipped.compartments.forEach { compartment ->
            compartment.velden.forEach { veld ->
                withClue("${compartment.key}.${veld.key} points at ${veld.pointer}") {
                    declares(veld.pointer) shouldBe true
                }
            }
        }
    }

    /**
     * The drift guard. The form definition and the widget tab are two files that must agree, and
     * nothing generates one from the other: a field added here but not there comes back empty in
     * the browser with no error anywhere.
     */
    @Test
    fun `every field has a column in the deployed widget tab, pointing at the same path`() {
        val columns = scalarColumns()

        shipped.compartments.forEach { compartment ->
            compartment.velden.forEach { veld ->
                val column = columnKey(compartment, veld)
                withClue("$column is missing from the ${FORM_WIDGET_TAB} widget tab") {
                    columns.containsKey(column) shouldBe true
                }
                withClue("$column resolves the wrong path") {
                    columns[column] shouldBe "doc:${veld.pointer}"
                }
            }
        }
    }

    @Test
    fun `a duplicate compartment key fails loading`() {
        val json =
            """
            {"caseDefinitionKey": "tsg-instroom", "compartments": [
              {"key": "profiel", "titel": "Een", "velden": []},
              {"key": "profiel", "titel": "Twee", "velden": []}
            ]}
            """.trimIndent()

        shouldThrow<IllegalStateException> {
            FormDefinitionLoader.parse(mapper, "duplicate.form.json", json.toByteArray())
        }
    }

    @Test
    fun `a pointer that addresses nothing in the schema is detectable`() {
        // The guard the first test leans on: a wrong pointer has to fail it, or it proves nothing.
        declares("/rapidReview/ditBestaatNiet") shouldBe false
    }

    // Each segment is a key under its parent's `properties`, which is the whole of the shape these
    // pointers address — no compartment holds an array, by the rule that none may span them.
    private fun declares(pointer: String): Boolean {
        var node: JsonNode = schema
        pointer.trim('/').split('/').forEach { segment ->
            node = node.path("properties").path(segment)
            if (node.isMissingNode) return false
        }
        return true
    }

    private fun scalarColumns(): Map<String, String> =
        widgetTabs
            .first { it.path("key").asString() == FORM_WIDGET_TAB }
            .path("widgets")
            .filter { it.path("type").asString() == "fields" }
            .flatMap { it.path("properties").path("columns") }
            .flatten()
            .associate { it.path("key").asString() to it.path("value").asString() }

    private companion object {
        // The `custom` case tab the portal draws the form on, not a tab of its own:
        // `case_widget_tab` has a foreign key to `case_tab`, so an unreferenced widget tab cannot
        // be deployed at all.
        const val FORM_WIDGET_TAB = "risicoduiding"
    }
}
