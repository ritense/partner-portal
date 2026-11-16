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
 * The only outbound surface in the slice. PBAC is applied in SQL on the *searches*; a denial
 * shrinks the result, it never throws. Everything else here asks for one named thing and a
 * denial is a 403 the exception handler passes straight through — see [resourceBytes] for the
 * one read that is not authorized at all, and [attachToCase] for the only write Valtimo checks.
 */
@Component
class ValtimoClient(
    @param:Qualifier("valtimoRestClient") private val rest: RestClient,
    @param:Qualifier("objectStoreRestClient") private val objectStore: RestClient,
    @param:Qualifier("valtimoBackgroundRestClient") private val background: RestClient,
    private val props: PartnerPortalProperties,
) {
    /**
     * This is the case-list endpoint, not `/api/v1/document-search`, because a document's
     * `content` is absent from every REST representation Valtimo offers — see the Key Discovery.
     * Each row comes back as `items: [{key, value}]`, one entry per configured list column, so the
     * columns the PP renders are configuration in Valtimo rather than code here.
     */
    fun searchCases(): List<ValtimoCaseRow> = searchCases(rest, bearer = null)

    /**
     * The same search, for a user who is not making a request.
     *
     * The scheduled re-authorization of open editor sockets runs on a scheduler thread, where
     * `SecurityContextHolder` is empty and the ordinary client's interceptor has nothing to
     * resolve. So the token is passed in — the user's own, copied off the handshake and refreshed
     * if it has lapsed (see [com.ritense.partnerportal.collab.SocketAuthorization]) — and this
     * asks Valtimo exactly the question the handshake asked, with exactly the same credential.
     * Any other shape (a service account, an admin read, a participants list re-derived here)
     * would be a different question wearing this one's name.
     */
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

    /**
     * Step one of an upload: Valtimo picks the object key and signs a PUT at it.
     *
     * This is the mechanism — the other one is closed. `POST /api/v1/resource/temp` takes a real
     * multipart upload and hands back an id, which makes "stage, then register that id" look like
     * a path it is not: [registerResource] derives the extension from the key and a temp id has
     * none, so it is a 400, and the bytes would sit in Valtimo's container `/tmp` and never in
     * the bucket. `scripts/check-files.sh` asserts that 400, so an upgrade that changes it fails
     * there rather than here.
     *
     * The response body is the URL itself, not JSON around it.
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
        // carries, which is what `register` wants back. The key is read, never computed.
        val key =
            URI
                .create(url)
                .path
                .removePrefix("/")
                .substringAfter('/')
        return ValtimoSignedUpload(url = url, key = key)
    }

    /**
     * Step two: the bytes, straight at the store, with the URL Valtimo minted.
     *
     * The portal holds no bucket credentials and no S3 client — it is the signature in the query
     * string that authorizes this, which is why [objectStore] carries no interceptor. Server-side
     * and inside the compose network, so the URL is used exactly as minted: the store signs the
     * Host header and re-pointing it is `SignatureDoesNotMatch`, not a convenience.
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
     * Step four, and the only one Valtimo authorizes: attaching the resource to the case needs
     * `modify` on `JsonSchemaDocument`, which `role-external-partner.json` grants under the
     * untouched `$.participants` condition. A partner who may not see the case gets a 403 here,
     * which the exception handler passes straight through.
     *
     * The empty JSON body is required: this endpoint takes no parameters but answers a bodyless
     * request with 415.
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
}
