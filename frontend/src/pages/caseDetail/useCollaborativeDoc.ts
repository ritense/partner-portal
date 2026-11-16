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
     * Incremented every time the server says this document's comments changed. It is a cue, not
     * content: the panel re-reads the thread through the ordinary authorized GET. Starts at 0,
     * which means "nothing has happened since this document opened".
     */
    commentsRevision: number
}

/**
 * Same origin as everything else in this app, which is what lets the session cookie authorize the
 * handshake. `WebSocket` would accept a relative URL (the spec resolves it against the page), but
 * `y-websocket` concatenates `serverUrl + '/' + roomname` and never parses it, so being explicit
 * here is cheaper than relying on that.
 */
function relayUrl(): string {
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    return `${protocol}//${window.location.host}/ws/documents`
}

/**
 * One Y.Doc, one socket, for as long as the editor page is open.
 *
 * This is the whole client half of the collaboration design. The document is never fetched: the
 * provider sends `syncStep1` on connect, the server replays its log, and the Y.Doc assembles
 * itself out of the updates. Every keystroke afterwards travels the same path in the other
 * direction, which is why there is no save button anywhere on the page — saving is what this
 * connection does continuously.
 *
 * Two consequences worth stating because they come up the moment someone tries it. There is no
 * unsaved state: everyone leaving loses nothing and the next person to open the document sees
 * exactly where the last one stopped, mid-sentence if that is where they stopped. And there is no
 * way to abandon an edit — once typed, it is the document for everyone.
 *
 * Presence rides the same socket on a different protocol. Awareness is not CRDT state: it is an
 * ephemeral map with a heartbeat and a 30-second timeout, never persisted and never replayed, so
 * closing a laptop removes someone from the bar without anybody writing anything down. The relay
 * fans those frames out and stores nothing, which is exactly right and is why presence needed no
 * server-side state at all.
 *
 * [user] must be referentially stable — it is an effect dependency, and a fresh object on every
 * render would re-announce the local user on every render.
 */
export function useCollaborativeDoc(
    documentId: string | undefined,
    user: CollabUser | undefined,
): CollaborativeDoc {
    // The Y.Doc and its awareness channel are created together, during render rather than in the
    // effect, so the editor can bind to both immediately. The provider would make an awareness of
    // its own if we did not hand it one, but then the caret layer could not be configured until
    // after the socket existed, and the editor would have to be rebuilt around it.
    //
    // Neither is destroyed on unmount, deliberately and in the same spirit as before: StrictMode
    // mounts effects twice, and an Awareness destroyed on the simulated unmount would come back
    // with its heartbeat already cancelled. The cost is one three-second interval over a map of a
    // handful of entries per document opened, which is a leak this page can afford and a dead
    // presence channel is not.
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
    // Carries the document it counts, for the same reason `connection` does below: a nudge for
    // the file somebody just navigated away from is not news about the one they opened.
    const [nudges, setNudges] = useState<{documentId?: string; count: number}>({count: 0})

    useEffect(() => {
        if (!documentId || !session) return
        const {doc, awareness} = session

        const provider = new WebsocketProvider(relayUrl(), documentId, doc, {
            // Handlers first, then connect. The provider emits its first `status` synchronously
            // from `connect()`, and a listener registered afterwards would miss it and leave the
            // page reporting nothing at all until the socket either opened or failed.
            connect: false,
            // Ours, not the one the provider would have made — see the memo above.
            awareness,
            // The relay has no cross-tab story and does not need one: two tabs are two sockets
            // in the same room and the server fans out between them. BroadcastChannel would add
            // a second path for the same updates and a second place for them to go missing.
            disableBc: true,
            // Two codes mean "stop", and they mean opposite things. 1008 is "you may not be
            // here" — the handshake's refusal, and the scheduled re-check's when somebody is
            // taken off a case. 4401 is "we can no longer prove who you are", which is a 401
            // wearing a close code. Reconnecting into either forever helps nobody; what to *do*
            // about them differs, and is decided below.
            shouldReconnect: (event) => event.code !== POLICY_VIOLATION && event.code !== AUTHORIZATION_EXPIRED,
        })

        // The comments nudge, on the document's own socket.
        //
        // `y-websocket` copies its handler table per provider precisely so an application can add
        // a message type, and an unhandled one is a `console.error` rather than a throw — so this
        // is an extension of the protocol on this connection, not a hack around a library that
        // refuses one. The alternative, a second socket at /ws/documents/{id}/events, would need
        // its own handshake, its own room registry and its own place in the scheduled
        // re-authorization pass, for a message that carries no data.
        //
        // The frame is one byte: the type *is* the topic. Nothing is read off it, so there is
        // nothing to decode and no payload anybody could put anything in.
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
            } else if (code === AUTHORIZATION_EXPIRED) {
                // Exactly what a 401 on any other request does. The document itself is safe —
                // every keystroke is already on the server — so the worst case is a sign-in that
                // lands the user back on this page with a working socket.
                reauthenticate()
            }
        })

        provider.connect()
        return () => provider.destroy()
    }, [documentId, session])

    // Registered before the local user is announced below, so that announcement is itself the
    // first `change` and the bar is populated without waiting for anyone else to arrive.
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
        // validates — this one object feeds both the presence bar and the carets in the text.
        session.awareness.setLocalStateField('user', {
            username: user.username,
            name: user.name,
            color: user.colour,
        })
    }, [session, user])

    // Until the effect for *this* doc has reported something, the previous document's status is
    // not an answer about this one.
    const current = connection.doc === session?.doc
    return {
        doc: session?.doc,
        awareness: session?.awareness,
        status: current ? connection.status : 'connecting',
        synced: current && connection.synced,
        peers,
        commentsRevision: nudges.documentId === documentId ? nudges.count : 0,
    }
}

/**
 * Awareness state is whatever each client chose to put there, so everything is checked rather
 * than cast: a peer on an older build, or mid-handshake with nothing announced yet, is simply not
 * in the bar.
 *
 * Deduplicated by username and sorted by name, because the bar is read side by side on two
 * screens during the demo and "the same people in the same order" is the whole point. One person
 * with two tabs is one person.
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
 * The portal's own message type on this socket: "the comments on this document changed".
 *
 * Far outside the four `y-websocket` defines (0-3), and the server is its only sender — see
 * `YFrames.MESSAGE_PP_NOTIFY`, which is where the number is really decided.
 */
const PP_COMMENTS_CHANGED = 100
