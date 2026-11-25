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

package com.ritense.partnerportal.cases

import com.ritense.partnerportal.config.PartnerPortalProperties

/**
 * The configuration every service test runs against, matching `application.yml` closely enough
 * that a column key renamed there shows up here.
 */
fun testProperties(
    participantDomains: Map<String, PartnerPortalProperties.Participant> =
        mapOf(
            "war.test" to PartnerPortalProperties.Participant("Wetenschappelijke Adviesraad (WAR)", ""),
            "ziekenhuizen.test" to PartnerPortalProperties.Participant("Inkooporganisaties (ziekenhuizen)", ""),
        ),
    participants: Map<String, PartnerPortalProperties.Participant> =
        mapOf(
            "j.jansen@farmabv.nl" to PartnerPortalProperties.Participant("Farma BV", "farmaceut", "J. Jansen"),
            "m.devries@neurologie.nl" to
                PartnerPortalProperties.Participant(
                    "Beroepsvereniging Neurologie",
                    "beroepsgroep",
                    "M. de Vries",
                ),
        ),
): PartnerPortalProperties =
    PartnerPortalProperties(
        publicUrl = "http://localhost:3000",
        valtimo =
            PartnerPortalProperties.Valtimo(
                baseUrl = "http://localhost:8080",
                pageSize = 200,
                taskFilter = "TEAM",
            ),
        pluginHost = PartnerPortalProperties.PluginHost(baseUrl = "http://localhost:8091"),
        case =
            PartnerPortalProperties.Case(
                definitionKey = "tsg-instroom",
                documentDefinitionName = "tsg-instroom",
                zaaknummerPrefix = "ZAAK",
                columns =
                    PartnerPortalProperties.Columns(
                        naam = "naam",
                        sequence = "sequence",
                        soort = "soort",
                        status = "status",
                        createdOn = "createdOn",
                        modifiedOn = "modifiedOn",
                        participants = "participants",
                    ),
                coordinatorRole = "ROLE_ZIN_COORDINATOR",
            ),
        tasks = PartnerPortalProperties.Tasks(formTaskPrefix = "form-"),
        documents = PartnerPortalProperties.Documents(editableExtensions = listOf("docx", "html", "htm", "txt")),
        participants = participants,
        participantDomains = participantDomains,
    )
