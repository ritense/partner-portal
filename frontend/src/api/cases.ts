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
import {useGetCase, useGetCaseWidgetTab, useGetCases} from '@/api/generated'
import type {CaseDetailDto} from '@/api/generated/models/caseDetailDto'
import type {CaseListDto} from '@/api/generated/models/caseListDto'
import type {CaseWidgetTabDto} from '@/api/generated/models/caseWidgetTabDto'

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

export interface CaseDetailResult {
    data: CaseDetailDto | undefined
    isLoading: boolean
    /** A case the partner may not see is indistinguishable from a missing one: both answer 404. */
    notFound: boolean
    error: unknown
}

/**
 * Wraps the generated `useGetCase` and unwraps the `{data, status}` envelope. A 404 is the
 * backend's neutral answer for a case the partner cannot see or that does not exist, so it is
 * surfaced as `notFound` and never retried — the answer is definitive. Other failures keep the
 * query client's default single retry.
 */
export function useCaseDetail(id: string): CaseDetailResult {
    const query = useGetCase(id, {
        query: {
            retry: (failureCount, error) =>
                (error as unknown as {status?: number} | null)?.status !== 404 && failureCount < 1,
        },
    })

    return useMemo(() => {
        const status = (query.error as unknown as {status?: number} | null)?.status
        return {
            data: query.data?.status === 200 ? query.data.data : undefined,
            isLoading: query.isLoading,
            notFound: status === 404,
            error: query.error,
        }
    }, [query.data, query.isLoading, query.error])
}

export interface CaseWidgetTabResult {
    data: CaseWidgetTabDto | undefined
    isLoading: boolean
    notFound: boolean
    error: unknown
}

/**
 * Wraps the generated `useGetCaseWidgetTab` like `useCaseDetail`: a 404 is the neutral answer for a
 * tab the partner may not see, surfaced as `notFound` and not retried. `enabled` keeps inactive
 * tabs from fetching.
 */
export function useCaseWidgetTab(id: string, tabKey: string, enabled: boolean): CaseWidgetTabResult {
    const query = useGetCaseWidgetTab(id, tabKey, {
        query: {
            enabled,
            retry: (failureCount, error) =>
                (error as unknown as {status?: number} | null)?.status !== 404 && failureCount < 1,
        },
    })

    return useMemo(() => {
        const status = (query.error as unknown as {status?: number} | null)?.status
        return {
            data: query.data?.status === 200 ? query.data.data : undefined,
            isLoading: query.isLoading,
            notFound: status === 404,
            error: query.error,
        }
    }, [query.data, query.isLoading, query.error])
}
