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
import {commitDocumentVersion, useListDocumentVersions} from '@/api/generated'
import type {DocumentVersionDto} from '@/api/generated/models/documentVersionDto'

export interface DocumentVersionsResult {
    versions: DocumentVersionDto[]
    isLoading: boolean
    error: unknown
}

/**
 * The versions of one live document, oldest first — the dropdown in the editor's header.
 *
 * The same thin unwrap every read in this app uses. `documentId` is empty until the session POST
 * has answered, and the generated hook is `enabled: !!documentId`, so the query simply does not
 * run until there is something to ask about.
 */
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
 * `Versie vastleggen`: the browser serializes, the server registers.
 *
 * This is the one request in the app that carries document content, and it carries it because
 * the server cannot produce it — the relay stores Yjs updates it never parses, so the only place
 * the document exists as text is here. What comes back is the version as the portal recorded it,
 * including the resource id of the snapshot Valtimo now holds.
 */
export async function commitVersion(documentId: string, html: string): Promise<DocumentVersionDto> {
    const response = await commitDocumentVersion(documentId, {html})
    if (response.status !== 201) {
        throw Object.assign(new Error(response.data.message), {status: response.status})
    }
    return response.data
}
