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
    finaliseForm,
    getGetCaseFormQueryKey,
    markSectionReady,
    useGetCaseForm,
    withdrawSectionReady,
} from '@/api/generated'
import type {CaseFormDto} from '@/api/generated/models/caseFormDto'
import type {CompartmentStateDto} from '@/api/generated/models/compartmentStateDto'
import type {FormCompartmentDto} from '@/api/generated/models/formCompartmentDto'
import {customFetch} from '@/api/mutator'

/**
 * One file on a `bestanden` field. Hand-written, like the call that returns it: multipart cannot
 * be expressed in the contract, so there is no generated model to import.
 *
 * This is also the shape that lives in the room's shared value and travels to `gereedmelden` and
 * `vaststellen` — the backend composes Valtimo's nested file shape out of it at the moment of
 * writing, and re-reads `naam` and `grootte` from the registry while it does.
 */
export interface FormFile {
    resourceId: string
    naam: string
    grootte: number
    type: string
}

export interface CaseFormResult {
    data: CaseFormDto | undefined
    isLoading: boolean
    /** A case the partner may not see is indistinguishable from a missing one: both answer 404. */
    notFound: boolean
    error: unknown
}

/** A refetch is harmless: the only live-`Y.Doc` dependency here is `roomId`, which never changes. */
export function useCaseForm(caseId: string, formKey: string): CaseFormResult {
    const query = useGetCaseForm(caseId, formKey, {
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

export function useRefreshCaseForm(caseId: string, formKey: string): () => void {
    const queryClient = useQueryClient()
    return useCallback(
        () => void queryClient.invalidateQueries({queryKey: getGetCaseFormQueryKey(caseId, formKey)}),
        [queryClient, caseId, formKey],
    )
}

/** The values travel with the call because the backend holds only opaque CRDT bytes. */
export async function markReady(
    caseId: string,
    formKey: string,
    sectionKey: string,
    waarden: string,
    baseline: string,
): Promise<FormCompartmentDto> {
    return unwrap(await markSectionReady(caseId, formKey, sectionKey, {waarden, baseline}))
}

export async function withdrawReady(
    caseId: string,
    formKey: string,
    sectionKey: string,
): Promise<FormCompartmentDto> {
    return unwrap(await withdrawSectionReady(caseId, formKey, sectionKey))
}

/**
 * The upload, by hand: multipart cannot be expressed in the contract, as for the Documenten tab.
 * The file is on the case the moment this returns — stored, registered and attached — and the
 * caller's job is to put the answer into the shared value, which is what shows it to everyone
 * else in the section.
 */
export async function uploadFormFile(
    caseId: string,
    formKey: string,
    sectionKey: string,
    veldKey: string,
    file: File,
): Promise<FormFile> {
    const body = new FormData()
    body.append('file', file)

    const {data} = await customFetch<{data: FormFile}>(
        `/api/v1/cases/${encodeURIComponent(caseId)}/forms/${encodeURIComponent(formKey)}` +
            `/sections/${encodeURIComponent(sectionKey)}/fields/${encodeURIComponent(veldKey)}/files`,
        {method: 'POST', body},
    )
    return data
}

export async function finaliseCaseForm(
    caseId: string,
    formKey: string,
    compartments: CompartmentStateDto[],
): Promise<CaseFormDto> {
    return unwrap(await finaliseForm(caseId, formKey, {compartments}))
}

function unwrap<T>(
    response: {status: 200; data: T} | {status: number; data: {message: string}},
): T {
    if (response.status !== 200) {
        throw Object.assign(new Error((response.data as {message: string}).message), {
            status: response.status,
        })
    }
    return response.data as T
}
