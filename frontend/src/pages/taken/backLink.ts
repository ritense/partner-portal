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

/** What a page that opened a task hands it as router state. */
export interface TaskOrigin {
    /** The URL to return to, query included: a filtered list, or a case on its Taken tab. */
    from?: string
    /** That page's own router state, restored on the way back (the case page keeps its
     *  Dossiers filters there). */
    fromState?: unknown
}

export interface BackLink {
    to: string
    labelKey: 'taken.detail.back' | 'taken.detail.backToCase'
    state: unknown
}

/** Where "Terug naar …" on a task goes, and what it says: back to the case it came from, or the
 *  task list (also for a deep link with no origin). */
export function backLink(state: unknown): BackLink {
    const origin = (state ?? {}) as TaskOrigin
    const to = origin.from ?? '/taken'
    return {
        to,
        labelKey: to.startsWith('/dossiers/') ? 'taken.detail.backToCase' : 'taken.detail.back',
        state: origin.fromState,
    }
}
