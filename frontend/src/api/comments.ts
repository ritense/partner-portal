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
import {
    markDocumentCommentsRead,
    postDocumentComment,
    useListDocumentComments,
} from '@/api/generated'
import type {DocumentCommentDto} from '@/api/generated/models/documentCommentDto'

export interface CommentsResult {
    comments: DocumentCommentDto[]
    /** Messages by somebody else since this reader's marker — the badge on the collapsed panel. */
    unreadCount: number
    isLoading: boolean
    error: unknown
}

/**
 * One document's thread, oldest first. The same thin 200-unwrap every read in this app uses.
 *
 * `documentId` is empty until the session POST has answered and the generated hook is
 * `enabled: !!documentId`, so the query simply does not run until there is something to ask
 * about — the same arrangement the version list uses.
 *
 * There is no `refetchInterval` here. New comments arrive because the server nudges everyone in
 * the document over the editor's own socket and the panel invalidates this query; see
 * `useCollaborativeDoc`. Polling was the stated fallback and is four lines away if that ever
 * needs undoing.
 */
export function useComments(documentId: string | undefined): CommentsResult {
    const query = useListDocumentComments(documentId ?? '')

    return useMemo(
        () => ({
            comments: query.data?.status === 200 ? query.data.data.comments : [],
            unreadCount: query.data?.status === 200 ? query.data.data.unreadCount : 0,
            isLoading: query.isLoading,
            error: query.error,
        }),
        [query.data, query.isLoading, query.error],
    )
}

/** Writes a comment and returns it as the database recorded it — author, time and all. */
export async function postComment(documentId: string, body: string): Promise<DocumentCommentDto> {
    const response = await postDocumentComment(documentId, {body})
    if (response.status !== 201) {
        throw Object.assign(new Error(response.data.message), {status: response.status})
    }
    return response.data
}

/**
 * "I have seen everything in this thread." Fire-and-forget by design: an unread badge that fails
 * to clear is a cosmetic annoyance, and interrupting somebody reading a conversation with an
 * error about the act of reading it would be worse than leaving the number on screen.
 */
export async function markCommentsRead(documentId: string): Promise<void> {
    await markDocumentCommentsRead(documentId)
}
