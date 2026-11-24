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

import com.ritense.partnerportal.api.generated.endpoint.GetCase
import com.ritense.partnerportal.api.generated.endpoint.GetCasePluginTab
import com.ritense.partnerportal.api.generated.endpoint.GetCaseWidgetTab
import com.ritense.partnerportal.api.generated.endpoint.GetCases
import com.ritense.partnerportal.api.generated.endpoint.GetCurrentUser
import com.ritense.partnerportal.api.generated.endpoint.PostCasePluginTabData
import com.ritense.partnerportal.api.generated.model.CurrentUserDto
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.web.bind.annotation.RestController

interface CaseApi :
    GetCases.Handler,
    GetCase.Handler,
    GetCaseWidgetTab.Handler,
    GetCasePluginTab.Handler,
    PostCasePluginTabData.Handler,
    GetCurrentUser.Handler

@RestController
class CaseController(
    private val caseListService: CaseListService,
    private val caseWidgetService: CaseWidgetService,
    private val pluginTabService: PluginTabService,
) : CaseApi {
    override suspend fun getCases(request: GetCases.Request): GetCases.Response<*> =
        GetCases.Response200(
            body =
                caseListService.list(
                    CaseListFilter(
                        soort = request.queries.soort,
                        status = request.queries.status,
                        onlyOpenTasks = request.queries.onlyOpenTasks,
                        q = request.queries.q,
                    ),
                ),
        )

    // One call for the whole header: the tabs the tab bar renders and the participants the
    // Betrokken line names. A case the caller may not see is a neutral 404 — see getById.
    override suspend fun getCase(request: GetCase.Request): GetCase.Response<*> =
        GetCase.Response200(body = caseListService.getById(request.path.caseId))

    override suspend fun getCaseWidgetTab(request: GetCaseWidgetTab.Request): GetCaseWidgetTab.Response<*> =
        GetCaseWidgetTab.Response200(body = caseWidgetService.widgetTab(request.path.caseId, request.path.tabKey))

    // Where an external-plugin tab's iframe points. The portal never composes that URL itself —
    // Valtimo resolves the tab's contentKey into a bundle and answers with it.
    override suspend fun getCasePluginTab(request: GetCasePluginTab.Request): GetCasePluginTab.Response<*> =
        GetCasePluginTab.Response200(body = pluginTabService.pluginTab(request.path.caseId, request.path.tabKey))

    // The frame's own calls, relayed. A 200 here means the relay worked; what the plugin itself
    // answered is the `status` inside the body — see PluginDataResponseDto.
    override suspend fun postCasePluginTabData(request: PostCasePluginTabData.Request): PostCasePluginTabData.Response<*> =
        PostCasePluginTabData.Response200(
            body = pluginTabService.data(request.path.caseId, request.path.tabKey, request.body),
        )

    override suspend fun getCurrentUser(request: GetCurrentUser.Request): GetCurrentUser.Response<*> {
        val principal = SecurityContextHolder.getContext().authentication!!.principal as OidcUser
        return GetCurrentUser.Response200(
            body =
                CurrentUserDto(
                    // username == email in our realm (Resolved Design Question 4), so this is also
                    // the identifier the PBAC rule matched on.
                    username = principal.preferredUsername ?: error("ID token has no preferred_username claim"),
                    displayName =
                        buildString {
                            principal.givenName?.firstOrNull()?.let { append(it).append(". ") }
                            append(principal.familyName ?: principal.preferredUsername)
                        },
                    organisation = principal.getClaimAsString("organisatie"),
                ),
        )
    }
}
