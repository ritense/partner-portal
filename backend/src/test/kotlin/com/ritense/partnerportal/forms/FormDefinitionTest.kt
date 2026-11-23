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

import com.ritense.partnerportal.cases.testForms
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText

/**
 * Every shipped form definition (every `.form.json` in `resources/forms`) against the case configuration
 * bootstrap deploys: its pointers exist in the schema, and its widget tab carries every column it
 * reads — values, `meta.sections`, the behandelaars, and the instance and order columns.
 */
class FormDefinitionTest {
    private val mapper = jacksonObjectMapper()

    // Read off disk rather than copied here: a copy would stop agreeing with what bootstrap deploys.
    private val schema: JsonNode =
        mapper.readTree(Files.readString(Path.of("..", CASE_DIR, "document/definition/tsg-instroom.schema.document-definition.json")))

    private val widgetTabs: JsonNode =
        mapper.readTree(Files.readString(Path.of("..", CASE_DIR, "case/widget-tab/tsg-instroom.case-widget-tab.json")))

    private val caseTabs: JsonNode =
        mapper.readTree(Files.readString(Path.of("..", CASE_DIR, "case/tab/tsg-instroom.case-tab.json")))

    private fun shipped(key: String): FormDefinition = checkNotNull(testForms().form(CASE_DEFINITION, key)) { "No form $key is shipped" }

    @Test
    fun `the case ships the Risicoduiding and the Reviewronde`() {
        testForms().forCase(CASE_DEFINITION).map { it.key } shouldContainExactlyInAnyOrder listOf("risicoduiding", "reviewronde")
        shipped("risicoduiding").instanceColumn shouldBe null
        shipped("reviewronde").instanceColumn shouldBe "meta.instance"
        shipped("reviewronde").orderColumn shouldBe "meta.volgorde"
    }

    @ParameterizedTest
    @MethodSource("forms")
    fun `every pointer resolves against the deployed schema`(key: String) {
        shipped(key).compartments.forEach { compartment ->
            compartment.velden.forEach { veld ->
                withClue("$key: ${compartment.key}.${veld.key} points at ${veld.pointer}") {
                    declares(veld.pointer) shouldBe true
                }
            }
        }
    }

    // `case_widget_tab` has a foreign key to `case_tab`, and the portal draws the form on that tab.
    @ParameterizedTest
    @MethodSource("forms")
    fun `the widget tab is a deployed case tab`(key: String) {
        val tab = shipped(key).widget.tab
        withClue("$key: no case tab $tab") {
            caseTabs.any { it.path("key").asString() == tab } shouldBe true
        }
    }

    @ParameterizedTest
    @MethodSource("forms")
    fun `the task key is a user task of a deployed process`(key: String) {
        val taskKey = shipped(key).taskKey
        val bpmn =
            Path
                .of("..", CASE_DIR, "bpmn")
                .listDirectoryEntries()
                .filter { it.extension == "bpmn" }
                .joinToString("\n") { it.readText() }
        withClue("$key: no userTask $taskKey") {
            Regex("""<(?:bpmn:)?userTask\b[^>]*\bid="${Regex.escape(taskKey)}"""").containsMatchIn(bpmn) shouldBe true
        }
    }

    @ParameterizedTest
    @MethodSource("forms")
    fun `every scalar field has a column in the form's widget, pointing at the same path`(key: String) {
        val definition = shipped(key)
        val columns = scalarColumns(definition)

        definition.compartments.forEach { compartment ->
            compartment.velden.filterNot { it.rijen }.forEach { veld ->
                val column = columnKey(compartment, veld)
                withClue("$key: $column is missing from widget ${definition.widget}") {
                    columns.containsKey(column) shouldBe true
                }
                withClue("$key: $column resolves the wrong path") {
                    columns[column] shouldBe "doc:${veld.pointer}"
                }
            }
        }
    }

    // Without these columns every audience resolves against an empty context, which is silent.
    @ParameterizedTest
    @MethodSource("forms")
    fun `the widget carries the sections and behandelaar columns the audiences resolve against`(key: String) {
        val definition = shipped(key)
        val columns = scalarColumns(definition)

        // Where the case keeps them is the case's business; the columns only have to exist and resolve.
        resolves(key, columns, SECTIONS_COLUMN)
        definition.compartments.mapNotNull { it.sectie }.forEach { resolves(key, columns, behandelaarColumn(it)) }
    }

    @ParameterizedTest
    @MethodSource("forms")
    fun `the widget carries the instance and order columns the definition names`(key: String) {
        val definition = shipped(key)
        val columns = scalarColumns(definition)

        listOfNotNull(definition.instanceColumn, definition.orderColumn).forEach { resolves(key, columns, it) }
    }

    @ParameterizedTest
    @MethodSource("forms")
    fun `every rijen field has a table widget over the same collection, with its columns`(key: String) {
        val definition = shipped(key)
        definition.compartments.forEach { compartment ->
            compartment.velden.filter { it.rijen }.forEach { veld ->
                val widget = tableWidget(definition, rowsWidgetKey(compartment, veld))
                withClue("$key: ${rowsWidgetKey(compartment, veld)} is missing from widget tab ${definition.widget.tab}") {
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

    @ParameterizedTest
    @MethodSource("forms")
    fun `a datum column is exactly a column the schema formats as a date`(key: String) {
        shipped(key).compartments.forEach { compartment ->
            compartment.velden.filter { it.rijen }.forEach { veld ->
                val items = itemsOf(veld.pointer)
                veld.kolommen.forEach { kolom ->
                    val isDate =
                        items
                            .path("properties")
                            .path(kolom.key)
                            .path("format")
                            .asString() == "date"
                    withClue("$key: ${compartment.key}.${veld.key}.${kolom.key} is '${kolom.type}' but the schema says format=$isDate") {
                        (kolom.type == FormKolom.TYPE_DATUM) shouldBe isDate
                    }
                }
            }
        }
    }

    @Test
    fun `a keuze field without opties fails loading`() {
        shouldThrow<IllegalStateException> {
            parse(
                """{"key": "farma", "titel": "Een", "sectie": "farma", "audience": {"write": ["owner"]}, "velden": [
                     {"key": "kosten", "pointer": "/tsg/secties/farma/kosten", "label": "Kosten", "type": "keuze"}]}""",
            )
        }
    }

    @Test
    fun `a duplicate compartment key fails loading`() {
        shouldThrow<IllegalStateException> {
            parse(
                """{"key": "profiel", "titel": "Een", "audience": {"read": ["participants"]}, "velden": []}""",
                """{"key": "profiel", "titel": "Twee", "audience": {"read": ["participants"]}, "velden": []}""",
            )
        }
    }

    @Test
    fun `an audience clause nobody could ever resolve fails loading`() {
        shouldThrow<IllegalStateException> {
            parse("""{"key": "profiel", "titel": "Een", "audience": {"write": ["iedereen"]}, "velden": []}""")
        }
    }

    @Test
    fun `an owner clause without a sectie to read a behandelaar from fails loading`() {
        shouldThrow<IllegalStateException> {
            parse("""{"key": "profiel", "titel": "Een", "audience": {"write": ["owner"]}, "velden": []}""")
        }
    }

    @Test
    fun `a compartment key that would not survive a room key fails loading`() {
        shouldThrow<IllegalStateException> {
            parse("""{"key": "a/b", "titel": "Een", "audience": {"read": ["participants"]}, "velden": []}""")
        }
    }

    @Test
    fun `a definition without its form key fails loading`() {
        shouldThrow<IllegalStateException> {
            FormDefinitionLoader.parse(
                mapper,
                "keyless.form.json",
                """{"caseDefinitionKey": "tsg-instroom", "compartments": []}""".toByteArray(),
            )
        }
    }

    @Test
    fun `two definitions with one key on one case fail loading`() {
        val one = parse("""{"key": "profiel", "titel": "Een", "audience": {"read": ["participants"]}, "velden": []}""")

        shouldThrow<IllegalStateException> { FormDefinitionLoader(listOf(one, one.copy(titel = "Ander"))) }
    }

    @Test
    fun `a room key keeps the bare compartment key for the Risicoduiding without an instance`() {
        FormRoomKey("risicoduiding", "", "farma").stored shouldBe "farma"
        FormRoomKey.parse("farma") shouldBe FormRoomKey("risicoduiding", "", "farma")
        FormRoomKey("reviewronde", "2", "zn").stored shouldBe "reviewronde/2/zn"
        FormRoomKey.parse("reviewronde/2/zn") shouldBe FormRoomKey("reviewronde", "2", "zn")
        FormRoomKey.parse(FormRoomKey("andere", "", "zn").stored) shouldBe FormRoomKey("andere", "", "zn")
        FormRoomKey.parse(FormRoomKey("reviewronde", "2026/1", "zn").stored) shouldBe FormRoomKey("reviewronde", "2026/1", "zn")
    }

    @Test
    fun `a pointer that addresses nothing in the schema is detectable`() {
        // The guard the first test leans on: a wrong pointer has to fail it, or it proves nothing.
        declares("/tsg/rapidReview/ditBestaatNiet") shouldBe false
    }

    private fun parse(vararg compartments: String): FormDefinition =
        FormDefinitionLoader.parse(
            mapper,
            "test.form.json",
            """
            {"caseDefinitionKey": "tsg-instroom", "key": "test", "titel": "Test",
             "widget": {"tab": "test", "widget": "waarden"}, "taskKey": "test",
             "compartments": [${compartments.joinToString(",")}]}
            """.trimIndent().toByteArray(),
        )

    private fun resolves(
        key: String,
        columns: Map<String, String>,
        column: String,
    ) {
        withClue("$key: $column is missing from the form's widget") {
            columns.containsKey(column) shouldBe true
        }
        withClue("$key: $column resolves nothing in the schema") {
            declares(checkNotNull(columns[column]).removePrefix("doc:")) shouldBe true
        }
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

    /** The definition's own `fields` widget: another widget on the same tab is not what it reads. */
    private fun scalarColumns(definition: FormDefinition): Map<String, String> =
        widgetsOf(definition)
            .filter { it.path("type").asString() == "fields" && it.path("key").asString() == definition.widget.widget }
            .flatMap { it.path("properties").path("columns") }
            .flatten()
            .associate { it.path("key").asString() to it.path("value").asString() }

    private fun tableWidget(
        definition: FormDefinition,
        key: String,
    ): JsonNode? = widgetsOf(definition).firstOrNull { it.path("type").asString() == "table" && it.path("key").asString() == key }

    private fun widgetsOf(definition: FormDefinition): List<JsonNode> =
        widgetTabs
            .firstOrNull { it.path("key").asString() == definition.widget.tab }
            ?.path("widgets")
            ?.toList()
            .orEmpty()

    private companion object {
        const val CASE_DEFINITION = "tsg-instroom"

        // Generated by tsg-instroom-case's build.py (`--naar`), not edited here.
        const val CASE_DIR = "valtimo-bootstrap/case/config/case/tsg-instroom/0-0-3"

        @JvmStatic
        fun forms(): List<String> = testForms().forCase(CASE_DEFINITION).map { it.key }.sorted()
    }
}
