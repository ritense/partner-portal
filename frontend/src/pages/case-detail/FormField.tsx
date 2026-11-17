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

interface FormFieldProps {
    veld: FormVeldDto
    values: Y.Map<unknown>
    readOnly: boolean
    peers: FormPresentUser[]
    onFocus: (field: string | undefined) => void
}

/**
 * Long text is held as a `Y.Text` so two people editing the same paragraph merge rather than
 * overwrite; a short value is a plain map entry, where last-write-wins is the honest behaviour for
 * a one-line answer and a character-level CRDT would be ceremony.
 */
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

// `observeDeep` rather than `observe`, because a keystroke inside a `Y.Text` held by the map is a
// change to the text and not to the map. The local edit comes back through the same observer, so
// the input stays controlled with no second source of truth.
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

// The smallest edit that produces what was typed: the unchanged head and tail are left alone, so
// a remote edit elsewhere in the same paragraph survives rather than being replaced by this
// browser's whole copy of the text.
function mergeInto(text: Y.Text, next: string) {
    const previous = text.toString()
    if (previous === next) return

    let head = 0
    while (head < previous.length && head < next.length && previous[head] === next[head]) head += 1

    let tail = 0
    while (
        tail < previous.length - head &&
        tail < next.length - head &&
        previous[previous.length - 1 - tail] === next[next.length - 1 - tail]
    ) {
        tail += 1
    }

    text.doc?.transact(() => {
        const removed = previous.length - head - tail
        if (removed > 0) text.delete(head, removed)
        const inserted = next.slice(head, next.length - tail)
        if (inserted) text.insert(head, inserted)
    })
}
