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

package com.ritense.partnerportal.valtimo

import com.ritense.partnerportal.config.PartnerPortalProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import java.net.URI

/**
 * The only outbound surface. Valtimo applies PBAC in SQL on the searches, so a denial shrinks the
 * result rather than throwing; elsewhere a denial is a 403. [resourceBytes] is not authorized by
 * Valtimo at all.
 */
@Component
class ValtimoClient(
    @param:Qualifier("valtimoRestClient") private val rest: RestClient,
    @param:Qualifier("objectStoreRestClient") private val objectStore: RestClient,
    @param:Qualifier("valtimoBackgroundRestClient") private val background: RestClient,
    private val props: PartnerPortalProperties,
) {
    /**
     * The case-list endpoint, not `/api/v1/document-search`: a document's `content` is absent from
     * every REST representation Valtimo offers.
     */
    fun searchCases(): List<ValtimoCaseRow> = searchCases(rest, bearer = null)

    /** The same search off a request thread, where `SecurityContextHolder` is empty. */
    fun searchCasesAs(accessToken: String): List<ValtimoCaseRow> = searchCases(background, bearer = accessToken)

    private fun searchCases(
        client: RestClient,
        bearer: String?,
    ): List<ValtimoCaseRow> =
        everyPage { page ->
            client
                .post()
                .uri {
                    it
                        .path("/api/v1/case/{key}/search")
                        .queryParam("page", page)
                        .queryParam("size", props.valtimo.pageSize)
                        .build(props.case.definitionKey)
                }.contentType(MediaType.APPLICATION_JSON)
                .apply { bearer?.let { token -> headers { headers -> headers.setBearerAuth(token) } } }
                .body("{}")
                .retrieve()
                .body(object : ParameterizedTypeReference<RestPage<ValtimoCaseRow>>() {})!!
        }

    /** `TaskExtended` carries `caseDocumentId`, so one read yields every per-case count. */
    fun myOpenTasks(): List<ValtimoTask> = tasks(props.valtimo.taskFilter)

    /** `TEAM` = offered to my teams; `ALL` = every open task Valtimo lets me see (case-scoped). */
    fun tasks(filter: String): List<ValtimoTask> = tasks(rest, filter, bearer = null)

    fun tasksAs(
        filter: String,
        accessToken: String,
    ): List<ValtimoTask> = tasks(background, filter, bearer = accessToken)

    private fun tasks(
        client: RestClient,
        filter: String,
        bearer: String?,
    ): List<ValtimoTask> =
        everyPage { page ->
            client
                .get()
                .uri {
                    it
                        .path("/api/v2/task")
                        .queryParam("filter", filter)
                        .queryParam("page", page)
                        .queryParam("size", props.valtimo.pageSize)
                        .build()
                }.apply { bearer?.let { token -> headers { headers -> headers.setBearerAuth(token) } } }
                .retrieve()
                .body(object : ParameterizedTypeReference<RestPage<ValtimoTask>>() {})!!
        }

    /** A task's linked form, prefilled from the case; null when the task has none or is out of reach. */
    fun taskForm(taskId: String): ValtimoTaskForm? = taskForm(rest, taskId, bearer = null)

    fun taskFormAs(
        taskId: String,
        accessToken: String,
    ): ValtimoTaskForm? = taskForm(background, taskId, bearer = accessToken)

    private fun taskForm(
        client: RestClient,
        taskId: String,
        bearer: String?,
    ): ValtimoTaskForm? =
        try {
            client
                .get()
                .uri("/api/v2/process-link/task/{id}", taskId)
                .apply { bearer?.let { token -> headers { headers -> headers.setBearerAuth(token) } } }
                .retrieve()
                .body(ValtimoTaskForm::class.java)
        } catch (_: HttpClientErrorException.NotFound) {
            null
        }

    /** Valtimo takes the assignee's Keycloak `sub`; an e-mail address here is a 500. */
    fun assign(
        taskId: String,
        assignee: String,
    ) {
        rest
            .post()
            .uri("/api/v1/task/{id}/assign", taskId)
            .contentType(MediaType.APPLICATION_JSON)
            .body(mapOf("assignee" to assignee))
            .retrieve()
            .toBodilessEntity()
    }

    /**
     * Completes the task with its form data. Valtimo maps each field to the case through the
     * form's own targetKeys and validates nothing else. A refusal is a 400 whose only content is
     * "Unexpected error … referenceId", hence the errors list rather than a model.
     */
    fun submitTaskForm(
        processLinkId: String,
        documentId: String,
        taskId: String,
        data: JsonNode,
    ): List<String> =
        rest
            .post()
            .uri {
                it
                    .path("/api/v1/process-link/{id}/form/submission")
                    .queryParam("documentId", documentId)
                    .queryParam("taskInstanceId", taskId)
                    .build(processLinkId)
            }.contentType(MediaType.APPLICATION_JSON)
            .body(data)
            .retrieve()
            .body(ValtimoSubmissionResult::class.java)
            ?.errors
            .orEmpty()

    /** The case audit's task completions: the only record of a finished task a partner may read. */
    fun completedTasks(caseId: String): List<ValtimoAuditEvent> =
        everyPage { page ->
            rest
                .get()
                .uri {
                    it
                        .path("/api/v1/process-document/instance/document/{id}/audit")
                        .queryParam("page", page)
                        .queryParam("size", props.valtimo.pageSize)
                        .build(caseId)
                }.retrieve()
                .body(object : ParameterizedTypeReference<RestPage<ValtimoAuditRecord>>() {})!!
        }.map { it.auditEvent }
            .filter { it.className.endsWith(".TaskCompletedEvent") }

    /** The `{}` body is required: bodyless is a 400 and `{}` a 200, the same quirk [attachToCase] has. */
    fun completeTask(taskId: String) {
        rest
            .post()
            .uri("/api/v1/task/{taskId}/complete", taskId)
            .contentType(MediaType.APPLICATION_JSON)
            .body("{}")
            .retrieve()
            .toBodilessEntity()
    }

    fun internalStatuses(): List<ValtimoInternalStatus> =
        rest
            .get()
            .uri("/api/v1/case-definition/{key}/internal-status", props.case.definitionKey)
            .retrieve()
            .body(object : ParameterizedTypeReference<List<ValtimoInternalStatus>>() {})!!

    /**
     * The files on a case. There is no `GET /api/v1/document/{id}/resource` — that path does not
     * exist; the file list is the `relatedFiles` array embedded in the case document.
     */
    fun caseFiles(caseId: String): List<ValtimoRelatedFile> =
        rest
            .get()
            .uri("/api/v1/document/{id}", caseId)
            .retrieve()
            .body(ValtimoCaseDocument::class.java)
            ?.relatedFiles
            .orEmpty()

    /** The 400 is read, not thrown: this endpoint reports business failures in the body. */
    fun modifyDocument(
        caseId: String,
        content: JsonNode,
    ) {
        val answer =
            rest
                .put()
                .uri("/api/v1/document")
                .contentType(MediaType.APPLICATION_JSON)
                .body(ValtimoModifyDocument(documentId = caseId, content = content))
                .retrieve()
                .onStatus({ it == HttpStatus.BAD_REQUEST }) { _, _ -> }
                .body(JsonNode::class.java)
                ?: error("Valtimo answered the write to case $caseId with no body")

        val errors = answer.path("errors").mapNotNull { it.takeIf { node -> node.isString }?.asString() }
        if (errors.isNotEmpty()) throw ValtimoRejectedException(ValtimoFailure.FieldErrors(errors))
    }

    /**
     * The bytes of one registered file, in two hops: `/api/v1/resource/{id}/download` is absent
     * from `s3-resource`'s security configuration and 403s for everyone, so Valtimo serves a
     * pre-signed URL that the portal fetches server-side. The URL must not be rewritten (the store
     * signs the Host header) and must not carry the user's token, hence the bare [objectStore].
     *
     * **`GET /api/v1/resource/{id}` applies no PBAC at all**: any authenticated Valtimo user can
     * resolve any resource id, so the case-scoped check lives in the caller.
     */
    fun resourceBytes(resourceId: String): ValtimoResourceContent {
        val resource =
            rest
                .get()
                .uri("/api/v1/resource/{id}", resourceId)
                .retrieve()
                .body(ValtimoResourceUrl::class.java)
                ?: error("Valtimo returned no pre-signed URL for resource $resourceId")

        return ValtimoResourceContent(
            fileName = resource.resource.name,
            bytes =
                objectStore
                    .get()
                    // URI, not a URI template: the signature covers the percent-encoding too,
                    // and a template would re-encode the `%20`s in a filename.
                    .uri(URI.create(resource.url))
                    .retrieve()
                    .body(ByteArray::class.java)
                    ?: ByteArray(0),
        )
    }

    /**
     * Step one of an upload: Valtimo picks the object key and signs a PUT at it. The response body
     * is the URL itself, not JSON around it. `POST /api/v1/resource/temp` is not an alternative —
     * [registerResource] derives the extension from the key and a temp id has none, so it 400s.
     */
    fun signUpload(fileName: String): ValtimoSignedUpload {
        val url =
            rest
                .get()
                .uri("/api/v1/resource/pre-signed-url/{name}", fileName)
                .retrieve()
                .body(String::class.java)
                ?: error("Valtimo returned no pre-signed URL for '$fileName'")

        // The path is /{bucket}/{key}; `URI.getPath()` decodes the percent-encoding the signature
        // carries, which is what `register` wants back.
        val key =
            URI
                .create(url)
                .path
                .removePrefix("/")
                .substringAfter('/')
        return ValtimoSignedUpload(url = url, key = key)
    }

    /**
     * Step two: the bytes, straight at the store, with Valtimo's URL used byte-for-byte. The query
     * signature authorizes this, and the store signs the Host header, so nothing may be re-pointed.
     */
    fun putBytes(
        signedUrl: String,
        bytes: ByteArray,
    ) {
        objectStore
            .put()
            .uri(URI.create(signedUrl))
            .body(bytes)
            .retrieve()
            .toBodilessEntity()
    }

    /** Step three: tell Valtimo about the object that is now in its bucket. */
    fun registerResource(
        key: String,
        fileName: String,
        sizeInBytes: Long,
    ): String =
        rest
            .put()
            .uri("/api/v1/resource")
            .contentType(MediaType.APPLICATION_JSON)
            .body(ValtimoResourceRegistration(key = key, name = fileName, sizeInBytes = sizeInBytes))
            .retrieve()
            .body(ValtimoRegisteredResource::class.java)
            ?.id
            ?: error("Valtimo registered '$fileName' but returned no resource id")

    /**
     * Step four, and the only one Valtimo authorizes: attaching needs `modify` on
     * `JsonSchemaDocument` under the `$.participants` condition. The empty JSON body is required —
     * the endpoint takes no parameters but answers a bodyless request with 415.
     */
    fun attachToCase(
        caseId: String,
        resourceId: String,
    ) {
        rest
            .post()
            .uri("/api/v1/document/{caseId}/resource/{resourceId}", caseId, resourceId)
            .contentType(MediaType.APPLICATION_JSON)
            .body("{}")
            .retrieve()
            .toBodilessEntity()
    }

    /**
     * The tabs configured for one case, as the current partner's *role* may see them: Valtimo
     * filters this by the `CaseTab` view permission and nothing else. It is **not** case-scoped —
     * probed against the running 13.53.0, a partner who is not on a case still gets that case's
     * tab list, and a role without the permission gets `[]`. So the per-case check has to happen
     * before this call, and does: both callers resolve the row out of the PBAC-filtered
     * `searchCases()` first. See `caseDetailDto`.
     */
    fun caseTabs(documentId: String): List<ValtimoCaseTab> =
        rest
            .get()
            .uri("/api/v1/document/{id}/tab", documentId)
            .retrieve()
            .body(object : ParameterizedTypeReference<List<ValtimoCaseTab>>() {})!!

    /**
     * A widgets tab's configuration (the `widgets` array with their types, titles, layout and value
     * paths), returned as a raw tree because the portal forwards it unchanged rather than modelling
     * every widget type. PBAC applies: a partner who may not see the case is refused.
     */
    fun widgetTabConfig(
        documentId: String,
        tabKey: String,
    ): JsonNode =
        rest
            .get()
            .uri("/api/v1/document/{id}/widget-tab/{tab}", documentId, tabKey)
            .retrieve()
            .body(JsonNode::class.java)!!

    /**
     * One widget's resolved values — Valtimo evaluates the widget's `doc:` paths against the case
     * document server-side (document content is never exposed over REST) and returns the values,
     * which the portal forwards unchanged.
     */
    fun widgetData(
        documentId: String,
        tabKey: String,
        widgetKey: String,
    ): JsonNode =
        rest
            .get()
            .uri("/api/v1/document/{id}/widget-tab/{tab}/widget/{widget}", documentId, tabKey, widgetKey)
            .retrieve()
            .body(JsonNode::class.java)!!

    /**
     * Where an `external_plugin` tab's iframe points, resolved by Valtimo from the tab's
     * `contentKey` (`{configurationId}[:{bundleKey}]`). Returned raw: `bundleUrl`,
     * `configurationId`, `bundleKey` and a `context` object the portal forwards into the frame
     * unchanged rather than modelling.
     *
     * Unlike `caseTabs`, this one *is* case-scoped — probed against the running 13.53.0, a partner
     * who is not on the case gets `403 error.accessDenied`, the same answer `GET /api/v1/document/{id}`
     * gives. The caller collapses that into the portal's neutral 404 all the same, because the
     * visibility check it runs first has already decided the question.
     */
    fun externalPluginTab(
        documentId: String,
        tabKey: String,
    ): JsonNode =
        rest
            .get()
            .uri("/api/v1/document/{id}/external-plugin-tab/{tab}", documentId, tabKey)
            .retrieve()
            .body(JsonNode::class.java)!!

    /**
     * A short-lived token naming *this* user to one plugin configuration, for the plugin host to
     * introspect. HS256, fifteen minutes, `{sub, type: external_plugin_user, roles, plugin_config_id}`.
     *
     * This is what keeps the partner's identity intact through the relay: the plugin host runs
     * `gzacApi.asUser` as whoever this token names, so a case the partner is not on is refused by
     * Valtimo's own PBAC inside the sandbox and the portal re-decides nothing. The endpoint is
     * `.authenticated()` rather than admin-gated — probed at 13.53.0, a `ROLE_EXTERNAL_PARTNER`
     * principal mints one — which is why no service account and no `ADMIN_TOKEN` appear anywhere
     * in this path.
     *
     * Minted per call rather than cached: Valtimo answers in milliseconds, and a cache is a
     * second expiry clock to get wrong in a BFF that is otherwise stateless.
     */
    fun mintUserToken(configurationId: String): String =
        rest
            .post()
            .uri("/api/v1/external-plugin/configuration/{id}/user-token", configurationId)
            .contentType(MediaType.APPLICATION_JSON)
            .body("{}")
            .retrieve()
            .body(JsonNode::class.java)!!
            .path("userToken")
            .asString()

    /**
     * Every page of a paged Valtimo endpoint, not the first one.
     *
     * `partnerportal.valtimo.page-size` is a transport detail and never an answer: all three paged
     * reads here are filtered *by the portal* afterwards — the tasks of one case, the audit events
     * that are task completions, the case row with this id — so a row left on page two is a row
     * that silently does not exist. The caller it bites first is the coördinator, whose PBAC
     * carries no condition at all: their `filter=ALL` is every open task of every case, where a
     * partner's is one team's. That is how a dossier can lose its Risicoduiding tab for the
     * coördinator while three partners are still holding its sections — `/api/v2/task` answers
     * newest-first, so it is the *older* dossiers whose tasks fall off the end.
     *
     * `totalElements` says when to stop. An empty page stops it too, so a server that reports a
     * total it will not serve cannot spin this forever.
     */
    private fun <T> everyPage(page: (Int) -> RestPage<T>): List<T> {
        val rows = mutableListOf<T>()
        var index = 0
        do {
            val answer = page(index++)
            rows += answer.content
        } while (answer.content.isNotEmpty() && rows.size < answer.totalElements)
        return rows
    }
}
