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
import {useGetCaseDocuments} from '@/api/generated'
import type {CaseDocumentDto} from '@/api/generated/models/caseDocumentDto'
import type {CaseDocumentListDto} from '@/api/generated/models/caseDocumentListDto'
import {customFetch} from '@/api/mutator'

/**
 * The upload ceiling, mirroring `spring.servlet.multipart.max-file-size` in the backend's
 * `application.yml`, which in turn mirrors Valtimo's. Checked here so a 25 MB mistake is a
 * sentence in the modal rather than a round trip that ends in a 413.
 */
export const MAX_UPLOAD_BYTES = 25 * 1024 * 1024

export interface CaseDocumentsResult {
    data: CaseDocumentListDto | undefined
    isLoading: boolean
    error: unknown
}

export function useCaseDocuments(caseId: string): CaseDocumentsResult {
    const query = useGetCaseDocuments(caseId)

    return useMemo(
        () => ({
            data: query.data?.status === 200 ? query.data.data : undefined,
            isLoading: query.isLoading,
            error: query.error,
        }),
        [query.data, query.isLoading, query.error],
    )
}

/**
 * The download, by hand, because the contract cannot carry it: Wirespec hard-codes
 * `application/json` on every response arm, so there is no generated hook to wrap.
 *
 * It still goes through `customFetch`, which has had an `application/octet-stream` branch
 * waiting since the first slice — that branch returns a `Blob`, and it also brings the 401
 * redirect and the `ErrorResponseDto` unwrapping with it. A plain `<a download>` would skip all
 * three and show the user a JSON error document in a new tab on a refusal.
 *
 * [fetchDocumentBlob] is the same request without the save dialog: the editor uses it to pull a
 * `.docx` through mammoth the first time anyone opens it, which happens in the browser because
 * the server never parses document content.
 */
export async function fetchDocumentBlob(caseId: string, resourceId: string): Promise<Blob> {
    const {data} = await customFetch<{data: Blob}>(
        `/api/v1/cases/${caseId}/documents/${resourceId}/download`,
    )
    return data
}

export async function downloadDocument(
    caseId: string,
    resourceId: string,
    fileName: string,
): Promise<void> {
    const data = await fetchDocumentBlob(caseId, resourceId)

    const objectUrl = URL.createObjectURL(data)
    try {
        const link = document.createElement('a')
        link.href = objectUrl
        link.download = fileName
        document.body.appendChild(link)
        link.click()
        link.remove()
    } finally {
        URL.revokeObjectURL(objectUrl)
    }
}

/**
 * The upload, also by hand and for the same reason: multipart cannot be expressed in the
 * contract either.
 *
 * `FormData` deliberately gets no `Content-Type` — `customFetch` omits it so the browser can set
 * the multipart boundary — and the CSRF header it adds for every non-GET is what makes this the
 * first request in the app that could be refused for not carrying one.
 *
 * The answer is the new row as Valtimo now holds it, so the caller can refresh the list from the
 * server rather than guessing what it will say.
 */
export async function uploadDocument(caseId: string, file: File): Promise<CaseDocumentDto> {
    const body = new FormData()
    body.append('file', file)

    const {data} = await customFetch<{data: CaseDocumentDto}>(
        `/api/v1/cases/${caseId}/documents`,
        {method: 'POST', body},
    )
    return data
}
