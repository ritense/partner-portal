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

package com.ritense.partnerportal.comments

import com.ritense.partnerportal.api.generated.endpoint.ListDocumentComments
import com.ritense.partnerportal.api.generated.endpoint.MarkDocumentCommentsRead
import com.ritense.partnerportal.api.generated.endpoint.PostDocumentComment
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

interface CommentApi :
    ListDocumentComments.Handler,
    PostDocumentComment.Handler,
    MarkDocumentCommentsRead.Handler

/**
 * The Opmerkingen panel's three calls. All of them fit the contract — a comment is text in a JSON
 * field, which is the one thing Wirespec's hard-coded `application/json` is exactly right for.
 *
 * The read marker is a POST with an empty request body and a small response rather than a 204,
 * because the panel uses what comes back to clear its own badge without a second round trip.
 */
@RestController
class CommentController(
    private val comments: CommentService,
) : CommentApi {
    override suspend fun listDocumentComments(request: ListDocumentComments.Request): ListDocumentComments.Response<*> =
        ListDocumentComments.Response200(body = comments.list(documentId(request.path.documentId)))

    override suspend fun postDocumentComment(request: PostDocumentComment.Request): PostDocumentComment.Response<*> =
        PostDocumentComment.Response201(
            body = comments.post(documentId(request.path.documentId), request.body.body),
        )

    override suspend fun markDocumentCommentsRead(request: MarkDocumentCommentsRead.Request): MarkDocumentCommentsRead.Response<*> =
        MarkDocumentCommentsRead.Response200(body = comments.markRead(documentId(request.path.documentId)))

    /** A document id that is not a UUID names no document, which is the same answer as a refusal. */
    private fun documentId(raw: String): UUID =
        runCatching { UUID.fromString(raw) }
            .getOrElse { throw AccessDeniedException("Document $raw does not exist") }
}
