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
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.jacksonObjectMapper

class FormIoDefinitionMapperTest {
    private val mapper = jacksonObjectMapper()

    private fun map(json: String) = FormIoDefinitionMapper.toDefinition("tsg-instroom", mapper.readTree(json))

    private fun form(vararg panels: String) = """{"display": "form", "components": [${panels.joinToString()}]}"""

    private fun panel(
        key: String = "profiel",
        properties: String = """{"write": "role:ROLE_ZIN_COORDINATOR", "read": "participants"}""",
        components: String = textarea(),
        type: String = "panel",
    ) = """{"type": "$type", "key": "$key", "title": "Titel", "properties": $properties, "components": [$components]}"""

    private fun textarea(
        type: String = "textarea",
        properties: String = """{"sourceKey": "doc:/doelgroep"}""",
    ) = """{"type": "$type", "key": "doelgroep", "label": "Doelgroep", "properties": $properties}"""

    @Test
    fun `the shipped form maps onto every compartment with its audience`() {
        val definition = shippedDefinition()

        definition.compartments.map { it.key } shouldBe listOf("profiel", "fms", "zn", "farma", "patienten", "acties", "intern")
        with(definition.compartment("fms")!!) {
            sectie shouldBe "fms"
            audience shouldBe FormAudience(write = listOf("owner"), read = listOf("role:ROLE_ZIN_COORDINATOR"))
            velden.first().pointer shouldBe "/secties/fms/plaatsbepaling"
            velden.first().type shouldBe "textarea"
        }
        with(definition.compartment("acties")!!) {
            sectie shouldBe null
            audience shouldBe FormAudience(write = listOf("participants", "role:ROLE_ZIN_COORDINATOR"))
            velden.single().type shouldBe FormVeld.TYPE_RIJEN
            velden.single().kolommen.map { it.key to it.type } shouldBe
                listOf("actie" to "tekst", "eigenaar" to "tekst", "status" to "tekst", "deadline" to "datum")
        }
        definition
            .compartment("profiel")!!
            .velden
            .single { it.key == "planning" }
            .type shouldBe "text"
    }

    @Test
    fun `a file component becomes a bestanden field whose filePattern is its allowlist`() {
        val veld = shippedDefinition().compartment("fms")!!.velden.single { it.key == "bijlagen" }

        veld.type shouldBe FormVeld.TYPE_BESTANDEN
        veld.pointer shouldBe "/secties/fms/bijlagen"
        veld.extensies shouldBe listOf("pdf", "doc", "docx", "xls", "xlsx", "png", "jpg", "jpeg")
        veld.accepts("Richtlijn.PDF") shouldBe true
        veld.accepts("macro.xlsm") shouldBe false
        veld.accepts("geen-extensie") shouldBe false
    }

    @Test
    fun `a file component without a filePattern accepts anything`() {
        val file = """{"type": "file", "key": "bijlagen", "label": "B", "properties": {"sourceKey": "doc:/doelgroep"}}"""

        val veld =
            map(form(panel(components = file)))
                .compartment("profiel")!!
                .velden
                .single()

        veld.extensies shouldBe emptyList()
        veld.accepts("wat.dan.ook") shouldBe true
    }

    @Test
    fun `a bestanden field's prefill is flattened, and an entry naming no resource is dropped`() {
        val file =
            """{"type": "file", "key": "bijlagen", "label": "B", "properties": {"sourceKey": "doc:/doelgroep"},
                "defaultValue": [
                  {"name": "n.pdf", "originalName": "Richtlijn.pdf", "size": 2048, "type": "application/pdf",
                   "storage": "url", "data": {"resourceId": "f1"}},
                  {"name": "kwijt.pdf", "storage": "url"}
                ]}"""
        val form = mapper.readTree(form(panel(components = file)))

        val waarden = FormIoDefinitionMapper.values(FormIoDefinitionMapper.toDefinition("tsg-instroom", form), form)

        waarden.getValue("profiel").toString() shouldBe
            """{"bijlagen":[{"resourceId":"f1","naam":"Richtlijn.pdf","grootte":2048,"type":"application/pdf"}]}"""
    }

    @Test
    fun `a prefilled form maps to the same definition, carrying no value`() {
        val prefilled = shippedForm().deepCopy()
        prefill(prefilled)

        FormIoDefinitionMapper.toDefinition("tsg-instroom", prefilled) shouldBe shippedDefinition()
    }

    @Test
    fun `the panel prefix is stripped from a field key`() {
        val field = """{"type": "textarea", "key": "profiel_doelgroep", "label": "D", "properties": {"sourceKey": "doc:/doelgroep"}}"""

        map(form(panel(components = field)))
            .compartment("profiel")!!
            .velden
            .single()
            .key shouldBe "doelgroep"
    }

    @Test
    fun `a field key repeated across panels is rejected, because Valtimo's prefill loses it`() {
        shouldThrow<IllegalArgumentException> {
            map(form(panel(), panel(key = "fms", properties = """{"sectie": "fms", "write": "owner"}""")))
        }
    }

    @Test
    fun `a duplicate compartment key is rejected`() {
        shouldThrow<IllegalArgumentException> { map(form(panel(), panel())) }
    }

    @Test
    fun `an audience clause nobody could ever resolve is rejected`() {
        shouldThrow<IllegalArgumentException> { map(form(panel(properties = """{"write": "iedereen"}"""))) }
    }

    @Test
    fun `an owner clause without a sectie to read a behandelaar from is rejected`() {
        shouldThrow<IllegalArgumentException> { map(form(panel(properties = """{"write": "owner"}"""))) }
    }

    @Test
    fun `a top-level component that is not a panel is rejected`() {
        shouldThrow<IllegalArgumentException> { map(form(panel(type = "fieldset"))) }
    }

    @Test
    fun `a field type the portal cannot render is rejected`() {
        shouldThrow<IllegalArgumentException> { map(form(panel(components = textarea(type = "checkbox")))) }
    }

    @Test
    fun `a select becomes a keuze field with its options in the form's order`() {
        val select =
            """{"type": "select", "key": "soortOpinie", "label": "Soort opinie", "properties": {"sourceKey": "doc:/opinie"},
               "dataSrc": "values", "data": {"values": [{"label": "Wetenschappelijk", "value": "wetenschappelijk"},
               {"label": "Belangen", "value": "belangen"}]}}"""

        val veld = map(form(panel(components = select))).compartment("profiel")!!.velden.single()

        veld.type shouldBe FormVeld.TYPE_KEUZE
        veld.opties shouldBe listOf(FormOptie("wetenschappelijk", "Wetenschappelijk"), FormOptie("belangen", "Belangen"))
        veld.allows("belangen") shouldBe true
        veld.allows("") shouldBe true
        veld.allows("Belangen") shouldBe false
    }

    @Test
    fun `a radio becomes a keuzerondjes field with its options`() {
        val radio =
            """{"type": "radio", "key": "gesignaleerd", "label": "Risico", "properties": {"sourceKey": "doc:/risico"},
               "values": [{"label": "Ja", "value": "ja"}, {"label": "Nee", "value": "nee"}]}"""

        val veld = map(form(panel(components = radio))).compartment("profiel")!!.velden.single()

        veld.type shouldBe FormVeld.TYPE_KEUZERONDJES
        veld.opties.map { it.waarde } shouldBe listOf("ja", "nee")
    }

    @Test
    fun `a select without fixed options is rejected rather than drawn empty`() {
        val leeg = """{"type": "select", "key": "k", "label": "K", "properties": {"sourceKey": "doc:/k"}, "data": {"values": []}}"""
        val url =
            """{"type": "select", "key": "k", "label": "K", "properties": {"sourceKey": "doc:/k"}, "dataSrc": "url",
               "data": {"url": "https://example.org/opties"}}"""

        shouldThrow<IllegalArgumentException> { map(form(panel(components = leeg))) }
        shouldThrow<IllegalArgumentException> { map(form(panel(components = url))) }
    }

    @Test
    fun `a field without a doc sourceKey is rejected`() {
        shouldThrow<IllegalArgumentException> { map(form(panel(components = textarea(properties = "{}")))) }
        shouldThrow<IllegalArgumentException> {
            map(form(panel(components = textarea(properties = """{"sourceKey": "pv:doelgroep"}"""))))
        }
    }

    private fun prefill(node: JsonNode) {
        if (node.isArray) (0 until node.size()).forEach { prefill(node.get(it)) }
        if (node is ObjectNode) {
            if (node.has("key")) node.put("defaultValue", "geheim")
            prefill(node.path("components"))
        }
    }
}
