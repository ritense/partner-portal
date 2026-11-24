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
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.jacksonObjectMapper

class FormDefinitionTest {
    private val mapper = jacksonObjectMapper()
    private val shipped = FormBundle.shipped()

    @Test
    fun `the shipped bundle's form tabs are all consistent`() {
        withClue(FormBundleCheck.problems(shipped).joinToString("\n")) {
            FormBundleCheck.problems(shipped).shouldBeEmpty()
        }
    }

    @Test
    fun `the shipped bundle has the two form tabs the demo relies on`() {
        val tabs =
            shipped.formTaskIds
                .mapNotNull { FormTaskKey.parse(it, "form-") }
                .map { it.tab }
                .toSet()

        tabs shouldBe setOf("risicoduiding", "uitvoeringsplan")
        FormIoDefinitionMapper.tabTitle(shipped.forms.getValue("tsg-instroom-risicoduiding")) shouldBe "Risicoduiding"
        FormIoDefinitionMapper.tabTitle(shipped.forms.getValue("tsg-instroom-uitvoeringsplan")) shouldBe "Uitvoeringsplan"
    }

    @Test
    fun `a tab whose tasks link to different forms is caught`() {
        val bundle = shipped.copy(links = shipped.links + ("form-uitvoeringsplan-zn" to "tsg-instroom-risicoduiding"))

        FormBundleCheck.problems(bundle) shouldContain
            "Tab uitvoeringsplan links its tasks to different forms: [tsg-instroom-risicoduiding, tsg-instroom-uitvoeringsplan]"
    }

    @Test
    fun `a form task without a process link is caught`() {
        val bundle = shipped.copy(links = shipped.links - "form-uitvoeringsplan-zn")

        FormBundleCheck.problems(bundle) shouldContain "form-uitvoeringsplan-zn has no process link to a form"
    }

    @Test
    fun `two forms writing the same path are caught, nested paths too`() {
        val same = withSourceKey("tsg-instroom-uitvoeringsplan", "plan", 0, "doc:/doelgroep")
        val nested = withSourceKey("tsg-instroom-uitvoeringsplan", "plan", 0, "doc:/rapidReview")

        FormBundleCheck.problems(same).any { it.startsWith("Forms ") && it.contains("/doelgroep") } shouldBe true
        FormBundleCheck.problems(nested).any { it.startsWith("Forms ") && it.contains("/rapidReview") } shouldBe true
    }

    @Test
    fun `a section panel without its task, and a task without its panel, are caught`() {
        val bundle = shipped.copy(formTaskIds = shipped.formTaskIds - "form-uitvoeringsplan-farma" + "form-uitvoeringsplan-fms")

        FormBundleCheck.problems(bundle) shouldContain
            "Form tsg-instroom-uitvoeringsplan has a panel for section farma but there is no task form-uitvoeringsplan-farma"
        FormBundleCheck.problems(
            bundle.copy(links = bundle.links + ("form-uitvoeringsplan-fms" to "tsg-instroom-uitvoeringsplan")),
        ) shouldContain
            "Task form-uitvoeringsplan-fms has no panel in form tsg-instroom-uitvoeringsplan"
    }

    @Test
    fun `a pointer the schema does not declare is caught`() {
        val bundle = withSourceKey("tsg-instroom-uitvoeringsplan", "plan", 0, "doc:/uitvoeringsplan/plan/bestaatNiet")

        FormBundleCheck
            .problems(
                bundle,
            ).any { it.contains("/uitvoeringsplan/plan/bestaatNiet, which the schema does not declare") } shouldBe
            true
    }

    @Test
    fun `a form that does not map, such as one without tabTitle, is caught`() {
        val form = shipped.forms.getValue("tsg-instroom-uitvoeringsplan").deepCopy() as ObjectNode
        (form.path("components").path(0).path("properties") as ObjectNode).remove("tabTitle")
        val bundle = shipped.copy(forms = shipped.forms + ("tsg-instroom-uitvoeringsplan" to form))

        FormBundleCheck.problems(bundle).any { it.startsWith("Form tsg-instroom-uitvoeringsplan does not map") } shouldBe true
    }

    private fun withSourceKey(
        formName: String,
        panel: String,
        field: Int,
        sourceKey: String,
    ): FormBundle {
        val form = shipped.forms.getValue(formName).deepCopy() as ObjectNode
        val components = form.path("components")
        val target = (0 until components.size()).map { components.get(it) }.first { it.path("key").asString() == panel }
        (target.path("components").path(field).path("properties") as ObjectNode).put("sourceKey", sourceKey)
        return shipped.copy(forms = shipped.forms + (formName to form as JsonNode))
    }
}
