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
import {parseTaskForm} from './taskFormDefinition'

const types = (components: {type?: string}[]) => components.map((component) => component.type)

describe('parseTaskForm', () => {
    it.each(['null', '{}', '{"components": {}}', 'not json', '[]'])('rejects %s', (definition) => {
        expect(parseTaskForm(definition)).toBeNull()
    })

    it('keeps the resolved key Valtimo adds to a prefilled widget form', () => {
        const form = parseTaskForm(
            JSON.stringify({resolved: {naam: 'x'}, components: [{type: 'textfield', key: 'naam'}]}),
        )
        expect(form?.components).toEqual([{type: 'textfield', key: 'naam'}])
    })

    it('removes buttons at every level', () => {
        const form = parseTaskForm(
            JSON.stringify({
                components: [
                    {type: 'textfield'},
                    {type: 'button'},
                    {type: 'panel', components: [{type: 'button'}, {type: 'number'}]},
                    {type: 'columns', columns: [{components: [{type: 'button'}, {type: 'email'}]}]},
                ],
            }),
        )!
        const [textfield, panel, columns] = form.components as {
            type: string
            components?: {type: string}[]
            columns?: {components: {type: string}[]}[]
        }[]
        expect(types(form.components as {type: string}[])).toEqual([
            'textfield',
            'panel',
            'columns',
        ])
        expect(textfield.type).toBe('textfield')
        expect(types(panel.components!)).toEqual(['number'])
        expect(types(columns.columns![0].components)).toEqual(['email'])
    })

    it('shows file fields without a download link', () => {
        const form = parseTaskForm(JSON.stringify({components: [{type: 'file', key: 'bijlage'}]}))
        expect(form?.components).toEqual([{type: 'file', key: 'bijlage', uploadOnly: true}])
    })
})
