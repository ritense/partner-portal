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
import {useGetCase} from '@/api/generated'
import type {CaseDetailDto} from '@/api/generated/models/caseDetailDto'

export interface CaseDetailResult {
    data: CaseDetailDto | undefined
    isLoading: boolean
    error: unknown
}

/**
 * One case, in the same two-line unwrap of the Orval `{data, status}` envelope every hook in
 * this app uses. Unlike the list, this one's `error` has a consumer: a case the user does not
 * participate in is a 403, and the page renders an <ErrorState> for it.
 */
export function useCaseDetail(caseId: string): CaseDetailResult {
    const query = useGetCase(caseId)

    return useMemo(
        () => ({
            data: query.data?.status === 200 ? query.data.data : undefined,
            isLoading: query.isLoading,
            error: query.error,
        }),
        [query.data, query.isLoading, query.error],
    )
}
