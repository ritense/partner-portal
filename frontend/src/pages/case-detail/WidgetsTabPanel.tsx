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
import {SkeletonPlaceholder} from '@carbon/react'
import {useCaseWidgetTab} from '@/api/cases'
import {EmptyState} from '@/components/EmptyState'

interface WidgetsTabPanelProps {
    caseId: string
    tabKey: string
    active: boolean
}

export function WidgetsTabPanel({caseId, tabKey, active}: WidgetsTabPanelProps) {
    const {t} = useTranslation()
    const {data, isLoading, notFound} = useCaseWidgetTab(caseId, tabKey, active)

    if (isLoading) {
        return (
            <div className="widget-grid">
                <SkeletonPlaceholder className="widget-card widget-card--skeleton" style={{gridColumn: 'span 2'}} />
                <SkeletonPlaceholder className="widget-card widget-card--skeleton" style={{gridColumn: 'span 2'}} />
            </div>
        )
    }

    if (notFound) {
        return <EmptyState title={t('detail.widgets.notFound')} />
    }

    if (!data) {
        return active ? <EmptyState title={t('detail.widgets.error')} /> : null
    }

    if (data.widgets.length === 0) {
        return <EmptyState title={t('detail.widgets.empty')} />
    }

    return (
        <div className="widget-grid">
            {data.widgets.map((widget) => (
                <section
                    key={widget.key}
                    className="widget-card"
                    data-widget-type={widget.widgetType}
                    style={{gridColumn: `span ${Math.min(4, Math.max(1, widget.width))}`}}
                >
                    <h3 className="widget-card__title">{widget.title}</h3>
                </section>
            ))}
        </div>
    )
}
