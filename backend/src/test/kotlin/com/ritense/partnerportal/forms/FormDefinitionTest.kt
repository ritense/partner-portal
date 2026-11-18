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
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.nio.file.Files
import java.nio.file.Path

class FormDefinitionTest {
    private val mapper = jacksonObjectMapper()

    // Read off disk rather than copied here: a copy would stop agreeing with what bootstrap deploys.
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

    @Test
    fun `every scalar field has a column in the deployed widget tab, pointing at the same path`() {
        val columns = scalarColumns()

        shipped.compartments.forEach { compartment ->
            compartment.velden.filterNot { it.rijen }.forEach { veld ->
                val column = columnKey(compartment, veld)
                withClue("$column is missing from the $FORM_WIDGET_TAB widget tab") {
                    columns.containsKey(column) shouldBe true
                }
                withClue("$column resolves the wrong path") {
                    columns[column] shouldBe "doc:${veld.pointer}"
                }
            }
        }
    }

    // Without these columns every audience resolves against an empty context, which is silent.
    @Test
    fun `the widget tab carries the sections and behandelaar columns the audiences resolve against`() {
        val columns = scalarColumns()

        columns[SECTIONS_COLUMN] shouldBe "doc:/formConfig/sections"
        shipped.compartments.mapNotNull { it.sectie }.forEach { sectie ->
            withClue("${behandelaarColumn(sectie)} is missing from the $FORM_WIDGET_TAB widget tab") {
                columns[behandelaarColumn(sectie)] shouldBe "doc:/secties/$sectie/behandelaar"
            }
        }
    }

    @Test
    fun `every rijen field has a table widget over the same collection, with its columns`() {
        shipped.compartments.forEach { compartment ->
            compartment.velden.filter { it.rijen }.forEach { veld ->
                val widget = tableWidget(rowsWidgetKey(compartment, veld))
                withClue("${rowsWidgetKey(compartment, veld)} is missing from the $FORM_WIDGET_TAB widget tab") {
                    widget shouldNotBe null
                }
                val properties = checkNotNull(widget).path("properties")
                // `toList()` first: Jackson 3's `JsonNode.map(Function)` silently wins over the stdlib one.
                val columns = properties.path("columns").toList().map { it.path("key").asString() }

                properties.path("collection").asString() shouldBe "doc:${veld.pointer}"
                columns shouldBe veld.kolommen.map { it.key }
            }
        }
    }

    @Test
    fun `a datum column is exactly a column the schema formats as a date`() {
        shipped.compartments.forEach { compartment ->
            compartment.velden.filter { it.rijen }.forEach { veld ->
                val items = itemsOf(veld.pointer)
                veld.kolommen.forEach { kolom ->
                    val isDate =
                        items
                            .path("properties")
                            .path(kolom.key)
                            .path("format")
                            .asString() == "date"
                    withClue("${compartment.key}.${veld.key}.${kolom.key} is '${kolom.type}' but the schema says format=$isDate") {
                        (kolom.type == FormKolom.TYPE_DATUM) shouldBe isDate
                    }
                }
            }
        }
    }

    @Test
    fun `a duplicate compartment key fails loading`() {
        val json =
            """
            {"caseDefinitionKey": "tsg-instroom", "compartments": [
              {"key": "profiel", "titel": "Een", "audience": {"read": ["participants"]}, "velden": []},
              {"key": "profiel", "titel": "Twee", "audience": {"read": ["participants"]}, "velden": []}
            ]}
            """.trimIndent()

        shouldThrow<IllegalStateException> {
            FormDefinitionLoader.parse(mapper, "duplicate.form.json", json.toByteArray())
        }
    }

    @Test
    fun `an audience clause nobody could ever resolve fails loading`() {
        val json =
            """
            {"caseDefinitionKey": "tsg-instroom", "compartments": [
              {"key": "profiel", "titel": "Een", "audience": {"write": ["iedereen"]}, "velden": []}
            ]}
            """.trimIndent()

        shouldThrow<IllegalStateException> {
            FormDefinitionLoader.parse(mapper, "unknown-clause.form.json", json.toByteArray())
        }
    }

    @Test
    fun `an owner clause without a sectie to read a behandelaar from fails loading`() {
        val json =
            """
            {"caseDefinitionKey": "tsg-instroom", "compartments": [
              {"key": "profiel", "titel": "Een", "audience": {"write": ["owner"]}, "velden": []}
            ]}
            """.trimIndent()

        shouldThrow<IllegalStateException> {
            FormDefinitionLoader.parse(mapper, "ownerless.form.json", json.toByteArray())
        }
    }

    @Test
    fun `a pointer that addresses nothing in the schema is detectable`() {
        // The guard the first test leans on: a wrong pointer has to fail it, or it proves nothing.
        declares("/rapidReview/ditBestaatNiet") shouldBe false
    }

    // No segment ever indexes into an array: by rule, no array may span two compartments.
    private fun itemsOf(pointer: String): JsonNode {
        var node: JsonNode = schema
        pointer.trim('/').split('/').forEach { node = node.path("properties").path(it) }
        return node.path("items")
    }

    private fun declares(pointer: String): Boolean {
        var node: JsonNode = schema
        pointer.trim('/').split('/').forEach { segment ->
            node = node.path("properties").path(segment)
            if (node.isMissingNode) return false
        }
        return true
    }

    private fun scalarColumns(): Map<String, String> =
        formWidgets()
            .filter { it.path("type").asString() == "fields" }
            .flatMap { it.path("properties").path("columns") }
            .flatten()
            .associate { it.path("key").asString() to it.path("value").asString() }

    private fun tableWidget(key: String): JsonNode? =
        formWidgets().firstOrNull { it.path("type").asString() == "table" && it.path("key").asString() == key }

    private fun formWidgets(): List<JsonNode> =
        widgetTabs
            .first { it.path("key").asString() == FORM_WIDGET_TAB }
            .path("widgets")
            .toList()

    private companion object {
        // The `custom` case tab itself: `case_widget_tab` has a foreign key to `case_tab`.
        const val FORM_WIDGET_TAB = "risicoduiding"
    }
}
