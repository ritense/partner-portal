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

import com.ritense.partnerportal.documents.persistence.PpDocUpdate
import com.ritense.partnerportal.documents.persistence.PpDocUpdateRepository
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.Base64
import java.util.UUID

/**
 * The repository stand-in assigns `seq` the way `BIGSERIAL` does, so the ordering the correctness
 * argument rests on is exercised rather than asserted about. The fixtures are real `yjs@13.6.33`
 * output; convergence against them — a client whose state vector predates the baseline, and an
 * update made after it — was checked with Yjs itself, which this backend deliberately lacks.
 */
class DocumentUpdateStoreCompactionTest {
    private val updates: PpDocUpdateRepository = mock()
    private val store = DocumentUpdateStore(updates)

    private val room = UUID.fromString("2c1e3b8a-1f8a-4f52-9c5f-6e2f0a31bb11")
    private val otherRoom = UUID.fromString("b6b2f1c4-21d9-4d1e-9c0b-5e0f26a0f3d2")

    private val log = mutableListOf<PpDocUpdate>()
    private var nextSeq = 1L

    @BeforeEach
    fun setUp() {
        whenever(updates.save(any())).thenAnswer { stored(it.arguments[0] as PpDocUpdate) }
        whenever(updates.saveAndFlush(any())).thenAnswer { stored(it.arguments[0] as PpDocUpdate) }
        whenever(updates.payloads(any())).thenAnswer { call ->
            log.filter { it.documentId == call.arguments[0] }.sortedBy { it.seq }.map { it.payload }
        }
        whenever(updates.deleteBelow(any(), any())).thenAnswer { call ->
            val (documentId, seq) = call.arguments[0] as UUID to call.arguments[1] as Long
            log.count { it.documentId == documentId && it.seq < seq }.also {
                log.removeAll { row -> row.documentId == documentId && row.seq < seq }
            }
        }
    }

    private fun stored(row: PpDocUpdate) = PpDocUpdate(row.documentId, row.payload, row.createdOn, nextSeq++).also(log::add)

    @Test
    fun `a compacted room replays as exactly the baseline the browser posted`() {
        LOG.forEach { store.append(room, it) }
        store.replay(room) shouldHaveSize LOG.size

        store.compact(room, BASELINE)

        store.replay(room).map { it.toList() } shouldBe listOf(BASELINE.toList())
    }

    @Test
    fun `an update that arrives after the baseline survives the compaction`() {
        LOG.forEach { store.append(room, it) }
        store.compact(room, BASELINE)
        store.append(room, LATE)

        // Not in the baseline by construction: dropping it would strand an already-echoed edit.
        store.replay(room).map { it.toList() } shouldBe listOf(BASELINE.toList(), LATE.toList())
    }

    @Test
    fun `compaction is scoped to one room`() {
        LOG.forEach { store.append(room, it) }
        LOG.forEach { store.append(otherRoom, it) }

        store.compact(room, BASELINE)

        store.replay(otherRoom) shouldHaveSize LOG.size
    }

    @Test
    fun `an empty baseline leaves the log standing`() {
        LOG.forEach { store.append(room, it) }

        store.compact(room, ByteArray(0))

        store.replay(room) shouldHaveSize LOG.size
        verify(updates, never()).deleteBelow(any(), any())
    }

    private companion object {
        private fun bytes(base64: String) = Base64.getDecoder().decode(base64)

        private val LOG =
            listOf(
                "AQTL3taTCAAnAQZ2ZWxkZW4OcGxhYXRzYmVwYWxpbmcCBADL3taTCAAYVHdlZWRlbGlqbnMsIG5hIHBsYXRpbnVtJwEGdmVsZGVu" +
                    "CGVydmFyaW5nAigBBnZlbGRlbg9hYW5kYWNodHNwdW50ZW4BdwAA",
                // The seed transaction above, then three of the 28 keystrokes that followed it.
                "AQHL3taTCBsEAMve1pMIGQFSAA==",
                "AQHL3taTCByEy97WkwgbAXUA",
                "AQHL3taTCB2Ey97WkwgcAWkA",
            ).map { bytes(it) }

        private val BASELINE =
            bytes(
                "AQjL3taTCAAnAQZ2ZWxkZW4OcGxhYXRzYmVwYWxpbmcCBADL3taTCAAYVHdlZWRlbGlqbnMsIG5hIHBsYXRpbnVtJwEGdmVsZGVu" +
                    "CGVydmFyaW5nAiEBBnZlbGRlbg9hYW5kYWNodHNwdW50ZW4BAQDL3taTCBkGhMve1pMIIBdlcnZhcmluZyBpbiBkZSBwcmFrdGlq" +
                    "a6jL3taTCBoBdxdMZXQgb3AgZGUgc3RhcnRjcml0ZXJpYcTL3taTCCDL3taTCCEIQmVwZXJrdGUBy97WkwgBGgc=",
            )

        private val LATE = bytes("AAHL3taTCAEbBg==")
    }
}
