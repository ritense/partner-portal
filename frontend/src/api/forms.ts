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
import {useCallback, useMemo} from 'react'
import {useQueryClient} from '@tanstack/react-query'
import {
    getGetCaseFormQueryKey,
    markSectionReady,
    useGetCaseForm,
    withdrawSectionReady,
} from '@/api/generated'
import type {CaseFormDto} from '@/api/generated/models/caseFormDto'
import type {FormCompartmentDto} from '@/api/generated/models/formCompartmentDto'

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

/**
 * Refetches the form. Every compartment's socket carries the server's payload-less nudge, so a
 * section marked ready in one browser reaches the others without a reload and without the values
 * ever riding the socket.
 */
export function useRefreshCaseForm(caseId: string): () => void {
    const queryClient = useQueryClient()
    return useCallback(
        () => void queryClient.invalidateQueries({queryKey: getGetCaseFormQueryKey(caseId)}),
        [queryClient, caseId],
    )
}

/**
 * Declares a section done and hands over the values it is being declared over. They come from the
 * browser because the backend holds only opaque CRDT bytes — the same arrangement
 * `Versie vastleggen` has for documents.
 */
export async function markReady(
    caseId: string,
    sectionKey: string,
    waarden: string,
): Promise<FormCompartmentDto> {
    return unwrap(await markSectionReady(caseId, sectionKey, {waarden}))
}

export async function withdrawReady(
    caseId: string,
    sectionKey: string,
): Promise<FormCompartmentDto> {
    return unwrap(await withdrawSectionReady(caseId, sectionKey))
}

function unwrap(
    response: {status: 200; data: FormCompartmentDto} | {status: number; data: {message: string}},
): FormCompartmentDto {
    if (response.status !== 200) {
        throw Object.assign(new Error((response.data as {message: string}).message), {
            status: response.status,
        })
    }
    return response.data as FormCompartmentDto
}
