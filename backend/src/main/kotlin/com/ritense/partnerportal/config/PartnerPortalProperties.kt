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
    val case: Case,
    val tasks: Tasks,
    val documents: Documents,
    /**
     * Username -> the organisation and role the `Betrokken:` line names. Valtimo's
     * `participants` is a flat array of usernames and its JSONPath rule is the whole
     * access-control model, so the display labels are mapped here rather than by reshaping
     * the document definition (Resolved Design Question 6). Demo-grade by construction: a
     * username with no entry renders as itself, with no role.
     */
    val participants: Map<String, Participant> = emptyMap(),
) {
    data class Valtimo(
        val baseUrl: String,
        val pageSize: Int,
        val taskFilter: String,
    )

    data class Case(
        val definitionKey: String,
        val documentDefinitionName: String,
        val zaaknummerPrefix: String,
        val columns: Columns,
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
        val sectionTaskPrefix: String,
    )

    data class Documents(
        /**
         * Which files the Documenten tab marks `Bewerkbaar`. Extension is all Valtimo's
         * `relatedFiles` gives us to decide on, and it is all the editor needs: the live
         * working copy is the portal's, so this says "the portal can open this", not
         * "Valtimo permits editing".
         */
        val editableExtensions: List<String>,
    )

    data class Participant(
        val organisation: String,
        val role: String,
        /**
         * How this person is named on a comment they wrote. Optional, and demo-grade for the same
         * reason the two fields above are: an OIDC token names its own bearer and nobody else, and
         * Valtimo exposes no user directory, so the portal cannot look up somebody else's name at
         * all. Left out, `AuthorLabel.derive` guesses one from the username.
         */
        val name: String? = null,
    )
}
