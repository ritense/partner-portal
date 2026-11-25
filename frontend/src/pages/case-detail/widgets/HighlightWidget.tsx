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
import type {CSSProperties} from 'react'
import {useTranslation} from 'react-i18next'
import type {CaseWidgetDto} from '@/api/generated/models/caseWidgetDto'
import {widgetAccent} from '@/pages/case-detail/widgets/highlight'
import {widgetIcon} from '@/pages/case-detail/widgets/mdiIcon'
import {widgetSpan} from '@/pages/case-detail/widgets/widgetSpan'

export function HighlightWidget({widget, value}: {widget: CaseWidgetDto; value: string | null}) {
    const {t} = useTranslation()
    const style = {
        ...widgetSpan(1),
        '--widget-accent-color': widgetAccent(widget.color),
    } as CSSProperties

    return (
        <section
            className="widget-card highlight-widget"
            data-widget-type={widget.widgetType}
            style={style}
        >
            <header className="highlight-widget__header">
                <p className="highlight-widget__title" title={widget.title}>
                    {widget.title}
                </p>
                <span className="highlight-widget__icon">{widgetIcon(widget.icon, 18)}</span>
            </header>
            {value === null ? (
                <p className="highlight-widget__value highlight-widget__value--empty">
                    {t('caseDetail.widgets.noValue')}
                </p>
            ) : (
                <p className="highlight-widget__value" title={value}>
                    {value}
                </p>
            )}
        </section>
    )
}
