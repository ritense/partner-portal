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
import type {FormPresentUser} from '@/pages/case-detail/useCollaborativeForm'

interface FieldPresenceProps {
    people: FormPresentUser[]
}

/**
 * The form's answer to the editor's caret labels, which a set of separate inputs has nowhere to
 * draw. The local user is in the list on purpose: seeing your own marker is what makes the colours
 * legible when somebody else's appears beside it.
 */
export function FieldPresence({people}: FieldPresenceProps) {
    const {t} = useTranslation()

    if (people.length === 0) return null

    return (
        <ul className="field-presence">
            {people.map((person) => (
                <li
                    key={person.username}
                    className="field-presence__person"
                    style={{backgroundColor: person.colour}}
                    title={t('caseDetail.risicoduiding.editing', {naam: person.name})}
                >
                    <span aria-hidden="true">{initials(person.name)}</span>
                    <span className="cds--visually-hidden">
                        {t('caseDetail.risicoduiding.editing', {naam: person.name})}
                    </span>
                </li>
            ))}
        </ul>
    )
}

function initials(name: string): string {
    const words = name.trim().split(/\s+/).filter(Boolean)
    if (words.length === 0) return '?'
    const first = words[0][0]
    const last = words.length > 1 ? words[words.length - 1][0] : ''
    return `${first}${last}`.toUpperCase()
}
