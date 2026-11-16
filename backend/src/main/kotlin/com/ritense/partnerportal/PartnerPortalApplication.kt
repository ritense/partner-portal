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

package com.ritense.partnerportal

import com.ritense.partnerportal.config.PartnerPortalProperties
import community.flock.wirespec.integration.spring.kotlin.configuration.EnableWirespecController
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.runApplication
import org.springframework.scheduling.annotation.EnableScheduling

/**
 * `@EnableScheduling` has exactly one job here: the periodic re-authorization of open editor
 * sockets (`CollabReauthorizer`). A WebSocket is the only thing in this app that outlives the
 * request that created it, so it is the only thing that needs re-asking on a timer.
 */
@SpringBootApplication
@EnableWirespecController
@EnableScheduling
@EnableConfigurationProperties(PartnerPortalProperties::class)
class PartnerPortalApplication

fun main(args: Array<String>) {
    runApplication<PartnerPortalApplication>(*args)
}
