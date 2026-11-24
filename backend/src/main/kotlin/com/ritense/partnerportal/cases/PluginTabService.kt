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

import com.ritense.partnerportal.api.generated.model.PluginDataRequestDto
import com.ritense.partnerportal.api.generated.model.PluginDataResponseDto
import com.ritense.partnerportal.api.generated.model.PluginTabDto
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.valtimo.ValtimoClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.MediaType
import org.springframework.security.access.AccessDeniedException
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI

/**
 * Where an `external_plugin` case tab's iframe points, and the relay for every call that frame
 * then wants to make.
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
    @param:Qualifier("pluginHostRestClient") private val pluginHost: RestClient,
    private val mapper: ObjectMapper,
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

    /**
     * One call the plugin's frame wanted to make, relayed to the plugin's own backend.
     *
     * The frame holds no credential — it is sandboxed at an opaque origin — so it emits a
     * `proxyRequest` and the browser posts it here. This is where the identity is attached, and
     * it is attached twice over: [pluginTab] re-asks whether this user may see this case (so a
     * refusal is the same neutral 404 the tab itself gives, before a token is minted), and the
     * user token the host receives is minted with the partner's own Valtimo token, so
     * `gzacApi.asUser` inside the sandbox runs as them. The portal decides nothing about the
     * conversation; Valtimo's PBAC does, twice, from both ends.
     *
     * The plugin's own status rides inside the answer rather than becoming the HTTP status — see
     * the note on `PluginDataResponseDto` — so a 403 from the sandbox is a successful relay of a
     * refusal, not a failed relay.
     */
    fun data(
        caseId: String,
        tabKey: String,
        request: PluginDataRequestDto,
    ): PluginDataResponseDto {
        val tab = pluginTab(caseId, tabKey)
        val payload =
            mapOf(
                "configurationId" to tab.configurationId,
                "method" to request.method,
                "path" to request.path,
                // Raw JSON in, raw JSON out: the portal carries the plugin's shapes without
                // learning any of them. An absent query or body is absent here too, which is
                // what the SDK sends and so what the plugin's handlers expect.
                "query" to request.query?.let { json(it) },
                "body" to request.body?.let { json(it) },
                "context" to json(tab.context),
                "userToken" to valtimo.mintUserToken(tab.configurationId),
            ).filterValues { it != null }

        return pluginHost
            .post()
            .uri(dataPath(tab.bundleUrl))
            .contentType(MediaType.APPLICATION_JSON)
            .body(payload)
            .exchange { _, response ->
                PluginDataResponseDto(
                    status = response.statusCode.value().toLong(),
                    // Verbatim, including an error body: the plugin's SDK reads `body.error` out
                    // of it and draws its own message, which is more use than one of ours.
                    body = response.bodyTo(String::class.java)?.ifBlank { null } ?: "null",
                )
            }
    }

    private fun json(raw: String): JsonNode = mapper.readTree(raw)

    /**
     * `…/plugins/{id}/{version}/bundles/{bundle}.html` → `…/plugins/{id}/{version}/data`, the
     * same derivation Valtimo's own iframe host makes.
     *
     * Only the path is taken. The authority is the BFF's own
     * `partnerportal.plugin-host.base-url`, because the authority in a `bundleUrl` is chosen for
     * a browser's sake — one name that resolves to loopback outside compose and to the container
     * inside it — and the relay should not depend on that trick holding.
     */
    private fun dataPath(bundleUrl: String): String {
        val path = URI.create(bundleUrl).path ?: ""
        val base = path.substringBefore(BUNDLES_SEGMENT, missingDelimiterValue = "")
        require(base.isNotBlank()) { "bundleUrl '$bundleUrl' names no plugin bundle" }
        return "$base/data"
    }

    private companion object {
        const val BUNDLES_SEGMENT = "/bundles/"
    }
}
