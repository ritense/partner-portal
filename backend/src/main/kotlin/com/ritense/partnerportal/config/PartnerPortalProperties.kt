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

package com.ritense.partnerportal.config

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Every JSON path, task key and definition name the PP depends on lives here and nowhere else in
 * the PP — the thing that makes swapping in the real definitions a config change, not a code
 * change. Backed by `partnerportal.*` in `application.yml`.
 */
@ConfigurationProperties(prefix = "partnerportal")
data class PartnerPortalProperties(
    val publicUrl: String,
    val valtimo: Valtimo,
    val pluginHost: PluginHost,
    val case: Case,
    val tasks: Tasks,
    val documents: Documents,
    /**
     * Username -> the organisation and role the `Betrokken:` line names. Valtimo's `participants`
     * is a flat array of usernames, so the display labels are mapped here rather than by
     * reshaping the document definition. A username with no entry is named by
     * [ParticipantLabels.derive], which is where the rest of this story is.
     */
    val participants: Map<String, Participant> = emptyMap(),
    /**
     * Address domain -> the party every address at it belongs to. What [participants] is for the
     * people a demo knows by name, this is for everybody else: a definition takes its contacts
     * from the dossier, so `$.participants` names people no configuration listed in advance, and
     * `Betrokken:` has to name their party all the same. `name` is unused here — a domain says
     * which party somebody is from and nothing about what they are called.
     */
    val participantDomains: Map<String, Participant> = emptyMap(),
) {
    data class Valtimo(
        val baseUrl: String,
        val pageSize: Int,
        val taskFilter: String,
    )

    /**
     * The plugin host as the *backend* reaches it, which is not how the browser reaches it.
     *
     * A host has exactly one `baseUrl` in Valtimo, and the browser-facing `bundleUrl` is built
     * from it — so it has to be a name that resolves on both sides (`plugin-host.localhost:8091`).
     * The BFF is under no such constraint, and taking the authority from here rather than from
     * the `bundleUrl` means the data relay does not depend on a browser-shaped name resolving
     * the same way inside a container. Only the *path* of a `bundleUrl` is ever reused.
     */
    data class PluginHost(
        val baseUrl: String,
    )

    data class Case(
        val definitionKey: String,
        val documentDefinitionName: String,
        val zaaknummerPrefix: String,
        val columns: Columns,
        val coordinatorRole: String,
    )

    data class Columns(
        val naam: String,
        val sequence: String,
        val soort: String,
        val status: String,
        val createdOn: String,
        val modifiedOn: String,
        val participants: String,
    )

    data class Tasks(
        val formTaskPrefix: String,
    )

    data class Documents(
        /**
         * Which files the Documenten tab marks `Bewerkbaar`. Extension is all `relatedFiles`
         * gives us, and this says "the portal can open it", not "Valtimo permits editing".
         */
        val editableExtensions: List<String>,
    )

    data class Participant(
        val organisation: String,
        val role: String,
        /** How this person is named on a comment. Left out, [ParticipantLabels.derive] guesses one. */
        val name: String? = null,
    )
}
