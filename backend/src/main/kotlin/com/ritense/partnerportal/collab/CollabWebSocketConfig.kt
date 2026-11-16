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

package com.ritense.partnerportal.collab

import com.ritense.partnerportal.documents.DocumentSessionService
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Configuration
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository
import org.springframework.web.socket.config.annotation.EnableWebSocket
import org.springframework.web.socket.config.annotation.WebSocketConfigurer
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry

/**
 * The relay's one line of wiring. Raw WebSocket, not STOMP or SockJS, because the protocol on this
 * socket is Yjs's and any framing of ours is framing `y-websocket` does not speak.
 *
 * The origin check is [CollabHandshakeInterceptor]'s rather than `setAllowedOrigins`, which would
 * reject by closing the socket after the upgrade instead of answering the handshake with a 403.
 */
@Configuration
@EnableWebSocket
class CollabWebSocketConfig(
    private val relay: YRelayHandler,
    private val sessions: DocumentSessionService,
    private val authorizedClients: OAuth2AuthorizedClientRepository,
    @param:Value("\${partnerportal.public-url}") private val publicUrl: String,
) : WebSocketConfigurer {
    override fun registerWebSocketHandlers(registry: WebSocketHandlerRegistry) {
        registry
            .addHandler(relay, "$DOCUMENTS_PATH/*")
            .addInterceptors(CollabHandshakeInterceptor(sessions, authorizedClients, publicUrl))
    }

    companion object {
        /** Referenced by SecurityConfig, so the matcher and the mapping cannot drift apart. */
        const val DOCUMENTS_PATH = "/ws/documents"
    }
}
