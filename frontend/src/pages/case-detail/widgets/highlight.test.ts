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
import {highlightValue, widgetAccent} from './highlight'

const yesNo = (value: boolean) => (value ? 'Ja' : 'Nee')

describe('highlightValue', () => {
    it.each([
        ['text', {value: 'Velatrimab'}, 'Velatrimab'],
        ['number', {value: 12.5}, '12.5'],
        ['zero', {value: 0}, '0'],
        ['array-count already counted', {value: 3}, '3'],
        ['raw array as its length', {value: ['a', 'b']}, '2'],
        ['true', {value: true}, 'Ja'],
        ['false', {value: false}, 'Nee'],
        ['null', {value: null}, null],
        ['missing', {}, null],
        ['object', {value: {a: 1}}, null],
    ])('%s', (_, data, expected) => {
        expect(highlightValue(data, yesNo)).toBe(expected)
    })

    it.each([null, 'text', 4, [{value: 1}]])('marks %j as unreadable', (data) => {
        expect(highlightValue(data, yesNo)).toBeUndefined()
    })
})

describe('widgetAccent', () => {
    it('maps a known color to its accent', () => {
        expect(widgetAccent('GREEN')).toBe('#3F9C40')
    })

    it.each(['WHITE', 'PINK', undefined])('has no accent for %s', (color) => {
        expect(widgetAccent(color)).toBeUndefined()
    })
})
