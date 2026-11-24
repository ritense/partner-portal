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

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

@Configuration
class PluginHostClientConfig {
    /**
     * The plugin host's own data route, called with no credential attached to the request.
     *
     * Deliberately bare — no interceptor, unlike `valtimoRestClient` — because the plugin host's
     * `/data` route authenticates nothing at the transport level: the caller's identity rides in
     * the request *body* as a `userToken`, which the host introspects against Valtimo before it
     * runs a byte of plugin code. Attaching the partner's Valtimo token as a bearer here would be
     * a second credential the host neither reads nor needs, handed to a different service.
     *
     * No `ADMIN_TOKEN` and no HMAC either: that secret is Valtimo's half of the relationship, and
     * the user-token path means the portal never has to hold it. See `PluginTabService.data`.
     */
    @Bean
    fun pluginHostRestClient(
        builder: RestClient.Builder,
        @Value("\${partnerportal.plugin-host.base-url}") baseUrl: String,
    ): RestClient = builder.baseUrl(baseUrl).build()
}
