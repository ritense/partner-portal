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
 * Deliberately not a React Query hook: refetching on window focus is harmless to the server
 * (get-or-create is idempotent) but re-renders `documentId` and tears down a live Y.Doc.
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

    // State carries the request it answers: on the render where the file changed but the new
    // request has not landed, the previous id would open a socket on the wrong room.
    return state.key === key ? state : {data: undefined, isLoading: true, error: undefined}
}

/**
 * Tries to win the right to import the Valtimo file into an empty document. `false` (the
 * server's 409) is the expected answer for everyone but the winner, and must never be mistaken
 * for one: a CRDT merges rather than overwrites, so a second import duplicates the document
 * irreversibly.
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
