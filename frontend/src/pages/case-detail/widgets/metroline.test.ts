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
import {describe, expect, it} from 'vitest'
import {asMetrolineConfig, asMetrolineItems, metrolineSteps} from './metroline'

const states = (steps: {state: string}[]) => steps.map((step) => step.state)

describe('metrolineSteps', () => {
    it('makes the only internal status current', () => {
        expect(states(metrolineSteps([{title: 'Intake'}], 'INTERNAL_CASE_STATUS'))).toEqual([
            'current',
        ])
    })

    it('makes the last internal status current and earlier ones complete', () => {
        const items = [{title: 'Intake'}, {title: 'Beoordeling'}, {title: 'Afgerond'}]
        expect(states(metrolineSteps(items, 'INTERNAL_CASE_STATUS'))).toEqual([
            'complete',
            'complete',
            'current',
        ])
    })

    it('makes the first undated zaak status current', () => {
        const items = [
            {title: 'Ontvangen', completed: '2026-11-20T09:00:00'},
            {title: 'In behandeling', completed: null},
            {title: 'Besluit', completed: '2026-11-22T09:00:00'},
            {title: 'Afgerond'},
        ]
        expect(states(metrolineSteps(items, 'ZAAKSTATUS'))).toEqual([
            'complete',
            'current',
            'complete',
            'incomplete',
        ])
    })

    it('has no current zaak status once all are completed', () => {
        const items = [
            {title: 'Ontvangen', completed: '2026-11-20T09:00:00'},
            {title: 'Afgerond', completed: '2026-11-21T09:00:00'},
        ]
        expect(states(metrolineSteps(items, 'ZAAKSTATUS'))).toEqual(['complete', 'complete'])
    })

    it('shows the completion moment and passes the label on', () => {
        const [step] = metrolineSteps(
            [{title: 'Intake', label: 'Toelichting', completed: '2026-11-20T09:05:30.123'}],
            'ZAAKSTATUS',
        )
        expect(step).toEqual({
            title: 'Intake',
            label: 'Toelichting',
            date: '20-11-2026 09:05',
            state: 'complete',
        })
    })

    it('has no steps for no items', () => {
        expect(metrolineSteps([], 'INTERNAL_CASE_STATUS')).toEqual([])
    })
})

describe('asMetrolineItems', () => {
    it('accepts items with a title', () => {
        const items = [{title: 'Intake', label: null, completed: null}]
        expect(asMetrolineItems(items)).toBe(items)
    })

    it.each([
        null,
        {title: 'Intake'},
        [{label: 'x'}],
        [{title: 1}],
        [{title: 'x', completed: 5}],
        ['x'],
    ])('rejects %j', (data) => {
        expect(asMetrolineItems(data)).toBeNull()
    })
})

describe('asMetrolineConfig', () => {
    it('accepts known values', () => {
        expect(asMetrolineConfig({mode: 'ZAAKSTATUS', orientation: 'VERTICAL'})).toEqual({
            mode: 'ZAAKSTATUS',
            orientation: 'VERTICAL',
        })
    })

    it.each([
        null,
        {},
        {mode: 'OTHER', orientation: 'HORIZONTAL'},
        {mode: 'ZAAKSTATUS', orientation: 'DIAGONAL'},
    ])('rejects %j', (properties) => {
        expect(asMetrolineConfig(properties)).toBeNull()
    })
})
