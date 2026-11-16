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

package com.ritense.partnerportal.collab

/**
 * The entire amount of the Yjs wire protocol this server understands: two varints at the front of
 * a frame, and the length-prefixed blob behind them.
 *
 * A `y-websocket` frame is `varUint(messageType) …`, and for `messageType == 0` (sync) it
 * continues `varUint(syncType) varUint8Array(payload)`. Varints are lib0's unsigned LEB128 — seven
 * bits per byte, high bit set while more bytes follow. Nothing below ever looks at the payload:
 * that is a Yjs update, and the moment this server tried to interpret one it would need a CRDT
 * implementation the JVM does not have.
 *
 * All of it is pure functions over byte arrays, which is why it is the one piece of this phase
 * with a unit test rather than a manual check. Getting the reply to `syncStep1` wrong is the
 * failure mode that looks correct from the outside — the socket connects, frames flow, and the
 * client simply never flips to `synced`, so the editor stays read-only and nothing anywhere says
 * why.
 */
object YFrames {
    /** `messageSync` — the frame carries a sync-protocol message. */
    const val MESSAGE_SYNC = 0

    /** `messageAwareness` — presence. Fanned out, never persisted; ephemeral by protocol. */
    const val MESSAGE_AWARENESS = 1

    /** `messageQueryAwareness` — "tell me who is here". Also pure fan-out. */
    const val MESSAGE_QUERY_AWARENESS = 3

    /**
     * Not Yjs's: the portal's own "something changed that is not the document".
     *
     * Today there is one such thing — a comment was posted — and the message type *is* the topic,
     * which is why the frame carries no payload at all. A second topic would be a second number
     * rather than a field, so neither side ever has to decode anything.
     *
     * 100 is far outside the four types `y-websocket` defines (0-3) and the server is the only
     * sender, so there is nothing to collide with. The client registers a handler for it on
     * `provider.messageHandlers`, which that library exposes as a per-instance copy for exactly
     * this purpose; an unhandled type there is a `console.error`, not a throw. [parse] deliberately
     * does *not* learn to read it: a frame of this type arriving from a browser is either a bug or
     * someone trying to make other people's panels refetch, and the `else` branch already drops it.
     */
    const val MESSAGE_PP_NOTIFY = 100

    /** The client offers its state vector and asks for whatever it is missing. */
    const val SYNC_STEP_1 = 0

    /** The answer to a step 1: an update, and the frame that flips the client to `synced`. */
    const val SYNC_STEP_2 = 1

    /** An ordinary edit. Identical in shape to a step 2 and handled identically. */
    const val SYNC_UPDATE = 2

    /**
     * `Y.encodeStateAsUpdate(new Y.Doc())` — zero client struct lists, zero deletes.
     *
     * This exists for one case and it is the case that matters: a document nobody has typed into
     * yet. The server has no CRDT, so it cannot compute a real step 2, and a zero-length payload
     * is not an option either — `Y.applyUpdate` would read past the end of the buffer and throw.
     * Two zero varints are a well-formed update that applies to nothing, which is exactly what is
     * needed to say "you are up to date" to a client whose document is empty.
     */
    val EMPTY_UPDATE: ByteArray
        get() = byteArrayOf(0, 0)

    /** What [parse] made of a frame. Anything it cannot read at all is [Unreadable]. */
    sealed interface Frame {
        /** A sync-protocol frame. [payload] is the state vector for a step 1, an update otherwise. */
        data class Sync(
            val syncType: Int,
            val payload: ByteArray,
        ) : Frame

        /** Awareness or awareness-query: fan out, store nothing. */
        data class Ephemeral(
            val messageType: Int,
        ) : Frame

        /** A message type this relay has no rule for, or bytes that do not decode. */
        data class Unreadable(
            val reason: String,
        ) : Frame
    }

    fun parse(bytes: ByteArray): Frame {
        val message = readVarUint(bytes, 0) ?: return Frame.Unreadable("no message type")
        return when (message.value) {
            MESSAGE_AWARENESS, MESSAGE_QUERY_AWARENESS -> Frame.Ephemeral(message.value)
            MESSAGE_SYNC -> {
                val sync = readVarUint(bytes, message.next) ?: return Frame.Unreadable("no sync type")
                val payload =
                    readVarUint8Array(bytes, sync.next)
                        ?: return Frame.Unreadable("truncated sync payload")
                Frame.Sync(syncType = sync.value, payload = payload)
            }
            // messageAuth (2) among them: the server sends those, it does not relay them. Passing
            // one on would let any client tell every other client it had been denied.
            else -> Frame.Unreadable("unhandled message type ${message.value}")
        }
    }

    /** `varUint(sync) varUint(update) varUint8Array(update)` — one stored row, back on the wire. */
    fun updateFrame(update: ByteArray): ByteArray = syncFrame(SYNC_UPDATE, update)

    /**
     * `varUint(sync) varUint(step2) varUint8Array(update)`.
     *
     * The client flips `synced` on receiving this and on nothing else, so one of these has to be
     * the last thing sent in answer to a step 1 — including when there is nothing to answer with,
     * where [EMPTY_UPDATE] is the payload.
     */
    fun syncStep2Frame(update: ByteArray): ByteArray = syncFrame(SYNC_STEP_2, update)

    /**
     * One byte: "the comments on this document changed, go and read them again".
     *
     * It carries no comment, no author and no count — only the nudge. That is what keeps it
     * honest about authorization: the socket was authorized once at its handshake and is re-asked
     * on a schedule, whereas the `GET /comments` the browser makes in response is authorized on
     * that request, there and then. So the worst a stale socket can learn is that somebody wrote
     * something, which it would also learn from the presence bar.
     */
    fun commentsChangedFrame(): ByteArray = writeVarUint(MESSAGE_PP_NOTIFY)

    private fun syncFrame(
        syncType: Int,
        payload: ByteArray,
    ): ByteArray {
        val header = writeVarUint(MESSAGE_SYNC) + writeVarUint(syncType) + writeVarUint(payload.size)
        return header + payload
    }

    data class VarUint(
        val value: Int,
        /** The offset just past the varint, so a caller can keep reading. */
        val next: Int,
    )

    /** lib0's unsigned LEB128, or `null` if the buffer ends mid-number. */
    fun readVarUint(
        bytes: ByteArray,
        offset: Int,
    ): VarUint? {
        var value = 0L
        var shift = 0
        var index = offset
        while (index < bytes.size) {
            val byte = bytes[index].toInt() and 0xFF
            value += (byte and 0x7F).toLong() shl shift
            index++
            if (byte < 0x80) {
                // Message and sync types are single digits and a payload length is bounded by the
                // frame; anything claiming to be larger than an Int is a malformed frame, not a
                // very big one.
                return if (value <= Int.MAX_VALUE) VarUint(value.toInt(), index) else null
            }
            shift += 7
            if (shift > 35) return null
        }
        return null
    }

    fun writeVarUint(value: Int): ByteArray {
        require(value >= 0) { "varUint is unsigned, got $value" }
        val out = ArrayList<Byte>(5)
        var remaining = value
        while (remaining > 0x7F) {
            out.add(((remaining and 0x7F) or 0x80).toByte())
            remaining = remaining ushr 7
        }
        out.add(remaining.toByte())
        return out.toByteArray()
    }

    /** A length-prefixed blob, or `null` if the prefix overruns the buffer. */
    fun readVarUint8Array(
        bytes: ByteArray,
        offset: Int,
    ): ByteArray? {
        val length = readVarUint(bytes, offset) ?: return null
        val end = length.next + length.value
        if (end > bytes.size || end < length.next) return null
        return bytes.copyOfRange(length.next, end)
    }
}
