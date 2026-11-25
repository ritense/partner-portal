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

import com.ritense.partnerportal.api.generated.model.CaseWidgetDto
import com.ritense.partnerportal.api.generated.model.CaseWidgetTabDto
import com.ritense.partnerportal.exceptions.CaseNotFoundException
import com.ritense.partnerportal.valtimo.ValtimoClient
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientResponseException

/**
 * Forwards a widgets tab from Valtimo unchanged: the widget definitions and the values Valtimo
 * resolved for them. The portal models only the fields it renders a tab bar with; each widget's
 * own `properties` and resolved `data` are carried as raw JSON so the renderer stays faithful to
 * Valtimo's widget model and no widget type needs a portal-side schema.
 */
@Service
class CaseWidgetService(
    private val valtimo: ValtimoClient,
) {
    fun widgetTab(
        documentId: String,
        tabKey: String,
    ): CaseWidgetTabDto =
        try {
            val config = valtimo.widgetTabConfig(documentId, tabKey)
            val widgetsNode = config.path("widgets")
            val widgets =
                (0 until widgetsNode.size()).map { i ->
                    val widget = widgetsNode.get(i)
                    val key = widget.path("key").asString()
                    val type = widget.path("type").asString()
                    // Valtimo has no data provider for these types and answers 404 on their
                    // data endpoint, which must not read as an inaccessible case.
                    val data = if (type in TYPES_WITHOUT_DATA) "null" else widgetData(documentId, tabKey, key)
                    CaseWidgetDto(
                        key = key,
                        widgetType = type,
                        title = widget.path("title").asString(),
                        width = widget.path("width").asInt().toLong(),
                        color = widget.path("color").asString(),
                        highContrast = widget.path("highContrast").asBoolean(),
                        icon = widget.path("icon").takeUnless { it.isMissingNode || it.isNull }?.asString(),
                        isCompact = widget.path("isCompact").takeUnless { it.isMissingNode || it.isNull }?.asBoolean(),
                        properties = widget.path("properties").toString(),
                        data = data ?: "null",
                        dataError = if (data == null) true else null,
                    )
                }
            CaseWidgetTabDto(key = config.path("key").asString(), widgets = widgets)
        } catch (exception: RestClientResponseException) {
            // A case or tab the partner may not see is refused by Valtimo's PBAC (403) or absent
            // (404). Both collapse to the portal's neutral 404, never confirming the case exists.
            if (exception.statusCode.value() == 403 || exception.statusCode.value() == 404) {
                throw CaseNotFoundException(documentId)
            }
            throw exception
        }

    /**
     * One widget's resolved data, or `null` when Valtimo failed on it with a 5xx: that widget alone
     * is marked failed, so one broken widget does not take the whole tab down. A 403/404 is rethrown
     * to collapse into the neutral not-found.
     */
    private fun widgetData(
        documentId: String,
        tabKey: String,
        widgetKey: String,
    ): String? =
        try {
            valtimo.widgetData(documentId, tabKey, widgetKey).toString()
        } catch (exception: RestClientResponseException) {
            if (!exception.statusCode.is5xxServerError) throw exception
            logger.warn { "Valtimo failed on widget $widgetKey of tab $tabKey for document $documentId: ${exception.statusCode}" }
            null
        }

    companion object {
        private val logger = KotlinLogging.logger {}
    }
}

private val TYPES_WITHOUT_DATA = setOf("divider", "text", "custom")
