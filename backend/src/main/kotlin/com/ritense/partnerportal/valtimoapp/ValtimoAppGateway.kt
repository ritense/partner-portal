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

package com.ritense.partnerportal.valtimoapp

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.ritense.partnerportal.valtimo.ValtimoCaseDocument
import com.ritense.partnerportal.valtimo.ValtimoRegisteredResource
import com.ritense.partnerportal.valtimo.ValtimoRelatedFile
import com.ritense.partnerportal.valtimo.ValtimoResourceContent
import com.ritense.partnerportal.valtimo.ValtimoResourceRegistration
import com.ritense.partnerportal.valtimo.ValtimoResourceUrl
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import java.net.URI
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Valtimo, asked as the user who has the tab open, with the user token Valtimo minted for this
 * app. Every call is bounded twice: by that user's own PBAC and by the endpoints the
 * administrator granted the app ([ValtimoAppManifest.permissions]). The same calls as
 * `ValtimoClient`, which cannot be reused here: it authenticates with the portal's OIDC session.
 */
@Component
class ValtimoAppGateway(
    builder: RestClient.Builder,
    @param:Qualifier("objectStoreRestClient") private val objectStore: RestClient,
) {
    private val client = builder.build()
    private val verdicts = ConcurrentHashMap<String, Introspection>()

    @JsonIgnoreProperties(ignoreUnknown = true)
    data class Introspection(
        val subject: String,
        val configurationId: String,
        val expiresAt: Instant? = null,
    )

    /**
     * Who the token belongs to, asked of the Valtimo that minted it. Positive answers are kept a
     * minute (never past the token's own expiry), so a tab polling every second asks once a minute.
     */
    fun introspect(
        gzacBaseUrl: String,
        userToken: String,
    ): Introspection {
        val now = Instant.now()
        verdicts[userToken]?.takeIf { it.cachedUntil(now) }?.let { return it }
        val verdict =
            client
                .get()
                .uri(URI.create("$gzacBaseUrl/api/v1/external-plugin/user-token/introspect"))
                .headers { it.setBearerAuth(userToken) }
                .retrieve()
                .body(Introspection::class.java)
                ?: error("Valtimo answered the introspection with no body")
        verdicts.entries.removeIf { !it.value.cachedUntil(now) }
        verdicts[userToken] =
            verdict.copy(expiresAt = minOf(verdict.expiresAt ?: now.plusSeconds(CACHE_SECONDS), now.plusSeconds(CACHE_SECONDS)))
        return verdict
    }

    /** The case's files; a 403 here is the user not being allowed to see the case. */
    fun caseFiles(
        call: Call,
        caseId: String,
    ): List<ValtimoRelatedFile> =
        client
            .get()
            .uri(URI.create("${call.gzacBaseUrl}/api/v1/document/$caseId"))
            .headers { it.setBearerAuth(call.userToken) }
            .retrieve()
            .body(ValtimoCaseDocument::class.java)
            ?.relatedFiles
            .orEmpty()

    /** Two hops, as in the portal: a pre-signed URL from Valtimo, the bytes from the store. */
    fun resourceBytes(
        call: Call,
        resourceId: String,
    ): ValtimoResourceContent {
        val resource =
            client
                .get()
                .uri(URI.create("${call.gzacBaseUrl}/api/v1/resource/$resourceId"))
                .headers { it.setBearerAuth(call.userToken) }
                .retrieve()
                .body(ValtimoResourceUrl::class.java)
                ?: error("Valtimo returned no pre-signed URL for resource $resourceId")
        val bytes =
            objectStore
                .get()
                .uri(URI.create(resource.url))
                .retrieve()
                .body(ByteArray::class.java) ?: ByteArray(0)
        return ValtimoResourceContent(fileName = resource.resource.name, bytes = bytes)
    }

    /** Sign, put, register, attach — the attach is the step Valtimo authorizes on the case. */
    fun store(
        call: Call,
        caseId: String,
        fileName: String,
        bytes: ByteArray,
    ): String {
        val signedUrl =
            client
                .get()
                .uri(URI.create(call.gzacBaseUrl + encodedPath(fileName)))
                .headers { it.setBearerAuth(call.userToken) }
                .retrieve()
                .body(String::class.java)
                ?: error("Valtimo returned no pre-signed URL for '$fileName'")
        val key =
            URI
                .create(signedUrl)
                .path
                .removePrefix("/")
                .substringAfter('/')
        objectStore
            .put()
            .uri(URI.create(signedUrl))
            .body(bytes)
            .retrieve()
            .toBodilessEntity()
        val resourceId =
            client
                .put()
                .uri(URI.create("${call.gzacBaseUrl}/api/v1/resource"))
                .headers { it.setBearerAuth(call.userToken) }
                .contentType(MediaType.APPLICATION_JSON)
                .body(ValtimoResourceRegistration(key = key, name = fileName, sizeInBytes = bytes.size.toLong()))
                .retrieve()
                .body(ValtimoRegisteredResource::class.java)
                ?.id
                ?: error("Valtimo registered '$fileName' but returned no resource id")
        client
            .post()
            .uri(URI.create("${call.gzacBaseUrl}/api/v1/document/$caseId/resource/$resourceId"))
            .headers { it.setBearerAuth(call.userToken) }
            .contentType(MediaType.APPLICATION_JSON)
            .body("{}")
            .retrieve()
            .toBodilessEntity()
        return resourceId
    }

    /** One request's Valtimo, user and token. */
    data class Call(
        val gzacBaseUrl: String,
        val userToken: String,
        val username: String,
    )

    private fun Introspection.cachedUntil(now: Instant): Boolean = expiresAt?.isAfter(now) ?: false

    /** A file name is a path segment here, so a space is `%20` rather than the form encoding's `+`. */
    private fun encodedPath(fileName: String): String =
        "/api/v1/resource/pre-signed-url/" + URLEncoder.encode(fileName, Charsets.UTF_8).replace("+", "%20")

    private companion object {
        const val CACHE_SECONDS = 60L
    }
}
