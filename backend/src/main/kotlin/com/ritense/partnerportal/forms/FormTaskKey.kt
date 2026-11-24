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

/** `<prefix><tab>-<sectie>`, e.g. `form-risicoduiding-fms`: the task is section `fms` of form tab `risicoduiding`. */
data class FormTaskKey(
    val tab: String,
    val sectie: String,
) {
    companion object {
        fun parse(
            taskDefinitionKey: String?,
            prefix: String,
        ): FormTaskKey? {
            val rest = taskDefinitionKey?.takeIf { it.startsWith(prefix) }?.removePrefix(prefix) ?: return null
            val tab = rest.substringBeforeLast('-', missingDelimiterValue = "")
            val sectie = rest.substringAfterLast('-', missingDelimiterValue = "")
            return if (tab.isEmpty() || sectie.isEmpty()) null else FormTaskKey(tab, sectie)
        }
    }
}
