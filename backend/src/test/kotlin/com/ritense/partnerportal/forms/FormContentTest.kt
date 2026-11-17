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
import tools.jackson.module.kotlin.jacksonObjectMapper

class FormContentTest {
    private val mapper = jacksonObjectMapper()

    private val fms =
        FormCompartment(
            key = "fms",
            titel = "Sectie beroepsvereniging",
            sectie = "fms",
            audience = FormAudience(write = listOf(FormAudience.OWNER)),
            velden =
                listOf(
                    FormVeld("plaatsbepaling", "/secties/fms/plaatsbepaling", "Plaatsbepaling", "textarea"),
                    FormVeld("ervaring", "/secties/fms/ervaring", "Ervaring", "textarea"),
                ),
        )

    private val acties =
        FormCompartment(
            key = "acties",
            titel = "Beheersacties",
            audience = FormAudience(write = listOf(FormAudience.PARTICIPANTS)),
            velden =
                listOf(
                    FormVeld(
                        key = "controlActions",
                        pointer = "/controlActions",
                        label = "Beheersacties",
                        type = FormVeld.TYPE_RIJEN,
                        kolommen = listOf(FormKolom("actie", "Actie"), FormKolom("eigenaar", "Eigenaar")),
                    ),
                ),
        )

    private fun contentOf(
        compartment: FormCompartment,
        waarden: String,
    ) = FormContent.partialContent(compartment, mapper.readTree(waarden), mapper).toString()

    @Test
    fun `a compartment's pointers become one nested partial object`() {
        val content =
            contentOf(
                fms,
                """{"plaatsbepaling": "Tweedelijns, na platinum", "ervaring": "Drie centra"}""",
            )

        content shouldBe
            """{"secties":{"fms":{"plaatsbepaling":"Tweedelijns, na platinum","ervaring":"Drie centra"}}}"""
    }

    @Test
    fun `a cleared field is an empty string, never null and never absent`() {
        // Null would fail "type": "string" against the draft-07 schema, and leaving the key out
        // would leave the old value standing — Valtimo applies only the difference.
        contentOf(fms, """{"plaatsbepaling": "", "ervaring": null}""") shouldBe
            """{"secties":{"fms":{"plaatsbepaling":"","ervaring":""}}}"""
    }

    @Test
    fun `a field the browser did not send is still written, as empty`() {
        contentOf(fms, "{}") shouldBe """{"secties":{"fms":{"plaatsbepaling":"","ervaring":""}}}"""
    }

    @Test
    fun `a key the definition does not declare is not written at all`() {
        // The write is built from the deployed definition rather than from the posted object, so
        // no browser can reach a key — behandelaar above all — that is not a form field.
        contentOf(fms, """{"plaatsbepaling": "x", "ervaring": "y", "behandelaar": "ik@example.com"}""") shouldBe
            """{"secties":{"fms":{"plaatsbepaling":"x","ervaring":"y"}}}"""
    }

    @Test
    fun `a rijen field becomes an array of objects holding only its own columns`() {
        contentOf(
            acties,
            """{"controlActions": [{"actie": "Start- en stopcriteria", "eigenaar": "ZIN", "nonsens": 1}]}""",
        ) shouldBe """{"controlActions":[{"actie":"Start- en stopcriteria","eigenaar":"ZIN"}]}"""
    }

    @Test
    fun `a rijen field with nothing in it becomes an empty array`() {
        contentOf(acties, """{"controlActions": "niet eens een lijst"}""") shouldBe """{"controlActions":[]}"""
    }

    /**
     * The constraint the whole write path rests on: Valtimo's diff-merge can only keep two
     * compartments out of each other's way if their subtrees are disjoint, and array-index
     * removals survive its patch filter, so two compartments sharing an array would truncate each
     * other.
     */
    @Test
    fun `no compartment in the shipped definition writes inside another's subtree`() {
        val shipped =
            FormDefinitionLoader.parse(
                mapper,
                "tsg-instroom.form.json",
                checkNotNull(javaClass.getResourceAsStream("/forms/tsg-instroom.form.json")).readAllBytes(),
            )

        val pointers = shipped.compartments.flatMap { c -> c.velden.map { c.key to it.pointer } }
        pointers.forEach { (compartment, pointer) ->
            pointers
                .filterNot { it.first == compartment }
                .forEach { (other, otherPointer) ->
                    withClue("$compartment's $pointer overlaps $other's $otherPointer") {
                        overlaps(pointer, otherPointer) shouldBe false
                    }
                }
        }
    }

    // Equal, or one a prefix of the other at a segment boundary.
    private fun overlaps(
        one: String,
        other: String,
    ): Boolean = one == other || one.startsWith("$other/") || other.startsWith("$one/")
}
