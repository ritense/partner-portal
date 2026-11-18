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
import type {TaskRowDto} from '@/api/generated/models/taskRowDto'
import type {CarbonTagType} from '@/pages/dossiers/statusTag'

export type TaskStatusKey = 'afgerond' | 'verlopen' | 'open'

/** One tag per row: done beats overdue, overdue beats open. */
export function taskStatus(row: TaskRowDto): {key: TaskStatusKey; tagType: CarbonTagType} {
    if (row.status === 'afgerond') return {key: 'afgerond', tagType: 'green'}
    if (row.verlopen) return {key: 'verlopen', tagType: 'red'}
    return {key: 'open', tagType: 'blue'}
}
