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

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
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

    private val bundle = Path.of("..", "valtimo-bootstrap/case/config/case/tsg-instroom/1-0-0")

    private val formTaskIds: Set<String> =
        Regex("""<bpmn:userTask id="(form-[^"]+)"""")
            .findAll(Files.readString(bundle.resolve("bpmn/tsg-instroom.bpmn")))
            .map { it.groupValues[1] }
            .toSet()

    private val formLinks: Map<String, String> =
        mapper
            .readTree(Files.readString(bundle.resolve("process-link/tsg-instroom.process-link.json")))
            .toList()
            .associate { it.path("activityId").asString() to it.path("formDefinitionName").asString() }

    private val shipped: FormDefinition =
        shippedDefinition()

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
    fun `every section panel has a form task in the BPMN, linked to this form`() {
        shipped.compartments.mapNotNull { it.sectie }.forEach { sectie ->
            val task = "form-$TAB-$sectie"
            withClue("$task is missing from the BPMN") { (task in formTaskIds) shouldBe true }
            withClue("$task is not linked to $FORM") { formLinks[task] shouldBe FORM }
        }
    }

    @Test
    fun `every form task of this tab is a section the form has a panel for`() {
        val sections = shipped.compartments.mapNotNull { it.sectie }.toSet()

        formTaskIds.mapNotNull { FormTaskKey.parse(it, "form-") }.filter { it.tab == TAB }.forEach {
            withClue("form-$TAB-${it.sectie} has no panel") { (it.sectie in sections) shouldBe true }
        }
    }

    @Test
    fun `the form names its tab`() {
        FormIoDefinitionMapper.tabTitle(shippedForm()) shouldBe "Risicoduiding"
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

    private companion object {
        const val TAB = "risicoduiding"
        const val FORM = "tsg-instroom-risicoduiding"
    }
}
