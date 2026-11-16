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
import {useEffect, useState} from 'react'
import {claimDocumentSeed, openDocumentSession} from '@/api/generated'
import type {DocumentSessionDto} from '@/api/generated/models/documentSessionDto'
import {errorStatus} from '@/api/mutator'

export interface DocumentSessionResult {
    data: DocumentSessionDto | undefined
    isLoading: boolean
    error: unknown
}

/**
 * The document id the socket is keyed on, fetched once when the editor page opens.
 *
 * Deliberately not a React Query hook, unlike every other read in this app. Opening a session is
 * a POST that creates a row the first time, and it has to run exactly once per mount: a query
 * that refetched on window focus would be harmless here (get-or-create is idempotent) but would
 * also re-render the editor's `documentId` and tear down a live Y.Doc for no reason.
 */
export function useDocumentSession(caseId: string, resourceId: string): DocumentSessionResult {
    const key = `${caseId}/${resourceId}`
    const [state, setState] = useState<DocumentSessionResult & {key: string}>({
        key,
        data: undefined,
        isLoading: true,
        error: undefined,
    })

    useEffect(() => {
        let cancelled = false

        openDocumentSession(caseId, resourceId)
            .then((response) => {
                if (cancelled) return
                if (response.status === 200) {
                    setState({key, data: response.data, isLoading: false, error: undefined})
                } else {
                    setState({
                        key,
                        data: undefined,
                        isLoading: false,
                        error: Object.assign(new Error(response.data.message), {
                            status: response.status,
                        }),
                    })
                }
            })
            .catch((error: unknown) => {
                if (!cancelled) setState({key, data: undefined, isLoading: false, error})
            })

        return () => {
            cancelled = true
        }
    }, [caseId, resourceId, key])

    // State carries the request it answers. On the render where the file changed but the new
    // request has not come back, the previous document's id is not this document's answer — and
    // handing it to the editor would open a socket on the wrong room.
    return state.key === key ? state : {data: undefined, isLoading: true, error: undefined}
}

/**
 * Tries to win the right to import the Valtimo file into an empty document.
 *
 * `true` means this browser should convert and type it in; `false` means somebody else is doing
 * it and their import will arrive over the socket like any other edit. The second case is a 409
 * from the server, which is not an error to report — it is the expected answer for everyone but
 * the first — but it absolutely must not be mistaken for a win. A loser that imported anyway
 * would leave the document holding its own contents twice, and a CRDT merges rather than
 * overwrites, so there would be no undoing it.
 */
export async function claimDocumentImport(documentId: string): Promise<boolean> {
    try {
        const response = await claimDocumentSeed(documentId)
        return response.status === 200
    } catch (error: unknown) {
        if (errorStatus(error) === 409) return false
        throw error
    }
}
