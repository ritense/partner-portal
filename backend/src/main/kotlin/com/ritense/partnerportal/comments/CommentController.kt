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

import com.ritense.partnerportal.api.generated.endpoint.ListRoomComments
import com.ritense.partnerportal.api.generated.endpoint.MarkRoomCommentsRead
import com.ritense.partnerportal.api.generated.endpoint.PostRoomComment
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

interface CommentApi :
    ListRoomComments.Handler,
    PostRoomComment.Handler,
    MarkRoomCommentsRead.Handler

/**
 * The Opmerkingen panel's three calls. The read marker answers with a body rather than a 204
 * because the panel uses what comes back to clear its badge without a second round trip.
 */
@RestController
class CommentController(
    private val comments: CommentService,
) : CommentApi {
    override suspend fun listRoomComments(request: ListRoomComments.Request): ListRoomComments.Response<*> =
        ListRoomComments.Response200(body = comments.list(roomId(request.path.roomId)))

    override suspend fun postRoomComment(request: PostRoomComment.Request): PostRoomComment.Response<*> =
        PostRoomComment.Response201(
            body = comments.post(roomId(request.path.roomId), request.body.body),
        )

    override suspend fun markRoomCommentsRead(request: MarkRoomCommentsRead.Request): MarkRoomCommentsRead.Response<*> =
        MarkRoomCommentsRead.Response200(body = comments.markRead(roomId(request.path.roomId)))

    /** A room id that is not a UUID names no room, which is the same answer as a refusal. */
    private fun roomId(raw: String): UUID =
        runCatching { UUID.fromString(raw) }
            .getOrElse { throw AccessDeniedException("Room $raw does not exist") }
}
