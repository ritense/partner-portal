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
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import java.net.URI

/**
 * The only outbound surface in the slice. PBAC is applied in SQL on these queries; a denial
 * shrinks the result, it never throws — with one exception, noted on [resourceBytes].
 */
@Component
class ValtimoClient(
    @param:Qualifier("valtimoRestClient") private val rest: RestClient,
    @param:Qualifier("objectStoreRestClient") private val objectStore: RestClient,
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
     * The files on a case. There is no `GET /api/v1/document/{id}/resource` — that path does not
     * exist, and its 403 is the same default deny any unrouted path returns. The file list is the
     * `relatedFiles` array embedded in the case document itself, which a partner reads on `view`
     * alone. This call *does* throw on a denial, unlike the searches above: asking for a specific
     * case the user may not see is a 403 from Valtimo, which the exception handler passes through.
     */
    fun caseFiles(caseId: String): List<ValtimoRelatedFile> =
        rest
            .get()
            .uri("/api/v1/document/{id}", caseId)
            .retrieve()
            .body(ValtimoCaseDocument::class.java)
            ?.relatedFiles
            .orEmpty()

    /**
     * The bytes of one registered file, in two hops.
     *
     * Valtimo serves no bytes of its own — `/api/v1/resource/{id}/download` is absent from
     * `s3-resource`'s security configuration and 403s for everyone, admin included. What it does
     * serve is a second pre-signed URL, which the portal then fetches itself, server-side, from
     * inside the compose network. No bucket credential is involved on this side and the URL never
     * reaches a browser.
     *
     * Two things this must not do. It must not rewrite the URL: the store signs the Host header,
     * so re-pointing it is `SignatureDoesNotMatch` rather than a convenience. And it must not
     * carry the user's Valtimo token to the store — hence [objectStore], a plain client with no
     * interceptor, where an `Authorization` header would collide with the query signature.
     *
     * **`GET /api/v1/resource/{id}` applies no PBAC at all**: any authenticated Valtimo user can
     * resolve any resource id. The case-scoped check therefore lives in the caller, which is why
     * this is a low-level read and not the endpoint's whole implementation.
     */
    fun resourceBytes(resourceId: String): ValtimoResourceContent {
        val resource =
            rest
                .get()
                .uri("/api/v1/resource/{id}", resourceId)
                .retrieve()
                .body(ValtimoResourceUrl::class.java)
                ?: error("Valtimo returned no pre-signed URL for resource $resourceId")

        return ValtimoResourceContent(
            fileName = resource.resource.name,
            bytes =
                objectStore
                    .get()
                    // URI, not a URI template: the signature covers the percent-encoding too,
                    // and a template would re-encode the `%20`s in a filename.
                    .uri(URI.create(resource.url))
                    .retrieve()
                    .body(ByteArray::class.java)
                    ?: ByteArray(0),
        )
    }
}
