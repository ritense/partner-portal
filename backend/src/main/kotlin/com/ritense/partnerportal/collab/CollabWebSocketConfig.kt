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
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository
import org.springframework.web.socket.config.annotation.EnableWebSocket
import org.springframework.web.socket.config.annotation.WebSocketConfigurer
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean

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
    @param:Value("\${partnerportal.collab.max-frame-bytes:$DEFAULT_MAX_FRAME_BYTES}")
    private val maxFrameBytes: Int,
) : WebSocketConfigurer {
    override fun registerWebSocketHandlers(registry: WebSocketHandlerRegistry) {
        registry
            .addHandler(relay, "$DOCUMENTS_PATH/*")
            .addInterceptors(CollabHandshakeInterceptor(sessions, authorizedClients, publicUrl))
    }

    /**
     * How large a single Yjs frame may be before Tomcat refuses it.
     *
     * Tomcat's default is 8 KB, and the first update a document ever receives is the whole
     * imported file in one frame: the browser converts the Valtimo file, calls `setContent`, and
     * Yjs emits one update roughly 1.5x the size of the source text. A 6 KB `.md` therefore
     * arrives as a ~9 KB frame, and Tomcat answers a frame it cannot buffer by closing the socket
     * with 1009 — after which nothing resends it, because the only copy was in the browser's
     * memory. 8 KB is a limit on document *size*, disguised as a transport setting.
     *
     * The trade-off this number is: Tomcat allocates the buffer **per session**, so the cost is
     * multiplied by the number of concurrent editors, not by the number of documents. At 2 MiB,
     * fifty people typing at once is 100 MiB of buffer — affordable for a portal of this size,
     * and well inside the container's heap. Raising it to cover arbitrarily large files would
     * not be: the headroom has to stop somewhere.
     *
     * 2 MiB covers an import of roughly 1.3 MB of source text, which is a very long document and
     * far beyond anything this portal is meant for, while every subsequent keystroke is a frame
     * of tens of bytes. Both buffers are set because the limits are separate and only the binary
     * one is on the Yjs path today; a text frame on this socket would be a bug either way.
     *
     * If documents ever outgrow this, the answer is **not** a bigger number. It is
     * `supportsPartialMessages` on the handler plus reassembly in [YRelayHandler], which bounds
     * memory by what is in flight rather than by what each session might one day receive — the
     * "no async message support" half of Tomcat's own close reason. That is deliberately not done
     * here: it is more code and more risk than this bug warrants.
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

        /** 2 MiB — see [collabWebSocketContainer] for what is being traded for what. */
        const val DEFAULT_MAX_FRAME_BYTES = 2 * 1024 * 1024
    }
}
