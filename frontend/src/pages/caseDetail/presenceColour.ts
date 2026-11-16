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
 * Eight colours dark enough to carry white text, behind both the initials and the caret label.
 *
 * Six-digit hex is not a style choice: Tiptap's caret extension validates the colour against
 * `/^#[0-9a-fA-F]{6}$/` and silently substitutes `transparent` for anything else, so a
 * shorthand or named colour yields an invisible caret and no error anywhere.
 */
const PALETTE = [
    '#1d3a63', // the portal's own navy
    '#0f62fe',
    '#007d79',
    '#198038',
    '#8a3ffc',
    '#9f1853',
    '#a2191f',
    '#8e6a00',
] as const

/**
 * The same person is the same colour in every browser and session, so two partners comparing
 * screens agree. Hashed rather than assigned, so two people can collide; the name label beside
 * the caret is the tie-breaker.
 */
export function presenceColour(username: string): string {
    let hash = 0
    for (let index = 0; index < username.length; index += 1) {
        // `| 0` keeps the classic 31-multiplier hash in 32-bit range, so it cannot drift past
        // Number's exact-integer range on a long username.
        hash = (hash * 31 + username.charCodeAt(index)) | 0
    }
    return PALETTE[Math.abs(hash) % PALETTE.length]
}
