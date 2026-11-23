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

/**
 * The one plugin this app serves: a case tab in Valtimo with the portal's own documents and
 * editor, so a coordinator in Valtimo and a partner in the portal type into the same document.
 *
 * What Valtimo shows an administrator to accept is [permissions]: the endpoints the tab calls *as
 * the signed-in user*, and so bounded by that user's own rights as well. Changing this map under
 * the same [VERSION] freezes the app until an administrator accepts it again; bump the version.
 */
object ValtimoAppManifest {
    const val PLUGIN_ID = "tsg-documenten"
    const val VERSION = "0.1.0"
    const val BUNDLE_KEY = "documenten"

    val permissions: List<Map<String, String>> =
        listOf(
            mapOf("method" to "GET", "pattern" to "/api/v1/document/*"),
            mapOf("method" to "GET", "pattern" to "/api/v1/resource/*"),
            mapOf("method" to "GET", "pattern" to "/api/v1/resource/pre-signed-url/*"),
            mapOf("method" to "PUT", "pattern" to "/api/v1/resource"),
            mapOf("method" to "POST", "pattern" to "/api/v1/document/*/resource/*"),
        )

    val manifest: Map<String, Any> =
        mapOf(
            "pluginId" to PLUGIN_ID,
            "version" to VERSION,
            "provider" to "Ritense",
            "translations" to
                mapOf(
                    "nl" to
                        mapOf(
                            "name" to "Documenten samen bewerken",
                            "description" to
                                "De documenten van het dossier, samen te bewerken met de partijen in het partnerportaal.",
                        ),
                    "en" to
                        mapOf(
                            "name" to "Shared documents",
                            "description" to "The case's documents, edited together with the parties in the partner portal.",
                        ),
                ),
            "configurationSchema" to
                mapOf(
                    "\$schema" to "https://json-schema.org/draft/2020-12/schema",
                    "type" to "object",
                    "properties" to emptyMap<String, Any>(),
                    "additionalProperties" to false,
                ),
            "permissions" to mapOf("endpoints" to permissions),
            "frontendBundles" to
                listOf(
                    mapOf("type" to "case-tab", "key" to BUNDLE_KEY, "title" to "Documenten", "path" to "/bundles/index.html"),
                ),
            "actions" to emptyList<Any>(),
            "eventSubscriptions" to emptyList<Any>(),
        )
}
