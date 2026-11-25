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
// Valtimo's light-theme accent per widget color; WHITE has none.
const ACCENTS: Record<string, string> = {
    HIGHCONTRAST: '#393939',
    BLUE: '#468CBE',
    PERIWINKLE: '#4A42BE',
    PURPLE: '#B965BC',
    TURQOISE: '#359C85',
    GREEN: '#3F9C40',
    BROWN: '#A07837',
    RED: '#D34F51',
    ORANGE: '#CC6300',
    YELLOW: '#FAD165',
}

export function widgetAccent(color: string | undefined): string | undefined {
    return color ? ACCENTS[color] : undefined
}

/**
 * Valtimo's highlight display value: a list shows its length, a primitive as is, anything else as no value
 * (`null`). `undefined` when the data is not an object at all, so the payload is unreadable.
 */
export function highlightValue(
    data: unknown,
    yesNo: (value: boolean) => string,
): string | null | undefined {
    if (!data || typeof data !== 'object' || Array.isArray(data)) return undefined
    const value = (data as Record<string, unknown>).value
    if (Array.isArray(value)) return String(value.length)
    if (typeof value === 'boolean') return yesNo(value)
    if (typeof value === 'string' || typeof value === 'number') return String(value)
    return null
}
