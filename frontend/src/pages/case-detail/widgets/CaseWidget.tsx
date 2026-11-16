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
import {useTranslation} from 'react-i18next'
import type {CaseWidgetDto} from '@/api/generated/models/caseWidgetDto'
import {WidgetCard} from '@/pages/case-detail/widgets/WidgetCard'
import {widgetSpan} from '@/pages/case-detail/widgets/widgetSpan'

const SUPPORTED = new Set(['fields', 'table', 'collection', 'text'])

export interface ParsedWidget {
    properties: unknown
    data: unknown
}

function parseWidget(widget: CaseWidgetDto): ParsedWidget | null {
    try {
        return {properties: JSON.parse(widget.properties), data: JSON.parse(widget.data)}
    } catch {
        return null
    }
}

export function CaseWidget({widget}: {widget: CaseWidgetDto}) {
    const {t} = useTranslation()

    if (widget.widgetType === 'divider') {
        return (
            <h2 className="widget-divider" style={widgetSpan(4)}>
                {widget.title}
            </h2>
        )
    }

    if (!SUPPORTED.has(widget.widgetType)) {
        return (
            <WidgetCard widget={widget}>
                <p className="widget-card__notice">{t('detail.widgets.unsupported')}</p>
            </WidgetCard>
        )
    }

    if (!parseWidget(widget)) {
        return (
            <WidgetCard widget={widget}>
                <p className="widget-card__notice">{t('detail.widgets.unreadable')}</p>
            </WidgetCard>
        )
    }

    return <WidgetCard widget={widget} />
}
