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
interface FormComponent {
    type?: string
    components?: FormComponent[]
    columns?: {components?: FormComponent[]}[]
    [key: string]: unknown
}

/**
 * The page carries its own Taak afronden / Annuleren, so the form's buttons go. A file field
 * lists names without a link: a staged file is not a case file yet, so it has no download.
 */
function withoutButtons(components: FormComponent[]): FormComponent[] {
    return components
        .filter((component) => component.type !== 'button')
        .map((component) => ({
            ...component,
            ...(component.type === 'file' && {uploadOnly: true}),
            ...(component.components && {components: withoutButtons(component.components)}),
            ...(component.columns && {
                columns: component.columns.map((column) => ({
                    ...column,
                    components: withoutButtons(column.components ?? []),
                })),
            }),
        }))
}

export interface FormDefinition {
    components: FormComponent[]
    [key: string]: unknown
}

/** Parses the definition, or null when it is not a FormIO form. */
export function parseTaskForm(definition: string): FormDefinition | null {
    try {
        const parsed = JSON.parse(definition) as FormComponent
        if (!Array.isArray(parsed.components)) return null
        return {...parsed, components: withoutButtons(parsed.components)}
    } catch {
        return null
    }
}
