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

/**
 * Eight colours dark enough to carry white text, because they are used twice over: as the circle
 * behind someone's initials and as the background of the name label on their caret.
 *
 * Six-digit hex is not a style choice. Tiptap's caret extension validates the colour against
 * `/^#[0-9a-fA-F]{6}$/` and silently substitutes `transparent` for anything else, and its
 * selection highlight appends a two-digit alpha (`#1d3a6370`) — so a three-digit shorthand or a
 * named colour would produce an invisible caret and no error anywhere.
 */
const PALETTE = [
    '#1d3a63', // the portal's own navy, so the first person in a document looks like the product
    '#0f62fe',
    '#007d79',
    '#198038',
    '#8a3ffc',
    '#9f1853',
    '#a2191f',
    '#8e6a00',
] as const

/**
 * The same person is the same colour in every browser, every session, forever — which is the only
 * property that matters here, because two partners are comparing what they see on two screens.
 *
 * Derived rather than assigned: a server-assigned colour would need a registry, a release and a
 * collision rule, and awareness state is ephemeral by protocol anyway. The cost of a hash is that
 * two people in one document can collide; with eight colours and a demo that never has more than
 * four partners on a case, the name label beside the caret is the tie-breaker.
 */
export function presenceColour(username: string): string {
    let hash = 0
    for (let index = 0; index < username.length; index += 1) {
        // The classic 31-multiplier string hash, kept in 32-bit range by `| 0` so the result does
        // not drift once a username is long enough to leave Number's exact-integer range.
        hash = (hash * 31 + username.charCodeAt(index)) | 0
    }
    return PALETTE[Math.abs(hash) % PALETTE.length]
}
