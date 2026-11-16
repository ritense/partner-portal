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
import {useEffect, useMemo, useState} from 'react'
import * as Y from 'yjs'
import {Awareness} from 'y-protocols/awareness'
import {WebsocketProvider} from 'y-websocket'
import {reauthenticate} from '@/api/mutator'

/** What the header line reports, and what the editor gates typing on. */
export type CollabStatus = 'connecting' | 'connected' | 'disconnected' | 'denied'

/** Who the local browser announces itself as. `colour` is spelled `color` on the wire. */
export interface CollabUser {
    username: string
    name: string
    colour: string
}

/** One person in the document right now — the local user included. */
export interface PresentUser extends CollabUser {
    clientId: number
}

export interface CollaborativeDoc {
    doc: Y.Doc | undefined
    /**
     * The presence channel, exposed because the caret layer binds to it directly: Tiptap's
     * `CollaborationCaret` takes a `provider` and reads nothing off it but `.awareness`.
     */
    awareness: Awareness | undefined
    status: CollabStatus
    /** True once the server has answered syncStep1 — before this, the document is not yet itself. */
    synced: boolean
    /** Deduplicated by username, so two tabs of one person are one face in the bar. */
    peers: PresentUser[]
    /**
     * Incremented when the server says this document's comments changed. A cue, not content: the
     * panel re-reads the thread through the ordinary authorized GET.
     */
    commentsRevision: number
    /**
     * True once the transport has refused something this browser sent (close code 1009): the
     * frame was larger than the server's buffer, so it was never stored and nothing resends it.
     *
     * Sticky for as long as the document is open, because the reconnect that follows looks
     * exactly like a healthy connection and would otherwise go back to claiming everything is
     * saved. Only the user can repair this — by retyping or re-importing — so the one thing the
     * UI must not do is hide it.
     */
    saveRejected: boolean
}

/**
 * Same origin, so the session cookie authorizes the handshake. Absolute because `y-websocket`
 * concatenates `serverUrl + '/' + roomname` and never parses it, so a relative URL would not do.
 */
function relayUrl(): string {
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    return `${protocol}//${window.location.host}/ws/documents`
}

/**
 * One Y.Doc, one socket, for as long as the editor page is open.
 *
 * The document is never fetched: the provider sends `syncStep1` on connect, the server replays
 * its log, and the Y.Doc assembles itself. Every keystroke travels the same path back, so there
 * is no save button, no unsaved state and no way to abandon an edit.
 *
 * [user] must be referentially stable — it is an effect dependency, and a fresh object each
 * render would re-announce the local user each render.
 */
export function useCollaborativeDoc(
    documentId: string | undefined,
    user: CollabUser | undefined,
): CollaborativeDoc {
    // Created during render, not in the effect, so the editor can bind to both immediately
    // rather than being rebuilt once the socket exists.
    //
    // Neither is destroyed on unmount, deliberately: StrictMode mounts effects twice, and an
    // Awareness destroyed on the simulated unmount comes back with its heartbeat cancelled. The
    // cost is one three-second interval per document opened, which is the cheaper leak.
    const session = useMemo(() => {
        if (!documentId) return undefined
        const doc = new Y.Doc()
        return {doc, awareness: new Awareness(doc)}
    }, [documentId])

    const [connection, setConnection] = useState<{
        doc?: Y.Doc
        status: CollabStatus
        synced: boolean
    }>({status: 'connecting', synced: false})

    const [peers, setPeers] = useState<PresentUser[]>([])
    // Carries the document it is about, like the nudges below: a refusal on the file somebody
    // navigated away from is not a warning about the one they are reading now.
    const [rejectedIn, setRejectedIn] = useState<string>()
    // Carries the document it counts: a nudge for the file somebody just navigated away from is
    // not news about the one they opened.
    const [nudges, setNudges] = useState<{documentId?: string; count: number}>({count: 0})

    useEffect(() => {
        if (!documentId || !session) return
        const {doc, awareness} = session

        const provider = new WebsocketProvider(relayUrl(), documentId, doc, {
            // Handlers first, then connect: the provider emits its first `status` synchronously
            // from `connect()`, and a listener registered afterwards would miss it.
            connect: false,
            // Ours, not the one the provider would have made — see the memo above.
            awareness,
            // Two tabs are two sockets in the same room and the server fans out between them;
            // BroadcastChannel would be a second path for the same updates.
            disableBc: true,
            // Two codes mean "stop" and mean opposite things: 1008 is "you may not be here",
            // 4401 is "we can no longer prove who you are". Neither is worth reconnecting into;
            // what to do about them differs, and is decided below.
            shouldReconnect: (event) => event.code !== POLICY_VIOLATION && event.code !== AUTHORIZATION_EXPIRED,
        })

        // The comments nudge, on the document's own socket. `y-websocket` copies its handler
        // table per provider so an application can add a message type, and logs rather than
        // throws on an unknown one. The frame is one byte: the type is the topic, and there is
        // nothing to read off it.
        provider.messageHandlers[PP_COMMENTS_CHANGED] = () => {
            setNudges((previous) =>
                previous.documentId === documentId
                    ? {documentId, count: previous.count + 1}
                    : {documentId, count: 1},
            )
        }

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
            } else if (code === MESSAGE_TOO_BIG) {
                // The server threw away a frame this browser sent because it did not fit in its
                // buffer. Unlike every other close on this socket, something was lost: the update
                // lived only in this Y.Doc, the provider does not replay it on reconnect, and the
                // header would otherwise go back to saying everything is saved. Reconnecting is
                // still right — the rest of the document keeps working — but silently is not.
                setRejectedIn(documentId)
            } else if (code === AUTHORIZATION_EXPIRED) {
                // Exactly what a 401 on any other request does. Every keystroke is already on
                // the server, so nothing is lost.
                reauthenticate()
            }
        })

        provider.connect()
        return () => provider.destroy()
    }, [documentId, session])

    // Registered before the local user is announced below, so that announcement is itself the
    // first `change` and the bar fills without waiting for anyone else to arrive.
    useEffect(() => {
        if (!session) return
        const {awareness} = session
        const read = () => setPeers(peersOf(awareness))
        awareness.on('change', read)
        return () => awareness.off('change', read)
    }, [session])

    useEffect(() => {
        if (!session || !user) return
        // `user` is the field name Tiptap's caret layer reads, and `color` the spelling it
        // validates; this one object feeds both the presence bar and the carets.
        session.awareness.setLocalStateField('user', {
            username: user.username,
            name: user.name,
            color: user.colour,
        })
    }, [session, user])

    // Until the effect for *this* doc has reported, the previous document's status is not an
    // answer about this one.
    const current = connection.doc === session?.doc
    return {
        doc: session?.doc,
        awareness: session?.awareness,
        status: current ? connection.status : 'connecting',
        synced: current && connection.synced,
        peers,
        commentsRevision: nudges.documentId === documentId ? nudges.count : 0,
        saveRejected: rejectedIn === documentId,
    }
}

/**
 * Awareness state is whatever each client chose to put there, so everything is checked rather
 * than cast: a peer mid-handshake is simply not in the bar.
 *
 * Deduplicated by username and sorted by name, so two screens show the same people in the same
 * order.
 */
function peersOf(awareness: Awareness): PresentUser[] {
    const byUsername = new Map<string, PresentUser>()

    awareness.getStates().forEach((state, clientId) => {
        const announced = (state as {user?: Partial<Record<'username' | 'name' | 'color', unknown>>}).user
        const username = announced?.username
        const name = announced?.name
        const colour = announced?.color
        if (typeof username !== 'string' || typeof name !== 'string' || typeof colour !== 'string') return
        if (byUsername.has(username)) return
        byUsername.set(username, {clientId, username, name, colour})
    })

    return [...byUsername.values()].sort((a, b) => a.name.localeCompare(b.name, 'nl'))
}

/** RFC 6455's "policy violation": this user may not be in this document. */
const POLICY_VIOLATION = 1008

/** The relay's own code for "your authorization lapsed" — see YRelayHandler.EXPIRED. */
const AUTHORIZATION_EXPIRED = 4401

/**
 * RFC 6455's "message too big": the server could not buffer a frame this browser sent, and
 * dropped the socket rather than the frame. The update is gone — see `saveRejected`.
 */
const MESSAGE_TOO_BIG = 1009

/**
 * The portal's own message type on this socket: "the comments on this document changed". Well
 * outside the four `y-websocket` defines (0-3); the number is decided in `YFrames.MESSAGE_PP_NOTIFY`.
 */
const PP_COMMENTS_CHANGED = 100
