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

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

/**
 * The app's routes sit outside the portal's session login: Valtimo calls the host routes and
 * proves itself with an HMAC signature ([ValtimoAppHostController]), and the browser calls the
 * plugin routes with a Valtimo user token in the body ([ValtimoAppPublicController]). No session,
 * no CSRF cookie, and no `X-Frame-Options`: the bundle is meant to be framed, and its CSP says by
 * whom.
 *
 * CORS is open to every origin and carries no credentials: the tab runs on an opaque origin
 * (`Origin: null`) and its data calls come from Valtimo's frontend, so the user token in the body,
 * not the origin, is what is trusted. Here rather than per response, because Spring answers a
 * preflight before any controller sees it.
 */
@Configuration
class ValtimoAppSecurityConfig {
    @Bean
    @Order(1)
    fun valtimoAppFilterChain(http: HttpSecurity): SecurityFilterChain =
        http
            .securityMatcher("/health", "/api/host/**", "/plugins/${ValtimoAppManifest.PLUGIN_ID}/**")
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .csrf { it.disable() }
            .cors { it.configurationSource(corsSource()) }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .headers { it.frameOptions { frame -> frame.disable() } }
            .build()

    private fun corsSource(): CorsConfigurationSource =
        UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration(
                "/plugins/${ValtimoAppManifest.PLUGIN_ID}/**",
                CorsConfiguration().apply {
                    allowedOrigins = listOf("*")
                    allowedMethods = listOf("GET", "POST", "OPTIONS")
                    allowedHeaders = listOf("Content-Type")
                    allowCredentials = false
                },
            )
        }
}
