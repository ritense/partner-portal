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
import {AppError, base64ToBytes, bytesToBase64, get, post} from './api'

export type PollStatus = 'connecting' | 'connected' | 'offline' | 'denied'

const REMOTE = 'remote'
const INTERVAL_MS = 1000

/**
 * The tab's stand-in for the portal's WebsocketProvider. The sandboxed iframe can reach nothing
 * but Valtimo's parent proxy, so it cannot hold a socket: once a second it sends what this
 * browser typed (merged into one update) and fetches what everybody else stored since the last
 * `seq` it saw. The app relays what it receives to the portal's sockets, so the portal sees an
 * edit from Valtimo at once and Valtimo sees one from the portal within a second.
 *
 * Applying an update twice is harmless in Yjs, so this browser's own edits coming back in the
 * next fetch need no filtering.
 */
export function usePolledDoc(roomId: string | undefined): {doc: Y.Doc | undefined; status: PollStatus; synced: boolean} {
    const doc = useMemo(() => (roomId ? new Y.Doc() : undefined), [roomId])
    const [status, setStatus] = useState<PollStatus>('connecting')
    const [synced, setSynced] = useState(false)

    useEffect(() => {
        if (!roomId || !doc) return
        let seq = 0
        let stopped = false
        let timer: ReturnType<typeof setTimeout> | undefined
        const pending: Uint8Array[] = []

        const onUpdate = (update: Uint8Array, origin: unknown) => {
            if (origin !== REMOTE) pending.push(update)
        }
        doc.on('update', onUpdate)

        const tick = async () => {
            try {
                if (pending.length > 0) {
                    const batch = pending.splice(0, pending.length)
                    try {
                        await post(`/kamers/${roomId}/wijzigingen`, {update: bytesToBase64(Y.mergeUpdates(batch))})
                    } catch (error) {
                        pending.unshift(...batch)
                        throw error
                    }
                }
                const answer = await get<{updates: string[]; seq: number}>(`/kamers/${roomId}/wijzigingen`, {
                    since: String(seq),
                })
                answer.updates.forEach((u) => Y.applyUpdate(doc, base64ToBytes(u), REMOTE))
                seq = answer.seq
                setStatus('connected')
                setSynced(true)
            } catch (error) {
                if (error instanceof AppError && (error.status === 403 || error.status === 404)) {
                    setStatus('denied')
                    stopped = true
                    return
                }
                setStatus('offline')
            }
            if (!stopped) timer = setTimeout(tick, INTERVAL_MS)
        }
        void tick()

        return () => {
            stopped = true
            if (timer) clearTimeout(timer)
            doc.off('update', onUpdate)
        }
    }, [roomId, doc])

    return {doc, status, synced}
}
