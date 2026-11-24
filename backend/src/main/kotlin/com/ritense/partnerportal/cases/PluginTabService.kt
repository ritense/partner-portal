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

package com.ritense.partnerportal.cases

import com.ritense.partnerportal.api.generated.model.PluginTabDto
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.valtimo.ValtimoClient
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientResponseException

/**
 * Where an `external_plugin` case tab's iframe points, forwarded from Valtimo.
 *
 * It takes [CaseWidgetService]'s posture beside it: the portal models only what it needs to mount
 * a frame, and carries the plugin's `context` as raw JSON because it hands it straight back to the
 * plugin. Two differences from the widgets path are deliberate:
 *
 * - [CaseDetailService.requireVisible] runs **first**, against the PBAC-filtered case list. Valtimo
 *   does case-scope `/external-plugin-tab/{tab}` — a partner off the case gets 403 there too — but
 *   the portal asks its own question first, the way every other case-scoped read here does, and so
 *   does not depend on an upstream behaviour it does not control.
 * - Every refusal collapses into the portal's neutral 404, including the `AccessDeniedException`
 *   [CaseDetailService.requireVisible] raises. A 403 here would confirm the case exists, and the
 *   existence of a conversation tab on a named case is exactly the kind of thing that should not
 *   leak. The documents endpoints answer 403 because their case is already known to the caller;
 *   this one is reached by id like the widgets tab, so it answers like the widgets tab.
 */
@Service
class PluginTabService(
    private val valtimo: ValtimoClient,
    private val caseDetailService: CaseDetailService,
) {
    fun pluginTab(
        caseId: String,
        tabKey: String,
    ): PluginTabDto =
        try {
            caseDetailService.requireVisible(caseId)
            val tab = valtimo.externalPluginTab(caseId, tabKey)
            PluginTabDto(
                bundleUrl = tab.path("bundleUrl").asString(),
                configurationId = tab.path("configurationId").asString(),
                // Forwarded verbatim: it goes into the plugin's `init` message unchanged, and from
                // there into every data call the frame makes.
                context = tab.path("context").toString(),
            )
        } catch (exception: AccessDeniedException) {
            throw CaseNotFoundException(caseId)
        } catch (exception: RestClientResponseException) {
            if (exception.statusCode.value() == 403 || exception.statusCode.value() == 404) {
                throw CaseNotFoundException(caseId)
            }
            throw exception
        }
}
