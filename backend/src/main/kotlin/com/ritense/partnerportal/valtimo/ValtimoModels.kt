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

/** `TaskExtended` carries `caseDocumentId`; this is the only field the PP reads off a task. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoTask(
    val id: String,
    val caseDocumentId: String?,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoInternalStatus(
    val key: String,
    val title: String,
    val color: String,
    val order: Int,
)

/**
 * One configured tab from `GET /api/v1/document/{id}/tab`, filtered by the user's `CaseTab` view
 * permission. `type` is `standard`, `widgets`, `formio` or `custom`; `contentKey` links a widgets
 * tab to its widget-tab config.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ValtimoCaseTab(
    val key: String,
    val name: String,
    val type: String,
    val contentKey: String,
    val showTasks: Boolean = false,
)
