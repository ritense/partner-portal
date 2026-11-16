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

package com.ritense.partnerportal.valtimo

import com.ritense.partnerportal.config.PartnerPortalProperties
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient

/**
 * The only outbound surface in the slice. PBAC is applied in SQL on these queries; a denial
 * shrinks the result, it never throws.
 */
@Component
class ValtimoClient(
    private val rest: RestClient,
    private val props: PartnerPortalProperties,
) {
    /**
     * This is the case-list endpoint, not `/api/v1/document-search`, because a document's
     * `content` is absent from every REST representation Valtimo offers — see the Key Discovery.
     * Each row comes back as `items: [{key, value}]`, one entry per configured list column, so the
     * columns the PP renders are configuration in Valtimo rather than code here.
     */
    fun searchCases(): List<ValtimoCaseRow> =
        rest
            .post()
            .uri {
                it
                    .path("/api/v1/case/{key}/search")
                    .queryParam("page", 0)
                    .queryParam("size", props.valtimo.pageSize)
                    .build(props.case.definitionKey)
            }.contentType(MediaType.APPLICATION_JSON)
            .body("{}")
            .retrieve()
            .body(object : ParameterizedTypeReference<RestPage<ValtimoCaseRow>>() {})!!
            .content

    /** `TaskExtended` carries `caseDocumentId`, so one call yields every per-case count. */
    fun myOpenTasks(): List<ValtimoTask> =
        rest
            .get()
            .uri {
                it
                    .path("/api/v2/task")
                    .queryParam("filter", props.valtimo.taskFilter)
                    .queryParam("page", 0)
                    .queryParam("size", props.valtimo.pageSize)
                    .build()
            }.retrieve()
            .body(object : ParameterizedTypeReference<RestPage<ValtimoTask>>() {})!!
            .content

    fun internalStatuses(): List<ValtimoInternalStatus> =
        rest
            .get()
            .uri("/api/v1/case-definition/{key}/internal-status", props.case.definitionKey)
            .retrieve()
            .body(object : ParameterizedTypeReference<List<ValtimoInternalStatus>>() {})!!

    /**
     * The tabs configured for one case, as the current partner may see them: Valtimo filters this
     * by the user's `CaseTab` view permission, so a partner who cannot see the case gets an empty
     * list rather than another case's tabs.
     */
    fun caseTabs(documentId: String): List<ValtimoCaseTab> =
        rest
            .get()
            .uri("/api/v1/document/{id}/tab", documentId)
            .retrieve()
            .body(object : ParameterizedTypeReference<List<ValtimoCaseTab>>() {})!!
}
