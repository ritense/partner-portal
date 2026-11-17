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
import {useGetCaseForm} from '@/api/generated'
import type {CaseFormDto} from '@/api/generated/models/caseFormDto'

export interface CaseFormResult {
    data: CaseFormDto | undefined
    isLoading: boolean
    /** A case the partner may not see is indistinguishable from a missing one: both answer 404. */
    notFound: boolean
    error: unknown
}

/**
 * React Query, unlike `useDocumentSession`: a refetch is harmless here because nothing on this
 * response is a dependency of a live `Y.Doc` except `roomId`, which is get-or-create and so stable.
 */
export function useCaseForm(caseId: string): CaseFormResult {
    const query = useGetCaseForm(caseId, {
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
