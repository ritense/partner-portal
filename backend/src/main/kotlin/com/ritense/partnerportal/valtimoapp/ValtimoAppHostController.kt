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
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/**
 * The routes Valtimo itself calls (the "host" half of the app contract). All but `/health` are
 * HMAC-signed with the secret from [secret]; without one the app is switched off and every route
 * answers 404, which Valtimo reads as an unreachable app.
 *
 * The body is taken as bytes because the signature covers the bytes as sent: re-serialising the
 * parsed JSON would not hash the same.
 */
@RestController
class ValtimoAppHostController(
    private val registry: ValtimoAppRegistry,
    private val mapper: ObjectMapper,
    @Value("\${partnerportal.valtimo-app.secret:}") private val secret: String,
) {
    private val hmac = secret.takeIf { it.isNotBlank() }?.let { ValtimoAppHmac(it) }

    @GetMapping("/health")
    fun health(): ResponseEntity<Any> = enabled { ResponseEntity.ok(mapOf("status" to "UP")) }

    @GetMapping("/api/host/plugins")
    fun plugins(request: HttpServletRequest): ResponseEntity<Any> =
        signed(request, ByteArray(0)) {
            ResponseEntity.ok(
                listOf(
                    mapOf(
                        "pluginId" to ValtimoAppManifest.PLUGIN_ID,
                        "version" to ValtimoAppManifest.VERSION,
                        "manifest" to ValtimoAppManifest.manifest,
                    ),
                ),
            )
        }

    @PutMapping("/api/host/gzac-instances")
    fun announce(
        request: HttpServletRequest,
        @RequestBody(required = false) body: ByteArray?,
    ): ResponseEntity<Any> =
        signed(request, body) { json ->
            val gzacBaseUrl = json.path("gzacBaseUrl").asString("")
            if (gzacBaseUrl.isBlank()) return@signed ResponseEntity.badRequest().build()
            val origins = json.path("frontendOrigins").mapNotNull { it.asString(null) }
            registry.announce(gzacBaseUrl, origins)
            ResponseEntity.ok(mapOf("gzacBaseUrl" to gzacBaseUrl, "frontendOrigins" to origins))
        }

    /** An upsert: Valtimo re-posts the same id on every edit and every poll. */
    @PostMapping("/api/host/configurations/{configId}")
    fun push(
        request: HttpServletRequest,
        @PathVariable configId: String,
        @RequestBody(required = false) body: ByteArray?,
    ): ResponseEntity<Any> =
        signed(request, body) { json ->
            val gzacBaseUrl = json.path("gzacBaseUrl").asString("")
            if (gzacBaseUrl.isBlank() || json.path("serviceToken").asString("").isBlank()) {
                return@signed ResponseEntity.badRequest().body(mapOf("error" to "serviceToken and gzacBaseUrl are required"))
            }
            val isNew = registry.get(configId) == null
            registry.put(
                ValtimoAppRegistry.Configuration(
                    configurationId = configId,
                    pluginVersion = json.path("pluginVersion").asString(ValtimoAppManifest.VERSION),
                    gzacBaseUrl = gzacBaseUrl.trimEnd('/'),
                    ownerId = json.path("ownerId").asString(null),
                ),
            )
            if (isNew) logger.info { "Valtimo configuration $configId pushed by $gzacBaseUrl" }
            ResponseEntity.status(HttpStatus.CREATED).body(mapOf("configurationId" to configId))
        }

    @PutMapping("/api/host/configurations/{configId}")
    fun update(
        request: HttpServletRequest,
        @PathVariable configId: String,
        @RequestBody(required = false) body: ByteArray?,
    ): ResponseEntity<Any> = push(request, configId, body)

    @DeleteMapping("/api/host/configurations/{configId}")
    fun delete(
        request: HttpServletRequest,
        @PathVariable configId: String,
    ): ResponseEntity<Any> =
        signed(request, ByteArray(0)) {
            if (registry.remove(configId)) ResponseEntity.noContent().build() else ResponseEntity.notFound().build()
        }

    /** Summaries only: the listing exists for Valtimo's clean-up of configurations it deleted. */
    @GetMapping("/api/host/configurations")
    fun list(request: HttpServletRequest): ResponseEntity<Any> =
        signed(request, ByteArray(0)) {
            ResponseEntity.ok(
                registry.all().map {
                    mapOf(
                        "configurationId" to it.configurationId,
                        "pluginId" to ValtimoAppManifest.PLUGIN_ID,
                        "pluginVersion" to it.pluginVersion,
                        "ownerId" to it.ownerId,
                    )
                },
            )
        }

    private fun enabled(block: () -> ResponseEntity<Any>): ResponseEntity<Any> =
        if (hmac == null) ResponseEntity.notFound().build() else block()

    private fun signed(
        request: HttpServletRequest,
        body: ByteArray?,
        block: (JsonNode) -> ResponseEntity<Any>,
    ): ResponseEntity<Any> =
        enabled {
            val bytes = body ?: ByteArray(0)
            val valid =
                hmac!!.verify(
                    method = request.method,
                    path = request.requestURI,
                    timestamp = request.getHeader(TIMESTAMP_HEADER),
                    signature = request.getHeader(SIGNATURE_HEADER),
                    body = bytes,
                )
            if (!valid) {
                logger.warn { "Refused an unsigned or mis-signed ${request.method} ${request.requestURI}" }
                ResponseEntity.status(HttpStatus.UNAUTHORIZED).build()
            } else {
                block(if (bytes.isEmpty()) mapper.createObjectNode() else mapper.readTree(bytes))
            }
        }

    companion object {
        const val TIMESTAMP_HEADER = "X-Valtimo-Timestamp"
        const val SIGNATURE_HEADER = "X-Valtimo-Signature"
        private val logger = KotlinLogging.logger {}
    }
}
