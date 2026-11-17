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
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * One comment, with nothing pointing into the document. That absence is the design: a flat
 * chronological list means a comment never has to decide what it means after somebody else
 * rewrote the paragraph it was about, which against a CRDT would be a permanent question.
 *
 * `@organisatie` lives in [body] as plain text; the browser renders it against the case's own
 * participating organisations.
 */
@Entity
@Table(name = "pp_message")
class PpMessage(
    @Id
    @Column(name = "id", nullable = false)
    val id: UUID,
    @Column(name = "thread_id", nullable = false)
    val threadId: UUID,
    /** The author's username, not their `sub` — see [com.ritense.partnerportal.config.CurrentUser]. */
    @Column(name = "author", nullable = false)
    val author: String,
    @Column(name = "body", nullable = false)
    val body: String,
    @Column(name = "created_on", nullable = false)
    val createdOn: Instant,
    /**
     * What the document had reached when this was written, for the `Bij versie 1.0:` prefix.
     * Recorded at write time rather than read time, so a remark about the text as it stood does
     * not re-label itself the next time somebody commits.
     */
    @Column(name = "committed_version")
    val committedVersion: Int? = null,
    /** Unused. The baseline migration's column, kept so it and the entity do not disagree. */
    @Column(name = "attachment_resource_id")
    val attachmentResourceId: UUID? = null,
)
