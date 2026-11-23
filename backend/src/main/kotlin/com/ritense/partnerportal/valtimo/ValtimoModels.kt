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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import tools.jackson.databind.JsonNode

/**
 * Spring Data's `PageImpl` has no deserialising constructor, so every paged Valtimo response is
 * read into this instead. `@JsonIgnoreProperties(ignoreUnknown = true)` covers the rest of the
 * page envelope (`pageable`, `first`, `last`, `sort`, ...) that nothing here reads.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class RestPage<T>(
    val content: List<T> = emptyList(),
    val totalElements: Long = 0,
)

/**
 * One row from `POST /api/v1/case/{key}/search`. `items` carries exactly the columns configured
 * in Valtimo's `…/case/list/<key>.case-list.json` — see the Key Discovery that a document's
 * `content` is never in any Valtimo REST representation. Valtimo may add columns the PP's
 * `case-list.json` does not request (observed: `assigneeFullName`), so lookups are by key, not
 * position.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoCaseRow(
    val id: String,
    val items: List<ValtimoCaseItem> = emptyList(),
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoCaseItem(
    val key: String,
    val value: Any?,
)

/** `TaskExtended`. [taskDefinitionKey] is the BPMN activity id, the only mark of a section task. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoTask(
    val id: String,
    val caseDocumentId: String?,
    val taskDefinitionKey: String? = null,
    val name: String = "",
    val description: String? = null,
    val due: String? = null,
    val assignee: String? = null,
    val assignedTeam: ValtimoTeamRef? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoTaskForm(
    val processLinkId: String,
    val properties: ValtimoTaskFormProperties = ValtimoTaskFormProperties(),
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoTaskFormProperties(
    val prefilledForm: JsonNode? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoSubmissionResult(
    val errors: List<String> = emptyList(),
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoTeamRef(
    val key: String,
    val title: String,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoAuditRecord(
    val auditEvent: ValtimoAuditEvent,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoAuditEvent(
    val className: String = "",
    val user: String? = null,
    val taskName: String? = null,
    val occurredOn: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoInternalStatus(
    val key: String,
    val title: String,
    val color: String,
    val order: Int,
)

/**
 * `GET /api/v1/document/{id}`. Only `relatedFiles` is read: `content` is absent from this
 * representation as it is from every other, which is why the case list goes through search and
 * the form's values through a widget.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoCaseDocument(
    val relatedFiles: List<ValtimoRelatedFile> = emptyList(),
)

/**
 * One entry of `relatedFiles`, verbatim — there is no `modifiedBy` or `modifiedOn` here, so the
 * Documenten tab's "Laatst gewijzigd door" and "Datum" columns read the `created*` pair.
 * `createdBy` is the uploading user's own username, not a service account.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoRelatedFile(
    val fileId: String,
    val fileName: String,
    val sizeInBytes: Long = 0,
    val createdOn: String? = null,
    val createdBy: String? = null,
)

/**
 * `GET /api/v1/resource/pre-signed-url/{name}` → where the bytes go, and under which key.
 *
 * Valtimo answers with the signed URL alone; [key] is read back out of its path rather than
 * computed, because the key layout is Valtimo's implementation detail and deriving it is how an
 * upgrade breaks the portal silently.
 */
data class ValtimoSignedUpload(
    val url: String,
    val key: String,
)

data class ValtimoModifyDocument(
    val documentId: String,
    val content: JsonNode,
)

/** The body `PUT /api/v1/resource` registers an object that is already in the bucket. */
data class ValtimoResourceRegistration(
    val key: String,
    val name: String,
    val sizeInBytes: Long,
)

/** Its answer: the resource id the case is then given. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoRegisteredResource(
    val id: String,
)

/** `GET /api/v1/resource/{id}` → a freshly signed URL plus the resource's own metadata. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoResourceUrl(
    val url: String,
    val resource: ValtimoResource,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoResource(
    val name: String,
    val extension: String? = null,
    val sizeInBytes: Long = 0,
)

/** What the portal streams back to the browser: the original filename and the bytes. */
data class ValtimoResourceContent(
    val fileName: String,
    val bytes: ByteArray,
) {
    // ByteArray in a data class: equals/hashCode are identity by default, which is wrong for a
    // value carrying bytes and is the standard Kotlin footgun. Spelled out rather than left.
    override fun equals(other: Any?): Boolean =
        this === other ||
            (other is ValtimoResourceContent && fileName == other.fileName && bytes.contentEquals(other.bytes))

    override fun hashCode(): Int = 31 * fileName.hashCode() + bytes.contentHashCode()
}

/**
 * One configured tab from `GET /api/v1/document/{id}/tab`, filtered by the user's `CaseTab` view
 * permission. `type` is `standard`, `widgets`, `formio` or `custom`; `contentKey` links a widgets
 * tab to its widget-tab config.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoCaseTab(
    val key: String,
    /** Null on a `standard` tab whose title Valtimo translates itself, such as `documents`. */
    val name: String?,
    val type: String,
    val contentKey: String,
    val showTasks: Boolean = false,
)
