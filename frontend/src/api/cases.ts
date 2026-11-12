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
import {useMemo} from 'react'
import {useGetCases} from '@/api/generated'
import type {CaseListDto} from '@/api/generated/models/caseListDto'

export interface CaseListFilters {
    soort?: string
    status?: string
    onlyOpenTasks?: boolean
    q?: string
}

export interface CaseListResult {
    data: CaseListDto | undefined
    isLoading: boolean
    error: unknown
}

/**
 * Wraps the generated `useGetCases` and unwraps the `{data, status}` envelope the mutator
 * returns. All filtering, sorting and option-list derivation happens server-side in the
 * BFF — this hook is a thin pass-through so the Dossiers table and the side nav's "Taken"
 * badge (which calls it with no filters) read the exact same shape.
 */
export function useCaseList(filters: CaseListFilters = {}): CaseListResult {
    const query = useGetCases(filters)

    return useMemo(
        () => ({
            data: query.data?.status === 200 ? query.data.data : undefined,
            isLoading: query.isLoading,
            error: query.error,
        }),
        [query.data, query.isLoading, query.error],
    )
}
