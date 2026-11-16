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
import {WebsocketProvider} from 'y-websocket'

/** What the header line reports, and what the editor gates typing on. */
export type CollabStatus = 'connecting' | 'connected' | 'disconnected' | 'denied'

export interface CollaborativeDoc {
    doc: Y.Doc | undefined
    status: CollabStatus
    /** True once the server has answered syncStep1 — before this, the document is not yet itself. */
    synced: boolean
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
 */
export function useCollaborativeDoc(documentId: string | undefined): CollaborativeDoc {
    // One Y.Doc per document, created during render rather than in the effect so the editor can
    // bind to it immediately. A Y.Doc holds nothing the browser has to reclaim — the socket
    // does, and that is what the effect owns.
    const doc = useMemo(() => (documentId ? new Y.Doc() : undefined), [documentId])

    const [connection, setConnection] = useState<{
        doc?: Y.Doc
        status: CollabStatus
        synced: boolean
    }>({status: 'connecting', synced: false})

    useEffect(() => {
        if (!documentId || !doc) return

        const provider = new WebsocketProvider(relayUrl(), documentId, doc, {
            // Handlers first, then connect. The provider emits its first `status` synchronously
            // from `connect()`, and a listener registered afterwards would miss it and leave the
            // page reporting nothing at all until the socket either opened or failed.
            connect: false,
            // The relay has no cross-tab story and does not need one: two tabs are two sockets
            // in the same room and the server fans out between them. BroadcastChannel would add
            // a second path for the same updates and a second place for them to go missing.
            disableBc: true,
            // 1008 is this server's "you may not be here" — what the handshake's authorization
            // check closes with, and what Phase 5's scheduled re-check will close with when
            // access lapses mid-session. Reconnecting into a refusal forever helps nobody.
            shouldReconnect: (event) => event.code !== POLICY_VIOLATION,
        })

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
            }
        })

        provider.connect()
        return () => provider.destroy()
    }, [documentId, doc])

    // Until the effect for *this* doc has reported something, the previous document's status is
    // not an answer about this one.
    const current = connection.doc === doc
    return {
        doc,
        status: current ? connection.status : 'connecting',
        synced: current && connection.synced,
    }
}

const POLICY_VIOLATION = 1008
