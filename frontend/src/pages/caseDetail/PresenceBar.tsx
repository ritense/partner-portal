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
import type {PresentUser} from '@/pages/caseDetail/useCollaborativeDoc'

interface PresenceBarProps {
    people: PresentUser[]
}

/**
 * Who is in this document right now.
 *
 * Hand-rolled rather than Carbon's, because Carbon core has no avatar at all: `UserAvatar` lives
 * in `@carbon/ibm-products`, whose line compatible with the pinned `@carbon/react` is some
 * versions behind its latest, and whose colour assignment is manual anyway. That is the same call
 * `AppHeader` and `AppSideNav` already make in their own comments — a circle with two letters in
 * it is not worth a dependency with an untested resolution.
 *
 * The list is live and may be empty for a moment on connect, so it renders nothing rather than
 * "0 mensen aan het werk", which would be a sentence that is never true: whoever is reading it is
 * in the document.
 */
export function PresenceBar({people}: PresenceBarProps) {
    const {t} = useTranslation()

    if (people.length === 0) return null

    return (
        <div className="presence-bar">
            <ul className="presence-bar__people">
                {people.map((person) => (
                    <li
                        key={person.username}
                        className="presence-bar__person"
                        style={{backgroundColor: person.colour}}
                        // The circle is two letters; the name is the content, and it belongs to
                        // both the pointer (title) and the screen reader (the hidden span).
                        title={person.name}
                    >
                        <span aria-hidden="true">{initials(person.name)}</span>
                        <span className="cds--visually-hidden">{person.name}</span>
                    </li>
                ))}
            </ul>
            <span className="presence-bar__count" role="status">
                {t('caseDetail.editor.presence', {count: people.length})}
            </span>
        </div>
    )
}

/**
 * First letters of the first and last word, upper-cased — "Jan Jansen" becomes "JJ", a one-word
 * name becomes one letter. Deliberately not clever about tussenvoegsels: "Marieke de Vries" reads
 * "MV", which is what a Dutch reader expects from initials on a circle.
 */
function initials(name: string): string {
    const words = name.trim().split(/\s+/).filter(Boolean)
    if (words.length === 0) return '?'
    const first = words[0][0]
    const last = words.length > 1 ? words[words.length - 1][0] : ''
    return `${first}${last}`.toUpperCase()
}
