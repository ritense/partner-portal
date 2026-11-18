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
 * The doc is made during render and never destroyed: StrictMode's double mount would otherwise
 * come back with a cancelled awareness heartbeat. [user] must be referentially stable.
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

    // A ref, so a caller's re-render does not tear the socket down and rebuild it.
    const nudged = useRef(onNudge)
    useEffect(() => {
        nudged.current = onNudge
    }, [onNudge])

    useEffect(() => {
        if (!roomId || !session) return
        const {doc, awareness} = session

        const provider = new WebsocketProvider(relayUrl(), roomId, doc, {
            // Handlers first: `connect()` emits its first `status` synchronously.
            connect: false,
            awareness,
            disableBc: true,
            shouldReconnect: (event) =>
                event.code !== POLICY_VIOLATION && event.code !== AUTHORIZATION_EXPIRED,
        })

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

    // Must stay above the announcement below, so that announcement is the first `change` it sees.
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

// Awareness state is whatever a client chose to put there, so everything is checked, not cast.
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

const POLICY_VIOLATION = 1008
const AUTHORIZATION_EXPIRED = 4401

// The portal's own frame type, well outside y-websocket's 0-3 range.
const PP_ROOM_CHANGED = 100
