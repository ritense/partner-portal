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

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestMethod
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.util.UUID

/**
 * The browser-facing half of the app contract, under `/plugins/{pluginId}/{version}`: the
 * manifest, the tab's bundle, and `/data`, which Valtimo's frontend posts to on the tab's behalf
 * with a user token in the body. CORS is `*` on all of it, because the tab runs on an opaque
 * origin; the user token, not the origin, is what is trusted.
 *
 * The bundle itself is built and served by the portal's frontend ([bundleBaseUrl]); this
 * controller relays it so it comes from the app's own origin, with the CSP the contract asks for.
 */
@RestController
@RequestMapping("/plugins/${ValtimoAppManifest.PLUGIN_ID}/{version}")
class ValtimoAppPublicController(
    private val registry: ValtimoAppRegistry,
    private val gateway: ValtimoAppGateway,
    private val documents: ValtimoAppDocumentService,
    private val mapper: ObjectMapper,
    builder: RestClient.Builder,
    @Value("\${partnerportal.valtimo-app.bundle-base-url:http://localhost:3000/valtimo-app}") private val bundleBaseUrl: String,
) {
    private val bundles = builder.build()

    @GetMapping("/plugin-manifest")
    fun manifest(): ResponseEntity<Any> = cors(ResponseEntity.ok()).body(ValtimoAppManifest.manifest)

    /** Answered so the SDK does not have to treat a missing route as "allowed"; the CSP stays the gate. */
    @GetMapping("/frame-policy")
    fun framePolicy(
        @RequestParam(required = false) origin: String?,
    ): ResponseEntity<Any> =
        cors(ResponseEntity.ok()).body(
            mapOf("allowed" to (origin != null && registry.frameAncestorsDirective().split(' ').contains(origin))),
        )

    @GetMapping("/bundles/**")
    fun bundle(request: HttpServletRequest): ResponseEntity<ByteArray> {
        val path = request.requestURI.substringAfter("/bundles/")
        if (path.isEmpty() || ".." in path || path.startsWith("/")) return ResponseEntity.status(HttpStatus.FORBIDDEN).build()
        val upstream =
            runCatching {
                bundles
                    .get()
                    .uri(URI.create("${bundleBaseUrl.trimEnd('/')}/$path"))
                    .retrieve()
                    .toEntity(ByteArray::class.java)
            }.getOrElse {
                logger.warn { "Could not fetch bundle file $path from $bundleBaseUrl: ${it.message}" }
                return ResponseEntity.notFound().build()
            }
        val html = path.endsWith(".html")
        return cors(ResponseEntity.ok())
            .contentType(upstream.headers.contentType ?: MediaType.APPLICATION_OCTET_STREAM)
            .header("X-Content-Type-Options", "nosniff")
            .header("Referrer-Policy", "no-referrer")
            .apply {
                if (html) {
                    header("Content-Security-Policy", (BUNDLE_CSP + registry.frameAncestorsDirective()).joinToString("; "))
                    header(HttpHeaders.CACHE_CONTROL, "no-cache")
                } else {
                    header(HttpHeaders.CACHE_CONTROL, "public, max-age=3600")
                }
            }.body(upstream.body ?: ByteArray(0))
    }

    @RequestMapping("/data", method = [RequestMethod.OPTIONS])
    fun preflight(): ResponseEntity<Void> =
        cors(ResponseEntity.noContent())
            .header("Access-Control-Allow-Methods", "POST, OPTIONS")
            .header("Access-Control-Allow-Headers", "Content-Type")
            .build()

    /**
     * Gated like the plugin host gates it: a configuration Valtimo pushed, a user token Valtimo
     * vouches for and that belongs to that configuration, and a case in the tab's context.
     * Valtimo unreachable is a 503, never a pass.
     */
    @PostMapping("/data")
    fun data(
        @RequestBody body: JsonNode,
    ): ResponseEntity<Any> {
        val configurationId = body.path("configurationId").asString("")
        val configuration = registry.get(configurationId) ?: return answer(403, mapOf("error" to "Onbekende configuratie"))
        val userToken = body.path("userToken").asString("")
        if (userToken.isBlank()) return answer(401, mapOf("error" to "Geen gebruikerstoken"))
        val subject =
            try {
                gateway.introspect(configuration.gzacBaseUrl, userToken)
            } catch (refused: RestClientResponseException) {
                return answer(if (refused.statusCode.value() == 401) 401 else 503, mapOf("error" to "Token niet geaccepteerd"))
            } catch (unreachable: Exception) {
                logger.warn { "Valtimo did not answer the introspection: ${unreachable.message}" }
                return answer(503, mapOf("error" to "Valtimo is niet bereikbaar"))
            }
        if (subject.configurationId != configurationId) return answer(403, mapOf("error" to "Token hoort bij een andere configuratie"))

        val caseId = body.path("context").path("documentId").asString("")
        if (runCatching { UUID.fromString(caseId) }.isFailure) return answer(400, mapOf("error" to "Geen dossier in de context"))

        val call = ValtimoAppGateway.Call(configuration.gzacBaseUrl, userToken, subject.subject)
        return try {
            answer(200, route(call, caseId, body))
        } catch (refusal: ValtimoAppException) {
            answer(refusal.status, mapOf("error" to refusal.message))
        } catch (valtimo: RestClientResponseException) {
            val status = valtimo.statusCode.value()
            answer(if (status == 401 || status == 403) 403 else 502, mapOf("error" to "Valtimo weigerde de aanvraag ($status)"))
        }
    }

    private fun route(
        call: ValtimoAppGateway.Call,
        caseId: String,
        body: JsonNode,
    ): Any {
        val method = body.path("method").asString("GET").uppercase()
        val path = body.path("path").asString("").trimEnd('/')
        val payload = body.path("body")
        val segments = path.removePrefix("/").split('/')
        return when {
            method == "GET" && path == "/documenten" -> mapOf("documenten" to documents.documents(call, caseId))
            method == "POST" && segments.size == 3 && segments[0] == "documenten" && segments[2] == "openen" ->
                documents.open(call, caseId, segments[1])
            method == "GET" && segments.size == 3 && segments[0] == "documenten" && segments[2] == "inhoud" ->
                documents.content(call, caseId, segments[1])
            method == "GET" && segments.size == 3 && segments[0] == "documenten" && segments[2] == "voorbeeld" ->
                documents.preview(call, caseId, segments[1])
            segments.size == 3 && segments[0] == "kamers" -> {
                val roomId = runCatching { UUID.fromString(segments[1]) }.getOrNull() ?: throw ValtimoAppException(404, "Onbekend document")
                when {
                    method == "POST" && segments[2] == "importeren" -> documents.claimSeed(call, caseId, roomId)
                    method == "GET" && segments[2] == "wijzigingen" -> {
                        val since =
                            body
                                .path("query")
                                .path("since")
                                .asString("0")
                                .toLongOrNull() ?: 0
                        documents.updatesSince(call, caseId, roomId, since)
                    }
                    method == "POST" && segments[2] == "wijzigingen" ->
                        documents.push(call, caseId, roomId, payload.path("update").asString(""))
                    method == "POST" && segments[2] == "versies" ->
                        documents.commit(call, caseId, roomId, payload.path("html").asString(""))
                    else -> throw ValtimoAppException(404, "Onbekende route $method $path")
                }
            }
            else -> throw ValtimoAppException(404, "Onbekende route $method $path")
        }
    }

    private fun answer(
        status: Int,
        body: Any,
    ): ResponseEntity<Any> = cors(ResponseEntity.status(status)).contentType(MediaType.APPLICATION_JSON).body(mapper.valueToTree(body))

    private fun cors(builder: ResponseEntity.BodyBuilder): ResponseEntity.BodyBuilder = builder.header("Access-Control-Allow-Origin", "*")

    private fun cors(builder: ResponseEntity.HeadersBuilder<*>): ResponseEntity.HeadersBuilder<*> =
        builder.header("Access-Control-Allow-Origin", "*")

    private companion object {
        val logger = KotlinLogging.logger {}

        /** The plugin host's directives; `sandbox` matches the embedding iframe. */
        val BUNDLE_CSP =
            listOf(
                "default-src 'none'",
                "script-src 'self'",
                "style-src 'self' 'unsafe-inline'",
                "img-src 'self' data: blob:",
                "font-src 'self' data:",
                "connect-src 'self'",
                "frame-src blob:",
                "object-src blob:",
                "form-action 'self'",
                "base-uri 'none'",
                "sandbox allow-scripts allow-forms",
            )
    }
}
