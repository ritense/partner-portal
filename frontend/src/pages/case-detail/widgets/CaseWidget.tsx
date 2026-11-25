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
import {FieldsWidget, type FieldConfig} from '@/pages/case-detail/widgets/FieldsWidget'
import {TextWidget} from '@/pages/case-detail/widgets/TextWidget'
import {TableWidget, type TableColumn} from '@/pages/case-detail/widgets/TableWidget'
import {CollectionWidget, type CollectionField} from '@/pages/case-detail/widgets/CollectionWidget'
import {asPage} from '@/pages/case-detail/widgets/page'
import {TasksTab} from '@/pages/case-detail/TasksTab'
import type {DisplayProperties} from '@/pages/case-detail/widgets/formatValue'
import {HighlightWidget} from '@/pages/case-detail/widgets/HighlightWidget'
import {highlightValue} from '@/pages/case-detail/widgets/highlight'
import {MetrolineWidget} from '@/pages/case-detail/widgets/MetrolineWidget'
import {FormioWidget} from '@/pages/case-detail/widgets/FormioWidget'
import {parseTaskForm} from '@/pages/taken/taskFormDefinition'
import {asMetrolineConfig, asMetrolineItems, metrolineSteps} from '@/pages/case-detail/widgets/metroline'

const SUPPORTED = new Set(['fields', 'table', 'collection', 'text', 'metroline', 'formio'])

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

/** A Valtimo `custom` widget's `componentKey` for the case's tasks, drawn by the portal. */
const TASKS_COMPONENT_KEY = 'taken'

export function CaseWidget({caseId, widget}: {caseId: string; widget: CaseWidgetDto}) {
    const {t} = useTranslation()

    if (widget.widgetType === 'custom' && componentKey(widget) === TASKS_COMPONENT_KEY) {
        return (
            <div style={widgetSpan(widget.width)}>
                <TasksTab caseId={caseId} />
            </div>
        )
    }

    if (widget.widgetType === 'divider') {
        return (
            <h2 className="widget-divider" style={widgetSpan(4)}>
                {widget.title}
            </h2>
        )
    }

    if (widget.dataError) {
        return (
            <WidgetCard widget={widget}>
                <p className="widget-card__notice">{t('caseDetail.widgets.failed')}</p>
            </WidgetCard>
        )
    }

    if (widget.widgetType === 'highlight') {
        const parsed = parseWidget(widget)
        const value = parsed
            ? highlightValue(parsed.data, (yes) => t(yes ? 'caseDetail.widgets.yes' : 'caseDetail.widgets.no'))
            : undefined
        if (value !== undefined) return <HighlightWidget widget={widget} value={value} />
        return (
            <WidgetCard widget={widget}>
                <p className="widget-card__notice">{t('caseDetail.widgets.unreadable')}</p>
            </WidgetCard>
        )
    }

    if (!SUPPORTED.has(widget.widgetType)) {
        return (
            <WidgetCard widget={widget}>
                <p className="widget-card__notice">{t('caseDetail.widgets.unsupported')}</p>
            </WidgetCard>
        )
    }

    const parsed = parseWidget(widget)
    const body = parsed && renderBody(widget.widgetType, parsed, widget.data)
    if (body === null) {
        return (
            <WidgetCard widget={widget}>
                <p className="widget-card__notice">{t('caseDetail.widgets.unreadable')}</p>
            </WidgetCard>
        )
    }

    return <WidgetCard widget={widget}>{body}</WidgetCard>
}

function componentKey(widget: CaseWidgetDto): unknown {
    try {
        return asRecord(JSON.parse(widget.properties))?.componentKey
    } catch {
        return undefined
    }
}

function asRecord(value: unknown): Record<string, unknown> | null {
    return value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : null
}

/** The widget body, `undefined` for a type whose body is still to come, or `null` when the payload does not fit. */
function renderBody(type: string, {properties, data}: ParsedWidget, rawData: string) {
    switch (type) {
        case 'fields': {
            const columns = asRecord(properties)?.columns
            if (!Array.isArray(columns) || !columns.every(Array.isArray)) return null
            return <FieldsWidget columns={columns as FieldConfig[][]} data={asRecord(data)} />
        }
        case 'text': {
            const content = asRecord(properties)?.content
            return typeof content === 'string' ? <TextWidget content={content} /> : null
        }
        case 'table': {
            const props = asRecord(properties)
            const page = asPage(data)
            if (!Array.isArray(props?.columns) || !page) return null
            return (
                <TableWidget
                    columns={props.columns as TableColumn[]}
                    firstColumnAsTitle={props.firstColumnAsTitle === true}
                    page={page}
                />
            )
        }
        case 'collection': {
            const props = asRecord(properties)
            const page = asPage(data)
            if (!Array.isArray(props?.fields) || !page) return null
            return (
                <CollectionWidget
                    titleDisplay={asRecord(props.title)?.displayProperties as DisplayProperties | undefined}
                    fields={props.fields as CollectionField[]}
                    page={page}
                />
            )
        }
        case 'metroline': {
            const config = asMetrolineConfig(properties)
            const items = asMetrolineItems(data)
            if (!config || !items) return null
            return (
                <MetrolineWidget
                    steps={metrolineSteps(items, config.mode)}
                    vertical={config.orientation === 'VERTICAL'}
                />
            )
        }
        case 'formio':
            return parseTaskForm(rawData) ? <FormioWidget definition={rawData} /> : null
        default:
            return undefined
    }
}
