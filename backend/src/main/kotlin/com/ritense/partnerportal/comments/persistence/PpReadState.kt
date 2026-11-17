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

package com.ritense.partnerportal.comments.persistence

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.io.Serializable
import java.util.UUID

/**
 * How far one person has read one thread. A marker rather than a counter: "3 unread" would be
 * wrong for everybody else and stale the moment anyone writes, whereas [lastReadMessageId] is a
 * fact about what this reader saw and the count is derived from it.
 */
@Entity
@Table(name = "pp_read_state")
class PpReadState(
    @EmbeddedId
    val id: Key,
    /** The newest message this reader saw; everything after it, by somebody else, is unread. */
    @Column(name = "last_read_message_id")
    val lastReadMessageId: UUID? = null,
) {
    /** The baseline migration's composite key, `(username, thread_id)`. */
    @Embeddable
    data class Key(
        @Column(name = "username", nullable = false)
        val username: String = "",
        @Column(name = "thread_id", nullable = false)
        val threadId: UUID = ZERO,
    ) : Serializable {
        private companion object {
            /** Only so Kotlin generates the no-arg constructor JPA needs; never a real key. */
            private val ZERO: UUID = UUID(0, 0)

            private const val serialVersionUID: Long = 1L
        }
    }
}
