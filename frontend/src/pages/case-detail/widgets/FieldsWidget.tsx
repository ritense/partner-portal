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
import {formatValue, isHidden, type DisplayProperties, type FormattedValue} from '@/pages/case-detail/widgets/formatValue'

export interface FieldConfig {
    key: string
    title: string
    displayProperties?: DisplayProperties
}

export function FieldValue({value}: {value: FormattedValue}) {
    if (typeof value === 'string') return <>{value}</>
    return (
        <a href={value.href} target="_blank" rel="noopener noreferrer">
            {value.text}
        </a>
    )
}

interface FieldsWidgetProps {
    columns: FieldConfig[][]
    data: Record<string, unknown> | null
}

export function FieldsWidget({columns, data}: FieldsWidgetProps) {
    return (
        <div className="fields-widget">
            {columns.map((column, index) => (
                <dl key={index} className="fields-widget__column">
                    {column.map((field) => {
                        const value = formatValue(data?.[field.key], field.displayProperties)
                        if (isHidden(value, field.displayProperties)) return null
                        return (
                            <div key={field.key} className="fields-widget__row">
                                <dt>{field.title}</dt>
                                <dd>
                                    <FieldValue value={value} />
                                </dd>
                            </div>
                        )
                    })}
                </dl>
            ))}
        </div>
    )
}
