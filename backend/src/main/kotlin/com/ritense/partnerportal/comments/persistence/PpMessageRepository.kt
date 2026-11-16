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

import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface PpMessageRepository : JpaRepository<PpMessage, UUID> {
    /**
     * The whole thread, oldest first — the only read the panel makes.
     *
     * Unpaged on purpose: a document-level thread in this portal is a handful of remarks, the
     * panel scrolls rather than pages, and the unread count is derived from the same list, so
     * fetching it whole is one query instead of two plus a cursor. `id` breaks ties, because two
     * comments posted in the same microsecond must still have a stable order on every reader's
     * screen.
     */
    fun findAllByThreadIdOrderByCreatedOnAscIdAsc(threadId: UUID): List<PpMessage>
}
