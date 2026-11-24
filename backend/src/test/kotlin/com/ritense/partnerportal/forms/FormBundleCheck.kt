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
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.nio.file.Files
import java.nio.file.Path

/** What bootstrap deploys, as far as form tabs are concerned. */
data class FormBundle(
    val schema: JsonNode,
    val formTaskIds: Set<String>,
    /** activityId -> formDefinitionName. */
    val links: Map<String, String>,
    /** form name -> FormIO JSON. */
    val forms: Map<String, JsonNode>,
) {
    companion object {
        /** The case's one version directory: the bundle is built elsewhere and copied in whole. */
        private val root: Path =
            Files.list(Path.of("..", "valtimo-bootstrap/case/config/case/tsg-instroom")).use { versions ->
                versions.toList().single()
            }

        fun shipped(): FormBundle {
            val mapper = jacksonObjectMapper()
            // Every process of the case, not just the main one: a form task in a side process (the
            // reviewronde) opens a form tab just the same.
            fun each(dir: String) = Files.list(root.resolve(dir)).use { files -> files.toList().sorted().map(Files::readString) }
            return FormBundle(
                schema =
                    mapper.readTree(
                        Files.readString(root.resolve("document/definition/tsg-instroom.schema.document-definition.json")),
                    ),
                formTaskIds =
                    each("bpmn")
                        .flatMap { bpmn -> Regex("""<bpmn:userTask id="(form-[^"]+)"""").findAll(bpmn).map { it.groupValues[1] } }
                        .toSet(),
                links =
                    each("process-link")
                        .flatMap { mapper.readTree(it).toList() }
                        .associate { it.path("activityId").asString() to it.path("formDefinitionName").asString() },
                forms =
                    Files.list(root.resolve("form")).use { files ->
                        files
                            .toList()
                            .associate { it.fileName.toString().removeSuffix(".form.json") to mapper.readTree(Files.readString(it)) }
                    },
            )
        }
    }
}

/** Every rule a form tab's configuration must satisfy before the portal can draw it. Empty is good. */
object FormBundleCheck {
    private const val PREFIX = "form-"

    fun problems(bundle: FormBundle): List<String> {
        val problems = mutableListOf<String>()
        val tasksByTab = bundle.formTaskIds.mapNotNull { FormTaskKey.parse(it, PREFIX) }.groupBy { it.tab }

        val formByTab =
            tasksByTab
                .mapNotNull { (tab, keys) ->
                    val names = keys.map { bundle.links["$PREFIX$tab-${it.sectie}"] }
                    keys.zip(names).filter { it.second == null }.forEach { (key, _) ->
                        problems += "$PREFIX$tab-${key.sectie} has no process link to a form"
                    }
                    val distinct = names.filterNotNull().toSet()
                    when {
                        distinct.size > 1 -> {
                            problems += "Tab $tab links its tasks to different forms: ${distinct.sorted()}"
                            null
                        }
                        distinct.isEmpty() -> null
                        else -> tab to distinct.single()
                    }
                }.toMap()

        val definitions =
            formByTab.mapNotNull { (tab, name) ->
                val form =
                    bundle.forms[name]
                        ?: return@mapNotNull null.also { problems += "Tab $tab links to form $name, which is not in the bundle" }
                runCatching {
                    FormIoDefinitionMapper.tabTitle(form)
                    FormIoDefinitionMapper.toDefinition("tsg-instroom", form)
                }.fold(
                    onSuccess = { Triple(tab, name, it) },
                    onFailure = {
                        problems += "Form $name does not map: ${it.message}"
                        null
                    },
                )
            }

        definitions.forEach { (tab, name, definition) ->
            val sections = definition.compartments.mapNotNull { it.sectie }.toSet()
            val tasks = tasksByTab.getValue(tab).map { it.sectie }.toSet()
            (sections - tasks).forEach { problems += "Form $name has a panel for section $it but there is no task $PREFIX$tab-$it" }
            (tasks - sections).forEach { problems += "Task $PREFIX$tab-$it has no panel in form $name" }

            definition.compartments.forEach { compartment ->
                compartment.velden.forEach { veld ->
                    if (!declares(bundle.schema, veld.pointer)) {
                        problems +=
                            "Form $name: ${compartment.key}.${veld.key} points at ${veld.pointer}, which the schema does not declare"
                    }
                    veld.kolommen.forEach { kolom ->
                        val isDate =
                            itemsOf(bundle.schema, veld.pointer)
                                .path("properties")
                                .path(kolom.key)
                                .path("format")
                                .asString() == "date"
                        if ((kolom.type == FormKolom.TYPE_DATUM) != isDate) {
                            problems +=
                                "Form $name: column ${veld.key}.${kolom.key} is '${kolom.type}' but the schema's date format says $isDate"
                        }
                    }
                }
            }
        }

        // Two forms writing one path would overwrite each other at vaststellen, nested paths included.
        val pointers =
            definitions.flatMap { (_, name, definition) ->
                definition.compartments.flatMap { c ->
                    c.velden.map {
                        name to
                            it.pointer
                    }
                }
            }
        pointers.forEachIndexed { i, (formA, a) ->
            pointers.drop(i + 1).filter { (formB, b) -> formA != formB && overlaps(a, b) }.forEach { (formB, b) ->
                problems += "Forms $formA and $formB both write $a / $b"
            }
        }
        return problems
    }

    private fun overlaps(
        a: String,
        b: String,
    ) = a == b || a.startsWith("$b/") || b.startsWith("$a/")

    private fun declares(
        schema: JsonNode,
        pointer: String,
    ): Boolean {
        var node = schema
        pointer.trim('/').split('/').forEach { segment ->
            node = node.path("properties").path(segment)
            if (node.isMissingNode) return false
        }
        return true
    }

    private fun itemsOf(
        schema: JsonNode,
        pointer: String,
    ): JsonNode {
        var node = schema
        pointer.trim('/').split('/').forEach { node = node.path("properties").path(it) }
        return node.path("items")
    }
}
