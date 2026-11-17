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
import {useCallback, useEffect, useMemo, useRef, useState} from 'react'
import * as Y from 'yjs'
import {Awareness} from 'y-protocols/awareness'
import {WebsocketProvider} from 'y-websocket'
import {reauthenticate} from '@/api/mutator'
import type {CollabStatus, CollabUser, PresentUser} from '@/pages/case-detail/useCollaborativeDoc'

export interface FormPresentUser extends PresentUser {
    field?: string
}

export interface CollaborativeForm {
    values: Y.Map<unknown> | undefined
    doc: Y.Doc | undefined
    status: CollabStatus
    synced: boolean
    peers: FormPresentUser[]
    focus: (field: string | undefined) => void
}

function relayUrl(): string {
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    return `${protocol}//${window.location.host}/ws/documents`
}

/**
 * `useCollaborativeDoc`'s shape with a `Y.Map` instead of a ProseMirror binding, including the two
 * rules that make that hook correct: the doc is created during render so the fields can bind to it
 * immediately, and it is never destroyed on unmount, because StrictMode's double mount would
 * otherwise come back with a cancelled awareness heartbeat. A compartment room goes down the same
 * `/ws/documents` path as a file — the relay keys on a room id and does not care which kind it is.
 *
 * [user] must be referentially stable: it is an effect dependency, and a fresh object each render
 * would re-announce the local user to the whole room each render.
 */
export function useCollaborativeForm(
    roomId: string | undefined,
    user: CollabUser | undefined,
    onNudge?: () => void,
): CollaborativeForm {
    const session = useMemo(() => {
        if (!roomId) return undefined
        const doc = new Y.Doc()
        return {doc, values: doc.getMap<unknown>('velden'), awareness: new Awareness(doc)}
    }, [roomId])

    const [connection, setConnection] = useState<{
        doc?: Y.Doc
        status: CollabStatus
        synced: boolean
    }>({status: 'connecting', synced: false})

    const [peers, setPeers] = useState<FormPresentUser[]>([])

    // Through a ref so the socket is not torn down and rebuilt whenever the caller re-renders.
    const nudged = useRef(onNudge)
    useEffect(() => {
        nudged.current = onNudge
    }, [onNudge])

    useEffect(() => {
        if (!roomId || !session) return
        const {doc, awareness} = session

        const provider = new WebsocketProvider(relayUrl(), roomId, doc, {
            // Handlers first, then connect: the provider emits its first `status` synchronously
            // from `connect()`, and a listener registered afterwards would miss it.
            connect: false,
            awareness,
            disableBc: true,
            shouldReconnect: (event) =>
                event.code !== POLICY_VIOLATION && event.code !== AUTHORIZATION_EXPIRED,
        })

        // The server's payload-less nudge, on this compartment's own socket: a section marked
        // ready elsewhere changes this room's ready flag and nothing else, so the answer is to
        // refetch the form rather than to read anything off the frame.
        provider.messageHandlers[PP_ROOM_CHANGED] = () => nudged.current?.()

        provider.on('status', ({status}: {status: string}) => {
            setConnection((previous) =>
                previous.status === 'denied' && previous.doc === doc
                    ? previous
                    : {doc, status: status as CollabStatus, synced: previous.doc === doc && previous.synced},
            )
        })
        provider.on('sync', (isSynced: boolean) => {
            setConnection((previous) => ({...previous, doc, synced: isSynced}))
        })
        provider.on('closed', ({code}: {code: number}) => {
            if (code === POLICY_VIOLATION) {
                setConnection({doc, status: 'denied', synced: false})
            } else if (code === AUTHORIZATION_EXPIRED) {
                reauthenticate()
            }
        })

        provider.connect()
        return () => provider.destroy()
    }, [roomId, session])

    // Registered before the local user is announced below, so that announcement is the first
    // `change` this sees.
    useEffect(() => {
        if (!session) return
        const {awareness} = session
        const read = () => setPeers(peersOf(awareness))
        awareness.on('change', read)
        return () => awareness.off('change', read)
    }, [session])

    useEffect(() => {
        if (!session || !user) return
        session.awareness.setLocalStateField('user', {
            username: user.username,
            name: user.name,
            color: user.colour,
        })
    }, [session, user])

    const focus = useCallback(
        (field: string | undefined) => session?.awareness.setLocalStateField('field', field ?? null),
        [session],
    )

    const current = connection.doc === session?.doc
    return {
        values: session?.values,
        doc: session?.doc,
        status: current ? connection.status : 'connecting',
        synced: current && connection.synced,
        peers,
        focus,
    }
}

// Awareness state is whatever each client chose to put there, so everything is checked rather
// than cast.
function peersOf(awareness: Awareness): FormPresentUser[] {
    const byUsername = new Map<string, FormPresentUser>()

    awareness.getStates().forEach((state, clientId) => {
        const announced = state as {
            user?: Partial<Record<'username' | 'name' | 'color', unknown>>
            field?: unknown
        }
        const username = announced.user?.username
        const name = announced.user?.name
        const colour = announced.user?.color
        if (typeof username !== 'string' || typeof name !== 'string' || typeof colour !== 'string') return
        if (byUsername.has(username)) return
        byUsername.set(username, {
            clientId,
            username,
            name,
            colour,
            field: typeof announced.field === 'string' ? announced.field : undefined,
        })
    })

    return [...byUsername.values()].sort((a, b) => a.name.localeCompare(b.name, 'nl'))
}

// Two codes mean "stop" and mean opposite things: 1008 is "you may not be here", 4401 is "we can
// no longer prove who you are". Neither is worth reconnecting into.
const POLICY_VIOLATION = 1008
const AUTHORIZATION_EXPIRED = 4401

// The portal's own frame type, well outside y-websocket's 0-3 range.
const PP_ROOM_CHANGED = 100
