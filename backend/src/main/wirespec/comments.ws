/*
 Opmerkingen: the flat thread that hangs off a live document.

 This is the first code in the repository to write to `pp_thread` / `pp_message` /
 `pp_read_state`, which have been created and empty since the baseline migration — the commit
 that added them said they exist "so the database wiring is provable now rather than on the day
 messaging lands".

 The shape is deliberately the simplest one that matches what was drawn: comments are
 document-level and chronological, with no highlighted range in the body and no anchor into the
 text. That is what keeps the whole feature inside already-designed schema, and it is also what
 avoids an orphan state machine — an anchored comment has to decide what it means once the
 paragraph it pointed at has been rewritten by somebody else, and a CRDT makes that question
 permanent rather than occasional.

 `@organisatie` is plain text in `body`. The server stores it, counts nothing and notifies
 nobody; the browser renders it against the case's own `Betrokken:` organisations. A mention is
 therefore exactly as reliable as the sentence around it, which is honest for this slice.

 Field notes, because Wirespec has no per-field comment syntax:
   author            the author's username — what Valtimo's `$.participants` rule matches on
   authorLabel       `j.jansen@farmabv.nl` rendered as `J. Jansen`, as the app names people
   committedVersion  the version the document had reached when this was written, for the
                     `Bij versie 1.0:` prefix. Absent on a comment written against the concept
   unreadCount       messages by somebody else since this reader's last-read marker. It drives
                     the badge on the collapsed panel, and is the reason pp_read_state exists
*/

type DocumentCommentDto {
    id: String,
    author: String,
    authorLabel: String,
    body: String,
    createdOn: String,
    committedVersion: Integer?
}

type DocumentCommentListDto {
    comments: DocumentCommentDto[],
    unreadCount: Integer
}

type PostCommentRequestDto {
    body: String
}

type CommentReadStateDto {
    unreadCount: Integer
}

endpoint ListDocumentComments GET /api/v1/documents/{documentId: String}/comments -> {
    200 -> DocumentCommentListDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

endpoint PostDocumentComment POST PostCommentRequestDto /api/v1/documents/{documentId: String}/comments -> {
    201 -> DocumentCommentDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

endpoint MarkDocumentCommentsRead POST /api/v1/documents/{documentId: String}/comments/read -> {
    200 -> CommentReadStateDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
