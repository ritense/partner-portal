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

/** The subset of Carbon `Tag` `type` values this map ever produces. */
export type CarbonTagType =
    | 'warm-gray'
    | 'red'
    | 'magenta'
    | 'purple'
    | 'blue'
    | 'cyan'
    | 'teal'
    | 'green'
    | 'gray'
    | 'cool-gray'
    | 'high-contrast'
    | 'outline'

/**
 * One map from Valtimo's `InternalCaseStatusColor` enum to a Carbon `Tag` `type`. Unknown
 * values fall back to `gray` rather than throwing, because the status vocabulary is
 * runtime-configurable in Valtimo by design — a status added there must never break here.
 */
const CARBON_TAG_TYPE: Record<string, CarbonTagType> = {
    WARMGRAY: 'warm-gray',
    RED: 'red',
    MAGENTA: 'magenta',
    PURPLE: 'purple',
    BLUE: 'blue',
    CYAN: 'cyan',
    TEAL: 'teal',
    GREEN: 'green',
    GRAY: 'gray',
    COOLGRAY: 'cool-gray',
    HIGHCONTRAST: 'high-contrast',
    OUTLINE: 'outline',
}

export const carbonTagType = (color?: string | null): CarbonTagType => CARBON_TAG_TYPE[color ?? ''] ?? 'gray'
