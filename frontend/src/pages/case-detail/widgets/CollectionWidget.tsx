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
import {FieldValue} from '@/pages/case-detail/widgets/FieldsWidget'
import {formatValue, isHidden, type DisplayProperties} from '@/pages/case-detail/widgets/formatValue'
import {PageNotice} from '@/pages/case-detail/widgets/PageNotice'
import type {WidgetPage} from '@/pages/case-detail/widgets/page'

export interface CollectionField {
    key: string
    title: string
    width?: 'half' | 'full'
    displayProperties?: DisplayProperties
}

interface CollectionWidgetProps {
    titleDisplay?: DisplayProperties
    fields: CollectionField[]
    page: WidgetPage
}

interface CollectionEntry {
    title?: unknown
    fields?: Record<string, unknown>
}

export function CollectionWidget({titleDisplay, fields, page}: CollectionWidgetProps) {
    const entries = page.content as CollectionEntry[]
    return (
        <>
            {entries.length > 0 && (
                <div className="collection-widget">
                    {entries.map((entry, index) => (
                        <article key={index} className="collection-widget__card">
                            <h4 className="collection-widget__title">
                                <FieldValue value={formatValue(entry?.title, titleDisplay)} />
                            </h4>
                            <dl className="collection-widget__fields">
                                {fields.map((field) => {
                                    const value = formatValue(entry?.fields?.[field.key], field.displayProperties)
                                    if (isHidden(value, field.displayProperties)) return null
                                    return (
                                        <div
                                            key={field.key}
                                            className={`collection-widget__field${field.width === 'half' ? ' collection-widget__field--half' : ''}`}
                                        >
                                            <dt>{field.title}</dt>
                                            <dd>
                                                <FieldValue value={value} />
                                            </dd>
                                        </div>
                                    )
                                })}
                            </dl>
                        </article>
                    ))}
                </div>
            )}
            <PageNotice page={page} />
        </>
    )
}
