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
import type {ReactNode} from 'react'
import type {CaseWidgetDto} from '@/api/generated/models/caseWidgetDto'
import {widgetIcon} from '@/pages/case-detail/widgets/mdiIcon'
import {widgetSpan} from '@/pages/case-detail/widgets/widgetSpan'

export function WidgetCard({widget, children}: {widget: CaseWidgetDto; children?: ReactNode}) {
    return (
        <section
            className={`widget-card${widget.isCompact ? ' widget-card--compact' : ''}`}
            data-widget-type={widget.widgetType}
            style={widgetSpan(widget.width)}
        >
            <h3 className="widget-card__title">
                {widgetIcon(widget.icon)}
                <span>{widget.title}</span>
            </h3>
            {children}
        </section>
    )
}
