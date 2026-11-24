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

import com.ritense.partnerportal.forms.RoomAccessService
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository
import org.springframework.web.socket.config.annotation.EnableWebSocket
import org.springframework.web.socket.config.annotation.WebSocketConfigurer
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean

/**
 * Raw WebSocket, not STOMP or SockJS: the protocol on this socket is Yjs's, and any framing of
 * ours is framing `y-websocket` does not speak.
 *
 * `setAllowedOrigins` replaces Spring's implicit same-origin check, which compares against the URL
 * rebuilt from forwarded headers and so breaks behind a proxy chain. [CollabHandshakeInterceptor]
 * checks the same origin.
 */
@Configuration
@EnableWebSocket
class CollabWebSocketConfig(
    private val relay: YRelayHandler,
    private val access: RoomAccessService,
    private val authorizedClients: OAuth2AuthorizedClientRepository,
    @param:Value("\${partnerportal.public-url}") private val publicUrl: String,
    @param:Value("\${partnerportal.collab.max-frame-bytes:$DEFAULT_MAX_FRAME_BYTES}")
    private val maxFrameBytes: Int,
) : WebSocketConfigurer {
    override fun registerWebSocketHandlers(registry: WebSocketHandlerRegistry) {
        registry
            .addHandler(relay, "$DOCUMENTS_PATH/*")
            .setAllowedOrigins(publicUrl)
            .addInterceptors(CollabHandshakeInterceptor(access, authorizedClients, publicUrl))
    }

    /**
     * Tomcat's 8 KB default is a limit on document *size* disguised as a transport setting: the
     * first update a document receives is the whole imported file in one frame, and a frame Tomcat
     * cannot buffer closes the socket with 1009, losing the only copy. 2 MiB covers an import of
     * roughly 1.3 MB of source text; every later keystroke is tens of bytes.
     *
     * The buffer is allocated per session, so this is multiplied by concurrent editors. If
     * documents ever outgrow it the answer is `supportsPartialMessages` plus reassembly, not a
     * bigger number.
     */
    @Bean
    fun collabWebSocketContainer(): ServletServerContainerFactoryBean =
        ServletServerContainerFactoryBean().apply {
            setMaxBinaryMessageBufferSize(maxFrameBytes)
            setMaxTextMessageBufferSize(maxFrameBytes)
        }

    companion object {
        /** Referenced by SecurityConfig, so the matcher and the mapping cannot drift apart. */
        const val DOCUMENTS_PATH = "/ws/documents"

        const val DEFAULT_MAX_FRAME_BYTES = 2 * 1024 * 1024
    }
}
