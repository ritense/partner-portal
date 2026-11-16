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
import type {CarbonTagType} from '@/pages/dossiers/statusTag'

/**
 * `Bewerkbaar` / `Alleen lezen` as a Carbon `Tag` type, colocated beside the table that uses it
 * the way `statusTag.ts` already is for the case status. Blue is the interactive colour in this
 * palette, which is the right signal: an editable row is one you can open.
 */
export function documentTagType(editable: boolean): CarbonTagType {
    return editable ? 'blue' : 'gray'
}
