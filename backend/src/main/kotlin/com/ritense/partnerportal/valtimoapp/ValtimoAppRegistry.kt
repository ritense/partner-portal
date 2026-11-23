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

import org.springframework.stereotype.Component
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * What Valtimo pushed, in memory: Valtimo re-pushes every configuration and re-announces its
 * frame ancestors on each discovery poll (about once a minute), so a restart converges by itself.
 * The service token is not kept — the tab only ever calls Valtimo as the signed-in user.
 */
@Component
class ValtimoAppRegistry {
    data class Configuration(
        val configurationId: String,
        val pluginVersion: String,
        val gzacBaseUrl: String,
        val ownerId: String?,
    )

    private val configurations = ConcurrentHashMap<String, Configuration>()
    private val frameAncestors = ConcurrentHashMap<String, List<String>>()

    fun put(configuration: Configuration) {
        configurations[configuration.configurationId] = configuration
    }

    fun remove(configurationId: String): Boolean = configurations.remove(configurationId) != null

    fun get(configurationId: String): Configuration? = configurations[configurationId]

    fun all(): List<Configuration> = configurations.values.toList()

    fun announce(
        gzacBaseUrl: String,
        origins: List<String>,
    ) {
        frameAncestors[gzacBaseUrl] = origins.mapNotNull(::origin).distinct()
    }

    /** With nothing announced yet nothing may frame the tab: fail closed, as the plugin host does. */
    fun frameAncestorsDirective(): String {
        val origins = frameAncestors.values.flatten().distinct()
        return "frame-ancestors " + origins.ifEmpty { listOf("'none'") }.joinToString(" ")
    }

    /** `scheme://host[:port]` and nothing else; a wildcard, path or credential is dropped. */
    private fun origin(value: String): String? {
        val trimmed = value.trim().trimEnd('/')
        if (trimmed.isEmpty() || '*' in trimmed) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (uri.scheme !in setOf("http", "https") || uri.host == null || uri.userInfo != null) return null
        if (!uri.rawPath.isNullOrEmpty() || uri.rawQuery != null || uri.rawFragment != null) return null
        return if (uri.port == -1) "${uri.scheme}://${uri.host}" else "${uri.scheme}://${uri.host}:${uri.port}"
    }
}
