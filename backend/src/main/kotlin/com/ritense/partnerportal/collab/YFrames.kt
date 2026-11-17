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
 * The amount of the Yjs wire protocol this server understands.
 *
 * A `y-websocket` frame is `varUint(messageType) …`, and for `messageType == 0` (sync) it continues
 * `varUint(syncType) varUint8Array(payload)`. Varints are lib0's unsigned LEB128. The payload is a
 * Yjs update and is never inspected.
 */
object YFrames {
    const val MESSAGE_SYNC = 0
    const val MESSAGE_AWARENESS = 1
    const val MESSAGE_QUERY_AWARENESS = 3

    /** The portal's own notification type, outside the four `y-websocket` defines (0-3). */
    const val MESSAGE_PP_NOTIFY = 100

    const val SYNC_STEP_1 = 0
    const val SYNC_STEP_2 = 1
    const val SYNC_UPDATE = 2

    /**
     * `Y.encodeStateAsUpdate(new Y.Doc())`, for answering a document nobody has typed into yet. A
     * zero-length payload is not an option: `Y.applyUpdate` reads past the end of the buffer.
     */
    val EMPTY_UPDATE: ByteArray
        get() = byteArrayOf(0, 0)

    sealed interface Frame {
        /** [payload] is the state vector for a step 1, an update otherwise. */
        data class Sync(
            val syncType: Int,
            val payload: ByteArray,
        ) : Frame

        data class Ephemeral(
            val messageType: Int,
        ) : Frame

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
            // messageAuth (2) among them: relaying one would let any client tell every other
            // client it had been denied.
            else -> Frame.Unreadable("unhandled message type ${message.value}")
        }
    }

    fun updateFrame(update: ByteArray): ByteArray = syncFrame(SYNC_UPDATE, update)

    /** The client flips `synced` on this frame and on nothing else, so a step 1 always gets one. */
    fun syncStep2Frame(update: ByteArray): ByteArray = syncFrame(SYNC_STEP_2, update)

    /**
     * "The comments on this document changed." Deliberately payload-less: the worst a stale socket
     * can learn is that somebody wrote something, and the words travel over the authorized GET.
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

    /** Returns `null` if the buffer ends mid-number. */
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
                // Larger than an Int means a malformed frame, not a big number.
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
