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
import {markRoomCommentsRead, postRoomComment, useListRoomComments} from '@/api/generated'
import type {RoomCommentDto} from '@/api/generated/models/roomCommentDto'

export interface CommentsResult {
    comments: RoomCommentDto[]
    /** Messages by somebody else since this reader's marker — the badge on the collapsed panel. */
    unreadCount: number
    isLoading: boolean
    error: unknown
}

/**
 * One room's thread, oldest first. Not polled: new comments arrive because the server nudges
 * everyone in the room over its own socket and the panel invalidates this query.
 */
export function useComments(roomId: string | undefined): CommentsResult {
    const query = useListRoomComments(roomId ?? '')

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
export async function postComment(roomId: string, body: string): Promise<RoomCommentDto> {
    const response = await postRoomComment(roomId, {body})
    if (response.status !== 201) {
        throw Object.assign(new Error(response.data.message), {status: response.status})
    }
    return response.data
}

/** Fire-and-forget: a badge that fails to clear is not worth interrupting a reader for. */
export async function markCommentsRead(roomId: string): Promise<void> {
    await markRoomCommentsRead(roomId)
}
