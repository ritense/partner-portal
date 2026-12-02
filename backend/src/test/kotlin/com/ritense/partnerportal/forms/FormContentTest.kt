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

    private val bijlagen =
        FormCompartment(
            key = "fms",
            titel = "Sectie beroepsvereniging",
            sectie = "fms",
            audience = FormAudience(write = listOf(FormAudience.OWNER)),
            velden =
                listOf(
                    FormVeld(
                        key = "bijlagen",
                        pointer = "/secties/fms/bijlagen",
                        label = "Bijlagen",
                        type = FormVeld.TYPE_BESTANDEN,
                        extensies = listOf("pdf"),
                    ),
                ),
        )

    private val opinie =
        FormCompartment(
            key = "fms",
            titel = "Sectie beroepsvereniging",
            sectie = "fms",
            audience = FormAudience(write = listOf(FormAudience.OWNER)),
            velden =
                listOf(
                    FormVeld(
                        key = "soortOpinie",
                        pointer = "/secties/fms/soortOpinie",
                        label = "Soort opinie",
                        type = FormVeld.TYPE_KEUZE,
                        opties = listOf(FormOptie("wetenschappelijk", "Wetenschappelijk"), FormOptie("belangen", "Belangen")),
                    ),
                ),
        )

    private val onCase =
        mapOf(
            "f1" to FormFile(resourceId = "f1", naam = "Richtlijn.pdf", grootte = 2048, type = ""),
        )

    private fun contentOf(
        compartment: FormCompartment,
        waarden: String,
        onCase: Map<String, FormFile> = emptyMap(),
    ) = FormContent.partialContent(compartment, mapper.readTree(waarden), mapper, onCase).toString()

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
    fun `a keuze field writes the option's value`() {
        contentOf(opinie, """{"soortOpinie": "belangen"}""") shouldBe """{"secties":{"fms":{"soortOpinie":"belangen"}}}"""
    }

    @Test
    fun `a keuze value that is not one of its options is written as nothing`() {
        contentOf(opinie, """{"soortOpinie": "Belangen"}""") shouldBe """{"secties":{"fms":{"soortOpinie":""}}}"""
    }

    @Test
    fun `a cleared field is an empty string, never null and never absent`() {
        contentOf(fms, """{"plaatsbepaling": "", "ervaring": null}""") shouldBe
            """{"secties":{"fms":{"plaatsbepaling":"","ervaring":""}}}"""
    }

    @Test
    fun `a field the browser did not send is still written, as empty`() {
        contentOf(fms, "{}") shouldBe """{"secties":{"fms":{"plaatsbepaling":"","ervaring":""}}}"""
    }

    @Test
    fun `a key the definition does not declare is not written at all`() {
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

    @Test
    fun `a bestanden field becomes FormIO's own file shape, named by the registry`() {
        contentOf(
            bijlagen,
            """{"bijlagen": [{"resourceId": "f1", "naam": "wat de browser zei.pdf", "grootte": 7, "type": "application/pdf"}]}""",
            onCase,
        ) shouldBe
            """{"secties":{"fms":{"bijlagen":[{"name":"Richtlijn.pdf","originalName":"Richtlijn.pdf","size":2048,""" +
            """"type":"application/pdf","storage":"url","data":{"resourceId":"f1"}}]}}}"""
    }

    @Test
    fun `a file that is not on this case is refused rather than written`() {
        val failure =
            shouldThrow<IllegalArgumentException> {
                contentOf(bijlagen, """{"bijlagen": [{"resourceId": "elders"}]}""", onCase)
            }

        failure.message shouldBe "Bijlage 'elders' is niet aan dit dossier gekoppeld"
    }

    @Test
    fun `a bestanden field with nothing in it becomes an empty array`() {
        contentOf(bijlagen, """{"bijlagen": null}""", onCase) shouldBe """{"secties":{"fms":{"bijlagen":[]}}}"""
    }

    // Array-index removals do survive Valtimo's patch filter, so a shared array would truncate.
    @Test
    fun `no compartment in the shipped definition writes inside another's subtree`() {
        val shipped =
            shippedDefinition()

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

    private fun overlaps(
        one: String,
        other: String,
    ): Boolean = one == other || one.startsWith("$other/") || other.startsWith("$one/")
}
