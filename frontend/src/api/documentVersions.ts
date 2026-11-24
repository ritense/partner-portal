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
import {useListDocumentVersions} from '@/api/generated'
import type {DocumentVersionDto} from '@/api/generated/models/documentVersionDto'
import {customFetch} from '@/api/mutator'

export interface DocumentVersionsResult {
    versions: DocumentVersionDto[]
    isLoading: boolean
    error: unknown
}

/** The versions of one live document, oldest first. */
export function useDocumentVersions(documentId: string | undefined): DocumentVersionsResult {
    const query = useListDocumentVersions(documentId ?? '')

    return useMemo(
        () => ({
            versions: query.data?.status === 200 ? query.data.data.versions : [],
            isLoading: query.isLoading,
            error: query.error,
        }),
        [query.data, query.isLoading, query.error],
    )
}

/**
 * `Versie vastleggen`, by hand like the upload: the snapshot is a file, so the request is
 * multipart and the contract cannot express it. The browser sends the bytes because the server
 * cannot produce them — the relay stores Yjs updates it never parses, so the document exists as
 * something readable only here, and only here can it be written back out to its own file type.
 *
 * A `Blob` rather than a `File`, so the browser names the part `blob` — enough of a filename for
 * Spring to bind it as a file part at all, and no more, because the snapshot is named after the
 * live file, which the backend re-reads from Valtimo rather than taking from this request.
 */
export async function commitVersion(documentId: string, file: Blob): Promise<DocumentVersionDto> {
    const body = new FormData()
    body.append('file', file)

    const {data} = await customFetch<{data: DocumentVersionDto}>(
        `/api/v1/documents/${documentId}/versions`,
        {method: 'POST', body},
    )
    return data
}
