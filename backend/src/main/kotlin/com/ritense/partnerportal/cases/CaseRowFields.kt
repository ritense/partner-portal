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

package com.ritense.partnerportal.cases

import com.ritense.partnerportal.config.PartnerPortalProperties
import com.ritense.partnerportal.domain.CaseRow
import com.ritense.partnerportal.domain.Zaaknummer
import com.ritense.partnerportal.valtimo.ValtimoCaseRow
import java.time.Instant
import java.time.ZoneId

/**
 * Reading a search row's configured list columns. Shared by the list and the detail, which read
 * the same row shape — `items: [{key, value}]`, one entry per column configured in Valtimo —
 * and differ only in what they do with it.
 *
 * Values arrive as whatever Jackson made of the JSON, so every accessor states its own coercion
 * rather than casting. [strings] is the one that is not obvious: a column over a JSON array
 * (`doc:participants`) really does come back as an array, not as a rendered string, even with
 * `displayType: text` — verified against the running Valtimo rather than assumed.
 */
internal val CASE_ZONE: ZoneId = ZoneId.of("Europe/Amsterdam")

internal fun ValtimoCaseRow.columns(): Map<String, Any?> = items.associate { it.key to it.value }

/**
 * One search row as the domain sees it. The list maps every row this way and the detail maps the
 * single row it resolved, so the zaaknummer, the status key and the "bijgewerkt" fallback are
 * decided once rather than once per screen.
 */
internal fun ValtimoCaseRow.toCaseRow(
    props: PartnerPortalProperties,
    openTaskCount: Int = 0,
): CaseRow {
    val items = columns()
    return CaseRow(
        id = id,
        naam = items.text(props.case.columns.naam),
        zaaknummer =
            Zaaknummer.of(
                props.case.zaaknummerPrefix,
                items.instant(props.case.columns.createdOn),
                items.long(props.case.columns.sequence),
                CASE_ZONE,
            ),
        soort = items.text(props.case.columns.soort),
        statusKey = items.text(props.case.columns.status).ifBlank { null },
        openTaskCount = openTaskCount,
        // modifiedOn is null on a never-modified case.
        bijgewerkt =
            items.instantOrNull(props.case.columns.modifiedOn)
                ?: items.instant(props.case.columns.createdOn),
    )
}

internal fun Map<String, Any?>.text(key: String): String = this[key]?.toString().orEmpty()

internal fun Map<String, Any?>.strings(key: String): List<String> =
    when (val value = this[key]) {
        is Collection<*> -> value.mapNotNull { it?.toString() }
        is String -> value.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList()
        else -> emptyList()
    }

internal fun Map<String, Any?>.long(key: String): Long =
    when (val value = this[key]) {
        is Number -> value.toLong()
        is String -> value.toLongOrNull() ?: 0L
        else -> 0L
    }

internal fun Map<String, Any?>.instant(key: String): Instant = instantOrNull(key) ?: error("Missing required date value for column '$key'")

internal fun Map<String, Any?>.instantOrNull(key: String): Instant? =
    when (val value = this[key]) {
        is String -> value.takeIf { it.isNotBlank() }?.let(Instant::parse)
        is Number -> Instant.ofEpochMilli(value.toLong())
        else -> null
    }
