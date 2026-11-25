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
import moment from 'moment'

export interface MetrolineItem {
    title: string
    label?: string
    completed?: string | null
}

export type MetrolineMode = 'INTERNAL_CASE_STATUS' | 'ZAAKSTATUS'
export type MetrolineOrientation = 'HORIZONTAL' | 'VERTICAL'
export type MetrolineStepState = 'current' | 'complete' | 'incomplete'

export interface MetrolineStep {
    title: string
    label?: string
    date?: string
    state: MetrolineStepState
}

const MODES: readonly string[] = ['INTERNAL_CASE_STATUS', 'ZAAKSTATUS']
const ORIENTATIONS: readonly string[] = ['HORIZONTAL', 'VERTICAL']

export function asMetrolineConfig(
    properties: unknown,
): {mode: MetrolineMode; orientation: MetrolineOrientation} | null {
    if (!properties || typeof properties !== 'object') return null
    const {mode, orientation} = properties as Record<string, unknown>
    if (typeof mode !== 'string' || !MODES.includes(mode)) return null
    if (typeof orientation !== 'string' || !ORIENTATIONS.includes(orientation)) return null
    return {mode: mode as MetrolineMode, orientation: orientation as MetrolineOrientation}
}

export function asMetrolineItems(data: unknown): MetrolineItem[] | null {
    if (!Array.isArray(data)) return null
    const valid = data.every((item) => {
        if (!item || typeof item !== 'object') return false
        const {title, label, completed} = item as Record<string, unknown>
        return (
            typeof title === 'string' &&
            (label === undefined || label === null || typeof label === 'string') &&
            (completed === undefined || completed === null || typeof completed === 'string')
        )
    })
    return valid ? (data as MetrolineItem[]) : null
}

/**
 * Valtimo's step states: the internal case status lists its history, so the last one is current and the
 * rest complete; a zaak's statuses are complete when dated and the first undated one is current.
 */
export function metrolineSteps(items: MetrolineItem[], mode: MetrolineMode): MetrolineStep[] {
    const current =
        mode === 'INTERNAL_CASE_STATUS'
            ? items.length - 1
            : items.findIndex((item) => !item.completed)
    const isComplete = (item: MetrolineItem, index: number) =>
        mode === 'INTERNAL_CASE_STATUS' ? index < current : Boolean(item.completed)
    return items.map((item, index) => ({
        title: item.title,
        label: item.label || undefined,
        date: completedDate(item.completed),
        state: stepState(index === current, isComplete(item, index)),
    }))
}

function stepState(current: boolean, complete: boolean): MetrolineStepState {
    if (current) return 'current'
    return complete ? 'complete' : 'incomplete'
}

function completedDate(completed: string | null | undefined): string | undefined {
    if (!completed) return undefined
    const date = moment(completed)
    return date.isValid() ? date.format('DD-MM-YYYY HH:mm') : undefined
}
