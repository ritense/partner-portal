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
import {TextArea, TextInput} from '@carbon/react'
import * as Y from 'yjs'
import type {FormVeldDto} from '@/api/generated/models/formVeldDto'
import {FieldPresence} from '@/pages/case-detail/FieldPresence'
import type {FormPresentUser} from '@/pages/case-detail/useCollaborativeForm'
import {mergeInto} from '@/pages/case-detail/yText'

interface FormFieldProps {
    veld: FormVeldDto
    values: Y.Map<unknown>
    readOnly: boolean
    peers: FormPresentUser[]
    onFocus: (field: string | undefined) => void
}

export function FormField({veld, values, readOnly, peers, onFocus}: FormFieldProps) {
    const value = useYValue(values, veld.key)
    const long = veld.veldType === 'textarea'
    const id = `form-field-${veld.key}`

    const change = (next: string) => {
        const entry = values.get(veld.key)
        if (!long) {
            values.set(veld.key, next)
        } else if (entry instanceof Y.Text) {
            mergeInto(entry, next)
        } else {
            values.set(veld.key, new Y.Text(next))
        }
    }

    const shared = {
        id,
        labelText: veld.label,
        value,
        readOnly,
        onChange: (event: {target: {value: string}}) => change(event.target.value),
        onFocus: () => onFocus(veld.key),
        onBlur: () => onFocus(undefined),
    }

    return (
        <div className="form-field">
            {long ? <TextArea {...shared} rows={4} /> : <TextInput {...shared} />}
            <FieldPresence people={peers.filter((person) => person.field === veld.key)} />
        </div>
    )
}

// `observeDeep`: a keystroke inside a `Y.Text` the map holds is a change to the text, not the map.
function useYValue(values: Y.Map<unknown>, key: string): string {
    const [value, setValue] = useState(() => read(values, key))

    useEffect(() => {
        const sync = () => setValue(read(values, key))
        sync()
        values.observeDeep(sync)
        return () => values.unobserveDeep(sync)
    }, [values, key])

    return value
}

function read(values: Y.Map<unknown>, key: string): string {
    const entry = values.get(key)
    if (entry instanceof Y.Text) return entry.toString()
    return typeof entry === 'string' ? entry : ''
}
