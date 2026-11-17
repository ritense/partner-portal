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
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import java.net.URI

/**
 * The only outbound surface. Valtimo applies PBAC in SQL on the searches, so a denial shrinks the
 * result rather than throwing; elsewhere a denial is a 403. [resourceBytes] is not authorized by
 * Valtimo at all.
 */
@Component
class ValtimoClient(
    @param:Qualifier("valtimoRestClient") private val rest: RestClient,
    @param:Qualifier("objectStoreRestClient") private val objectStore: RestClient,
    @param:Qualifier("valtimoBackgroundRestClient") private val background: RestClient,
    private val props: PartnerPortalProperties,
) {
    /**
     * The case-list endpoint, not `/api/v1/document-search`: a document's `content` is absent from
     * every REST representation Valtimo offers.
     */
    fun searchCases(): List<ValtimoCaseRow> = searchCases(rest, bearer = null)

    /** The same search off a request thread, where `SecurityContextHolder` is empty. */
    fun searchCasesAs(accessToken: String): List<ValtimoCaseRow> = searchCases(background, bearer = accessToken)

    private fun searchCases(
        client: RestClient,
        bearer: String?,
    ): List<ValtimoCaseRow> =
        client
            .post()
            .uri {
                it
                    .path("/api/v1/case/{key}/search")
                    .queryParam("page", 0)
                    .queryParam("size", props.valtimo.pageSize)
                    .build(props.case.definitionKey)
            }.contentType(MediaType.APPLICATION_JSON)
            .apply { bearer?.let { token -> headers { headers -> headers.setBearerAuth(token) } } }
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
     * exist; the file list is the `relatedFiles` array embedded in the case document.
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
     * The Risicoduiding form's current values, as a flat map of column key to resolved value.
     *
     * A widget, because `GET /api/v1/document/{id}` does **not** carry the document's `content` —
     * probed against the running 13.53.0 with a partner's and an admin's token, and
     * `POST /api/v1/document-search` is the same. Widget data is the one REST path that reaches
     * inside a document, and it reaches only where a `doc:` path was deployed to point.
     */
    fun formValues(caseId: String): JsonNode = formValues(rest, caseId, bearer = null)

    /** The same answer off a request thread, for the socket re-check — see [searchCasesAs]. */
    fun formValuesAs(
        caseId: String,
        accessToken: String,
    ): JsonNode = formValues(background, caseId, bearer = accessToken)

    private fun formValues(
        client: RestClient,
        caseId: String,
        bearer: String?,
    ): JsonNode =
        client
            .get()
            .uri(
                "/api/v1/document/{id}/widget-tab/{tab}/widget/{widget}",
                caseId,
                props.case.formWidget.tabKey,
                props.case.formWidget.widgetKey,
            ).apply { bearer?.let { token -> headers { headers -> headers.setBearerAuth(token) } } }
            .retrieve()
            .body(JsonNode::class.java)!!

    /**
     * One repeating field's rows, from a `table` widget of its own: a `fields` widget flattens
     * what it resolves and could not carry an array of objects. `size` is explicit because the
     * endpoint's own default is five rows, and a form must show all of them.
     */
    fun formRows(
        caseId: String,
        widgetKey: String,
    ): JsonNode =
        rest
            .get()
            .uri {
                it
                    .path("/api/v1/document/{id}/widget-tab/{tab}/widget/{widget}")
                    .queryParam("page", 0)
                    .queryParam("size", props.valtimo.pageSize)
                    .build(caseId, props.case.formWidget.tabKey, widgetKey)
            }.retrieve()
            .body(JsonNode::class.java)
            ?.path("content")
            ?: error("Valtimo returned no rows for widget $widgetKey on case $caseId")

    /**
     * Writes one compartment's values onto the case document, as the user, under `MODIFY`.
     *
     * [content] is a partial object and Valtimo diff-merges it, so only the keys it names are
     * touched. Probed against the running 13.53.0: a sibling key, another compartment's subtree
     * and `behandelaar` all survive untouched, and the write is snapshotted against the partner
     * who made it.
     *
     * The 400 is read rather than thrown because this is the one Valtimo endpoint the portal
     * calls that reports business failures in the body — see [ValtimoFailure].
     */
    fun modifyDocument(
        caseId: String,
        content: JsonNode,
    ) {
        val answer =
            rest
                .put()
                .uri("/api/v1/document")
                .contentType(MediaType.APPLICATION_JSON)
                .body(ValtimoModifyDocument(documentId = caseId, content = content))
                .retrieve()
                .onStatus({ it == HttpStatus.BAD_REQUEST }) { _, _ -> }
                .body(JsonNode::class.java)
                ?: error("Valtimo answered the write to case $caseId with no body")

        val errors = answer.path("errors").mapNotNull { it.takeIf { node -> node.isString }?.asString() }
        if (errors.isNotEmpty()) throw ValtimoRejectedException(ValtimoFailure.FieldErrors(errors))
    }

    /**
     * The bytes of one registered file, in two hops: `/api/v1/resource/{id}/download` is absent
     * from `s3-resource`'s security configuration and 403s for everyone, so Valtimo serves a
     * pre-signed URL that the portal fetches server-side. The URL must not be rewritten (the store
     * signs the Host header) and must not carry the user's token, hence the bare [objectStore].
     *
     * **`GET /api/v1/resource/{id}` applies no PBAC at all**: any authenticated Valtimo user can
     * resolve any resource id, so the case-scoped check lives in the caller.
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

    /**
     * Step one of an upload: Valtimo picks the object key and signs a PUT at it. The response body
     * is the URL itself, not JSON around it. `POST /api/v1/resource/temp` is not an alternative —
     * [registerResource] derives the extension from the key and a temp id has none, so it 400s.
     */
    fun signUpload(fileName: String): ValtimoSignedUpload {
        val url =
            rest
                .get()
                .uri("/api/v1/resource/pre-signed-url/{name}", fileName)
                .retrieve()
                .body(String::class.java)
                ?: error("Valtimo returned no pre-signed URL for '$fileName'")

        // The path is /{bucket}/{key}; `URI.getPath()` decodes the percent-encoding the signature
        // carries, which is what `register` wants back.
        val key =
            URI
                .create(url)
                .path
                .removePrefix("/")
                .substringAfter('/')
        return ValtimoSignedUpload(url = url, key = key)
    }

    /**
     * Step two: the bytes, straight at the store, with Valtimo's URL used byte-for-byte. The query
     * signature authorizes this, and the store signs the Host header, so nothing may be re-pointed.
     */
    fun putBytes(
        signedUrl: String,
        bytes: ByteArray,
    ) {
        objectStore
            .put()
            .uri(URI.create(signedUrl))
            .body(bytes)
            .retrieve()
            .toBodilessEntity()
    }

    /** Step three: tell Valtimo about the object that is now in its bucket. */
    fun registerResource(
        key: String,
        fileName: String,
        sizeInBytes: Long,
    ): String =
        rest
            .put()
            .uri("/api/v1/resource")
            .contentType(MediaType.APPLICATION_JSON)
            .body(ValtimoResourceRegistration(key = key, name = fileName, sizeInBytes = sizeInBytes))
            .retrieve()
            .body(ValtimoRegisteredResource::class.java)
            ?.id
            ?: error("Valtimo registered '$fileName' but returned no resource id")

    /**
     * Step four, and the only one Valtimo authorizes: attaching needs `modify` on
     * `JsonSchemaDocument` under the `$.participants` condition. The empty JSON body is required —
     * the endpoint takes no parameters but answers a bodyless request with 415.
     */
    fun attachToCase(
        caseId: String,
        resourceId: String,
    ) {
        rest
            .post()
            .uri("/api/v1/document/{caseId}/resource/{resourceId}", caseId, resourceId)
            .contentType(MediaType.APPLICATION_JSON)
            .body("{}")
            .retrieve()
            .toBodilessEntity()
    }

    /**
     * The tabs configured for one case, as the current partner's *role* may see them: Valtimo
     * filters this by the `CaseTab` view permission and nothing else. It is **not** case-scoped —
     * probed against the running 13.53.0, a partner who is not on a case still gets that case's
     * tab list, and a role without the permission gets `[]`. So the per-case check has to happen
     * before this call, and does: both callers resolve the row out of the PBAC-filtered
     * `searchCases()` first. See `caseDetailDto`.
     */
    fun caseTabs(documentId: String): List<ValtimoCaseTab> =
        rest
            .get()
            .uri("/api/v1/document/{id}/tab", documentId)
            .retrieve()
            .body(object : ParameterizedTypeReference<List<ValtimoCaseTab>>() {})!!

    /**
     * A widgets tab's configuration (the `widgets` array with their types, titles, layout and value
     * paths), returned as a raw tree because the portal forwards it unchanged rather than modelling
     * every widget type. PBAC applies: a partner who may not see the case is refused.
     */
    fun widgetTabConfig(
        documentId: String,
        tabKey: String,
    ): JsonNode =
        rest
            .get()
            .uri("/api/v1/document/{id}/widget-tab/{tab}", documentId, tabKey)
            .retrieve()
            .body(JsonNode::class.java)!!

    /**
     * One widget's resolved values — Valtimo evaluates the widget's `doc:` paths against the case
     * document server-side (document content is never exposed over REST) and returns the values,
     * which the portal forwards unchanged.
     */
    fun widgetData(
        documentId: String,
        tabKey: String,
        widgetKey: String,
    ): JsonNode =
        rest
            .get()
            .uri("/api/v1/document/{id}/widget-tab/{tab}/widget/{widget}", documentId, tabKey, widgetKey)
            .retrieve()
            .body(JsonNode::class.java)!!
}
