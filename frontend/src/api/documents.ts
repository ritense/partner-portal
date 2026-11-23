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

/** Mirrors `spring.servlet.multipart.max-file-size`, so an oversized file fails in the modal. */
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
 * The download, by hand: Wirespec hard-codes `application/json` on every response arm, so there
 * is no generated hook to wrap. Still routed through `customFetch` for its octet-stream branch,
 * the 401 redirect and the error unwrapping — a plain `<a download>` would skip all three and
 * show a JSON error document in a new tab on a refusal.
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
 * Any file on the case as a PDF in a new tab (Gotenberg, see DocumentPreviewController). The tab
 * is opened before the fetch, while the click still counts as a user gesture, so a popup blocker
 * lets it through; on a refusal it is closed again and the caller shows the error.
 */
export async function previewDocument(caseId: string, resourceId: string): Promise<void> {
    const tab = window.open('', '_blank')
    try {
        const {data} = await customFetch<{data: Blob}>(
            `/api/v1/cases/${caseId}/documents/${resourceId}/preview`,
        )
        const objectUrl = URL.createObjectURL(data)
        if (tab) {
            tab.location.href = objectUrl
        } else {
            window.location.href = objectUrl
        }
    } catch (err) {
        tab?.close()
        throw err
    }
}

/**
 * The upload, by hand too: multipart cannot be expressed in the contract. `customFetch`
 * deliberately sets no `Content-Type` for `FormData` — the browser must supply the multipart
 * boundary itself, and naming the type here would omit it.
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
