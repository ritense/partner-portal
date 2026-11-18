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
import {useEffect, useState} from 'react'
import {useTranslation} from 'react-i18next'
import {Button, TextInput} from '@carbon/react'
import {Add, TrashCan} from '@carbon/react/icons'
import * as Y from 'yjs'
import type {FormVeldDto} from '@/api/generated/models/formVeldDto'
import {mergeInto} from '@/pages/case-detail/yText'

interface RowsFieldProps {
    veld: FormVeldDto
    values: Y.Map<unknown>
    readOnly: boolean
}

export function RowsField({veld, values, readOnly}: RowsFieldProps) {
    const {t} = useTranslation()
    const rows = useRows(values, veld.key)

    if (!rows) return null

    const addRow = () => {
        const row = new Y.Map<unknown>()
        veld.kolommen.forEach((kolom) => row.set(kolom.key, new Y.Text()))
        rows.push([row])
    }

    return (
        <div className="rows-field">
            <table>
                <caption className="cds--visually-hidden">{veld.label}</caption>
                <thead>
                    <tr>
                        {veld.kolommen.map((kolom) => (
                            <th key={kolom.key} scope="col">
                                {kolom.label}
                            </th>
                        ))}
                        {!readOnly && <th scope="col" className="cds--visually-hidden" />}
                    </tr>
                </thead>
                <tbody>
                    {rows.map((row, index) => (
                        <tr key={`${veld.key}-${index}`}>
                            {veld.kolommen.map((kolom) => (
                                <td key={kolom.key}>
                                    <RowCell
                                        row={row}
                                        column={kolom.key}
                                        label={kolom.label}
                                        kolomType={kolom.kolomType}
                                        readOnly={readOnly}
                                    />
                                </td>
                            ))}
                            {!readOnly && (
                                <td className="rows-field__actions">
                                    <Button
                                        kind="ghost"
                                        size="sm"
                                        hasIconOnly
                                        renderIcon={TrashCan}
                                        iconDescription={t('caseDetail.risicoduiding.rows.remove')}
                                        onClick={() => rows.delete(index, 1)}
                                    />
                                </td>
                            )}
                        </tr>
                    ))}
                </tbody>
            </table>

            {!readOnly && (
                <Button kind="ghost" size="sm" renderIcon={Add} onClick={addRow}>
                    {t('caseDetail.risicoduiding.rows.add')}
                </Button>
            )}
        </div>
    )
}

function RowCell({
    row,
    column,
    label,
    kolomType,
    readOnly,
}: {
    row: Y.Map<unknown>
    column: string
    label: string
    kolomType: string
    readOnly: boolean
}) {
    const [value, setValue] = useState(() => textOf(row, column))

    useEffect(() => {
        const sync = () => setValue(textOf(row, column))
        sync()
        row.observeDeep(sync)
        return () => row.unobserveDeep(sync)
    }, [row, column])

    const change = (next: string) => {
        const entry = row.get(column)
        if (entry instanceof Y.Text) mergeInto(entry, next)
        else row.set(column, new Y.Text(next))
    }

    return (
        <TextInput
            id={`rows-${column}`}
            labelText={label}
            hideLabel
            size="sm"
            // A date cell is yyyy-MM-dd in the schema, and free text here is a write Valtimo
            // refuses at gereedmelding rather than a value anyone can correct in place.
            type={kolomType === 'datum' ? 'date' : 'text'}
            value={value}
            readOnly={readOnly}
            onChange={(event: {target: {value: string}}) => change(event.target.value)}
        />
    )
}

// The revision counter earns its keep: a `Y.Array` mutates in place and React compares by identity.
function useRows(values: Y.Map<unknown>, key: string): Y.Array<Y.Map<unknown>> | undefined {
    const [, setRevision] = useState(0)

    useEffect(() => {
        const bump = () => setRevision((previous) => previous + 1)
        values.observeDeep(bump)
        return () => values.unobserveDeep(bump)
    }, [values, key])

    const entry = values.get(key)
    return entry instanceof Y.Array ? (entry as Y.Array<Y.Map<unknown>>) : undefined
}

function textOf(row: Y.Map<unknown>, column: string): string {
    const entry = row.get(column)
    if (entry instanceof Y.Text) return entry.toString()
    return typeof entry === 'string' ? entry : ''
}
