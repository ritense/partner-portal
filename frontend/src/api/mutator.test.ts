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
import {afterEach, describe, expect, it, vi} from 'vitest'

/** A window whose `location.href` records every assignment instead of navigating. */
function windowRecording(navigations: string[]) {
    return {
        location: {
            set href(value: string) {
                navigations.push(value)
            },
            get href() {
                return navigations[navigations.length - 1] ?? ''
            },
        },
    }
}

afterEach(() => {
    vi.unstubAllGlobals()
    vi.resetModules()
})

describe('reauthenticate', () => {
    // A cold load answers three queries at once — the masthead's user, the side nav's badge and
    // the list — so a missing session is three 401s. Three navigations were three authorization
    // requests, and the browser came back from Keycloak with a state the last of them had replaced.
    it('navigates once, however many callers ask', async () => {
        const navigations: string[] = []
        vi.stubGlobal('window', windowRecording(navigations))

        const {reauthenticate} = await import('./mutator')
        reauthenticate()
        reauthenticate()
        reauthenticate()

        expect(navigations).toEqual(['/oauth2/authorization/keycloak'])
    })

    it('starts the flow again on the next page load', async () => {
        const first: string[] = []
        vi.stubGlobal('window', windowRecording(first))
        const {reauthenticate} = await import('./mutator')
        reauthenticate()

        // A fresh module is a fresh page: the guard is per document, not for the session's life.
        vi.resetModules()
        const second: string[] = []
        vi.stubGlobal('window', windowRecording(second))
        const reloaded = await import('./mutator')
        reloaded.reauthenticate()

        expect(first).toEqual(['/oauth2/authorization/keycloak'])
        expect(second).toEqual(['/oauth2/authorization/keycloak'])
    })
})
