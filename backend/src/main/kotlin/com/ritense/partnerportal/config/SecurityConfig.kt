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

import com.ritense.partnerportal.api.generated.endpoint.ClaimDocumentSeed
import com.ritense.partnerportal.api.generated.endpoint.ClaimTask
import com.ritense.partnerportal.api.generated.endpoint.FinaliseForm
import com.ritense.partnerportal.api.generated.endpoint.GetCase
import com.ritense.partnerportal.api.generated.endpoint.GetCaseDocuments
import com.ritense.partnerportal.api.generated.endpoint.GetCaseForm
import com.ritense.partnerportal.api.generated.endpoint.GetCasePluginTab
import com.ritense.partnerportal.api.generated.endpoint.GetCaseTasks
import com.ritense.partnerportal.api.generated.endpoint.GetCaseWidgetTab
import com.ritense.partnerportal.api.generated.endpoint.GetCases
import com.ritense.partnerportal.api.generated.endpoint.GetCurrentUser
import com.ritense.partnerportal.api.generated.endpoint.GetTask
import com.ritense.partnerportal.api.generated.endpoint.GetTasks
import com.ritense.partnerportal.api.generated.endpoint.ListDocumentVersions
import com.ritense.partnerportal.api.generated.endpoint.ListRoomComments
import com.ritense.partnerportal.api.generated.endpoint.MarkRoomCommentsRead
import com.ritense.partnerportal.api.generated.endpoint.MarkSectionReady
import com.ritense.partnerportal.api.generated.endpoint.OpenDocumentSession
import com.ritense.partnerportal.api.generated.endpoint.PostCasePluginTabData
import com.ritense.partnerportal.api.generated.endpoint.PostRoomComment
import com.ritense.partnerportal.api.generated.endpoint.SubmitTask
import com.ritense.partnerportal.api.generated.endpoint.WithdrawSectionReady
import com.ritense.partnerportal.collab.CollabWebSocketConfig
import com.ritense.partnerportal.documents.DocumentBinaryController
import com.ritense.partnerportal.documents.DocumentVersionBinaryController
import com.ritense.partnerportal.forms.FormFileController
import com.ritense.partnerportal.tasks.TaskFileController
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.HttpStatusEntryPoint
import org.springframework.security.web.csrf.CookieCsrfTokenRepository
import org.springframework.security.web.csrf.CsrfFilter
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher

/**
 * The BFF session. A Spring Boot confidential OIDC client: the browser gets an httpOnly session
 * cookie, the user's access token never leaves the server.
 */
@Configuration
@EnableWebSecurity
class SecurityConfig(
    private val clientRegistrationRepository: ClientRegistrationRepository,
    @param:Value("\${partnerportal.public-url}") private val publicUrl: String,
) {
    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain =
        http
            // No browser ever calls this API cross-origin: nginx (demo) and Vite (dev) proxy
            // /api, /login and /oauth2 from the SPA's own origin. No CORS anywhere in the PP.
            .cors { it.disable() }
            // Documents are the first write path, which is the condition the previous note here
            // named. The SPA reads the XSRF-TOKEN cookie and echoes it on every non-GET.
            //
            // The plain CsrfTokenRequestAttributeHandler, not Spring Security 7's `spa()`: that
            // preset masks the token per request (BREACH) and accepts the raw cookie value only
            // from the header. Logout cannot send a header — RP-initiated logout has to be a
            // top-level form POST so the browser can follow the 302 to Keycloak — so it arrives
            // as the `_csrf` parameter, which the masking handler would reject.
            .csrf { csrf ->
                csrf
                    .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                    .csrfTokenRequestHandler(CsrfTokenRequestAttributeHandler())
                    // The demo reset is an operator's curl from a terminal: no session, no
                    // cookie, nothing to forge. @Profile("demo") is what gates it — see
                    // DemoResetController — and CSRF would only break the documented command.
                    .ignoringRequestMatchers(
                        PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/demo/reset"),
                    )
            }
            // Writes the cookie that csrf() above would otherwise only produce lazily.
            .addFilterAfter(CsrfCookieFilter(), CsrfFilter::class.java)
            .authorizeHttpRequests { auth ->
                auth
                    .requestMatchers("/actuator/health", "/actuator/info")
                    .permitAll()
                    // DemoResetController itself is @Profile("demo"), so this path 404s outside
                    // the demo image; permitAll rather than authenticated is deliberate — see
                    // that controller's doc comment.
                    .requestMatchers(HttpMethod.POST, "/api/demo/reset")
                    .permitAll()
                    .requestMatchers(HttpMethod.GET, GetCases.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.GET, GetCase.Handler.pathTemplate)
                    .authenticated()
                    // The tabs' own payload. Its case-scoped refusal is Valtimo's, asked in
                    // CaseWidgetService; this chain only establishes there is a session.
                    .requestMatchers(HttpMethod.GET, GetCaseWidgetTab.Handler.pathTemplate)
                    .authenticated()
                    // Where an external-plugin tab's iframe points. Same posture: this chain
                    // establishes a session, and PluginTabService asks whether this user may see
                    // this case — answering a refusal with the neutral 404 the widgets tab gives.
                    .requestMatchers(HttpMethod.GET, GetCasePluginTab.Handler.pathTemplate)
                    .authenticated()
                    // The frame's data relay. A POST, so it carries the CSRF token like every
                    // other write — which matters more here than elsewhere: this is the one
                    // endpoint whose body is composed by code the portal did not write.
                    .requestMatchers(HttpMethod.POST, PostCasePluginTabData.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.GET, GetCaseDocuments.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.GET, GetTasks.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.GET, GetCaseTasks.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.GET, GetTask.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.POST, ClaimTask.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.POST, SubmitTask.Handler.pathTemplate)
                    .authenticated()
                    // Multipart, so hand-written like the document upload; the task's assignee
                    // check lives in TaskActionService.
                    .requestMatchers(HttpMethod.POST, TaskFileController.UPLOAD_PATH)
                    .authenticated()
                    .requestMatchers(HttpMethod.GET, GetCaseForm.Handler.pathTemplate)
                    .authenticated()
                    // The DELETE carries the CSRF token as much as the POST: neither is a safe method.
                    .requestMatchers(HttpMethod.POST, MarkSectionReady.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.DELETE, WithdrawSectionReady.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.POST, FinaliseForm.Handler.pathTemplate)
                    .authenticated()
                    // A file put on a form tab's `bestanden` field. Multipart, so hand-written
                    // like the two uploads above it; whether this user may write *this* section is
                    // FormService's answer, asked with the same predicate as the gereedmelding.
                    .requestMatchers(HttpMethod.POST, FormFileController.UPLOAD_PATH)
                    .authenticated()
                    // The download has no generated handler to take a path template from —
                    // Wirespec cannot express a binary response — so the constant lives on the
                    // controller and is referenced here rather than written twice.
                    .requestMatchers(HttpMethod.GET, DocumentBinaryController.DOWNLOAD_PATH)
                    .authenticated()
                    // The first write. Authenticated is all this chain checks; whether this user
                    // may write to *this* case is Valtimo's answer, asked in DocumentUploadService.
                    .requestMatchers(HttpMethod.POST, DocumentBinaryController.UPLOAD_PATH)
                    .authenticated()
                    // Opening a document for editing, and the claim on importing its Valtimo file
                    // into an empty CRDT. Both are POSTs, so both carry the CSRF token.
                    .requestMatchers(HttpMethod.POST, OpenDocumentSession.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.POST, ClaimDocumentSeed.Handler.pathTemplate)
                    .authenticated()
                    // Versions. The commit is the only write in the app that reaches Valtimo with
                    // content the browser composed — and the only one whose refusal there is the
                    // point: a user taken off the case types into a room that has not been
                    // re-checked yet, and their commit dies at Valtimo's PBAC. It is multipart,
                    // so it has no generated handler to take a path template from and the
                    // constant lives on its hand-written controller, like the two document ones.
                    .requestMatchers(HttpMethod.GET, ListDocumentVersions.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.POST, DocumentVersionBinaryController.COMMIT_PATH)
                    .authenticated()
                    // Opmerkingen. Three calls against one room's thread, and `authenticated()`
                    // is again all this chain decides — whether this user may be in *this* room is
                    // CommentService asking, the same way every other endpoint here does. The two
                    // POSTs carry the CSRF token like every other write.
                    .requestMatchers(HttpMethod.GET, ListRoomComments.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.POST, PostRoomComment.Handler.pathTemplate)
                    .authenticated()
                    .requestMatchers(HttpMethod.POST, MarkRoomCommentsRead.Handler.pathTemplate)
                    .authenticated()
                    // The Yjs relay. `authenticated()` is as far as this chain goes: whether this
                    // user may see *this* document's case is asked once at the handshake, inside
                    // the filter chain, where there is still a security context to ask Valtimo
                    // with — see CollabHandshakeInterceptor. The upgrade is a GET, so CSRF does
                    // not cover it and the interceptor's Origin check is what does.
                    .requestMatchers("${CollabWebSocketConfig.DOCUMENTS_PATH}/**")
                    .authenticated()
                    .requestMatchers(HttpMethod.GET, GetCurrentUser.Handler.pathTemplate)
                    .authenticated()
                    .anyRequest()
                    .denyAll()
            }.oauth2Login { login ->
                login
                    // Several authorization requests may be in flight for one session — see
                    // SessionAuthorizationRequestRepository for the sign-in this fixes.
                    .authorizationEndpoint { it.authorizationRequestRepository(SessionAuthorizationRequestRepository()) }
                    .defaultSuccessUrl(publicUrl, true)
                    // A failed callback says why in the log and tries once more, rather than
                    // leaving Spring's generated page to call everything "Invalid credentials".
                    .failureHandler(LoginFailureHandler(AUTHORIZATION_URI, FAILURE_URL))
            }.logout { logout -> logout.logoutSuccessHandler(oidcLogoutSuccessHandler()) }
            // An expired session on an XHR must be a 401 the SPA can act on, not a 302 to
            // Keycloak that fetch() would silently follow and fail to parse.
            .exceptionHandling {
                it.defaultAuthenticationEntryPointFor(
                    HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                    PathPatternRequestMatcher.pathPattern("/api/**"),
                )
            }.build()

    private fun oidcLogoutSuccessHandler() =
        OidcClientInitiatedLogoutSuccessHandler(clientRegistrationRepository)
            .apply { setPostLogoutRedirectUri(publicUrl) }

    companion object {
        /** Where the SPA sends a 401 and where a failed sign-in is retried: one path, written once. */
        const val AUTHORIZATION_URI = "/oauth2/authorization/keycloak"

        /** Spring's own generated page, which is only ever reached by a failure that repeated. */
        const val FAILURE_URL = "/login?error"
    }
}
