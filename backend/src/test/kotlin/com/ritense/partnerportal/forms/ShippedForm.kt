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

/**
 * A representative form tab: the risicoduiding form of the first TSG bundle, kept as a fixture so the
 * mapper and access tests do not move with the shipped bundle. FormDefinitionTest checks the bundle.
 */
fun shippedForm(): JsonNode =
    jacksonObjectMapper().readTree(
        Files.readString(Path.of("src/test/resources/forms/risicoduiding-voorbeeld.form.json")),
    )

fun shippedDefinition(): FormDefinition = FormIoDefinitionMapper.toDefinition("tsg-instroom", shippedForm())
