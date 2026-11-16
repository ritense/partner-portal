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

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

/**
 * The framing, over fixture byte arrays taken from the shapes `y-websocket` actually puts on the
 * wire.
 *
 * This file exists because of one asymmetry: almost every mistake in a relay is loud — a frame
 * does not arrive, a socket closes, something throws — but getting the answer to `syncStep1`
 * wrong is silent. The client connects, receives bytes, and simply never flips to `synced`, so
 * the editor stays read-only with nothing anywhere saying why. The empty-log case is the one most
 * likely to be got wrong and the one a first demo hits first.
 */
class YFramesTest {
    @Test
    fun `reads lib0's unsigned LEB128, one byte and several`() {
        YFrames.readVarUint(byteArrayOf(0), 0)!!.value shouldBe 0
        YFrames.readVarUint(byteArrayOf(127), 0)!!.value shouldBe 127
        // 128 is the first number that needs a continuation byte: 0x80 0x01.
        YFrames.readVarUint(byteArrayOf(0x80.toByte(), 0x01), 0)!!.value shouldBe 128
        YFrames.readVarUint(byteArrayOf(0xAC.toByte(), 0x02), 0)!!.value shouldBe 300

        // And the offset it leaves behind is what lets the caller read the next field.
        YFrames.readVarUint(byteArrayOf(0x80.toByte(), 0x01, 0x09), 0)!!.next shouldBe 2
    }

    @Test
    fun `writes varints the reader reads back`() {
        listOf(0, 1, 127, 128, 300, 16_383, 16_384, 1_000_000).forEach { value ->
            val encoded = YFrames.writeVarUint(value)
            YFrames.readVarUint(encoded, 0)!!.value shouldBe value
        }
        YFrames.writeVarUint(128).toList() shouldBe listOf(0x80.toByte(), 0x01.toByte())
    }

    @Test
    fun `a truncated varint is not half a number`() {
        // A continuation bit with nothing behind it: a frame cut off mid-flight, not a zero.
        YFrames.readVarUint(byteArrayOf(0x80.toByte()), 0) shouldBe null
        YFrames.readVarUint(ByteArray(0), 0) shouldBe null
    }

    @Test
    fun `tells a sync frame from an awareness frame by the first varint`() {
        // messageAwareness(1), then a length-prefixed awareness update.
        val awareness = byteArrayOf(1, 3, 9, 9, 9)
        YFrames.parse(awareness).shouldBeInstanceOf<YFrames.Frame.Ephemeral>().messageType shouldBe
            YFrames.MESSAGE_AWARENESS

        // messageSync(0), syncUpdate(2), a 3-byte payload.
        val update = byteArrayOf(0, 2, 3, 7, 7, 7)
        val parsed = YFrames.parse(update).shouldBeInstanceOf<YFrames.Frame.Sync>()
        parsed.syncType shouldBe YFrames.SYNC_UPDATE
        parsed.payload.toList() shouldBe listOf<Byte>(7, 7, 7)
    }

    @Test
    fun `a step 1 carries the client's state vector, which this server reads and ignores`() {
        // messageSync(0), syncStep1(0), a 1-byte state vector meaning "I have nothing".
        val parsed = YFrames.parse(byteArrayOf(0, 0, 1, 0)).shouldBeInstanceOf<YFrames.Frame.Sync>()
        parsed.syncType shouldBe YFrames.SYNC_STEP_1
        parsed.payload.toList() shouldBe listOf<Byte>(0)
    }

    @Test
    fun `a step 2 from a client is an update like any other`() {
        // The relay stores and fans these out exactly as it does an update — which is what makes
        // a reconnecting client's resync work without the server understanding any of it.
        val parsed = YFrames.parse(byteArrayOf(0, 1, 2, 4, 2)).shouldBeInstanceOf<YFrames.Frame.Sync>()
        parsed.syncType shouldBe YFrames.SYNC_STEP_2
        parsed.payload.toList() shouldBe listOf<Byte>(4, 2)
    }

    @Test
    fun `messageAuth is not relayed`() {
        // Type 2 is the server telling a client it was denied. Passing one client's along would
        // let anybody in the room tell everybody else they had lost access.
        YFrames.parse(byteArrayOf(2, 0, 0)).shouldBeInstanceOf<YFrames.Frame.Unreadable>()
    }

    @Test
    fun `a frame whose payload is shorter than its length prefix is unreadable`() {
        // Claims 10 bytes, carries 2. Treated as garbage rather than stored as a two-byte update
        // that would corrupt every future replay of the document.
        YFrames.parse(byteArrayOf(0, 2, 10, 1, 2)).shouldBeInstanceOf<YFrames.Frame.Unreadable>()
    }

    @Test
    fun `an update frame round-trips through the parser`() {
        val payload = ByteArray(200) { (it % 251).toByte() }

        val parsed = YFrames.parse(YFrames.updateFrame(payload)).shouldBeInstanceOf<YFrames.Frame.Sync>()

        parsed.syncType shouldBe YFrames.SYNC_UPDATE
        // 200 bytes needs a two-byte length prefix, which is the case a one-byte reader passes by
        // accident on small documents and fails on real ones.
        parsed.payload.toList() shouldBe payload.toList()
    }

    @Test
    fun `the empty-log answer is a single syncStep2 the client recognises`() {
        val frame = YFrames.syncStep2Frame(YFrames.EMPTY_UPDATE)

        // Byte for byte: messageSync, syncStep2, length 2, then Y.encodeStateAsUpdate(new Y.Doc())
        // — zero struct lists, zero deletes. This exact sequence is what makes `provider.synced`
        // flip on a document nobody has typed into, and a zero-length payload instead of the two
        // zeros would make Y.applyUpdate read past the end of the buffer and throw.
        frame.toList() shouldBe listOf<Byte>(0, 1, 2, 0, 0)

        val parsed = YFrames.parse(frame).shouldBeInstanceOf<YFrames.Frame.Sync>()
        parsed.syncType shouldBe YFrames.SYNC_STEP_2
        parsed.payload.toList() shouldBe listOf<Byte>(0, 0)
    }

    @Test
    fun `the empty update is not shared mutable state`() {
        // It goes out on every connection to an empty document; a caller that wrote through it
        // would poison every later one.
        YFrames.EMPTY_UPDATE[0] = 9
        YFrames.EMPTY_UPDATE.toList() shouldBe listOf<Byte>(0, 0)
    }
}
