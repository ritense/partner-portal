/*
 The two REST calls that happen around the socket, because the socket itself cannot be in the
 contract at all: Wirespec has a `channel` keyword, but its OpenAPI emitter drops channels
 entirely, so Orval would never see one. The WebSocket is hand-wired on both sides.

 Opening a document is get-or-create: the room is keyed on a portal-local document id, and
 everyone who opens the same file on the same case has to land on the same one.

 The seed claim is the part that cannot be a plain read. The server has no CRDT and cannot build
 the first update itself, so the first client converts the Valtimo file and types it in — and
 "first" has to be decided by one atomic UPDATE, or two simultaneous openers both import and the
 document holds its own contents twice, forever.
*/

type DocumentSessionDto {
    documentId: String,
    seeded: Boolean
}

type DocumentSeedClaimDto {
    documentId: String,
    seededOn: String
}

endpoint OpenDocumentSession POST /api/v1/cases/{caseId: String}/documents/{resourceId: String}/session -> {
    200 -> DocumentSessionDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

endpoint ClaimDocumentSeed POST /api/v1/documents/{documentId: String}/seed-claim -> {
    200 -> DocumentSeedClaimDto
    403 -> ErrorResponseDto
    409 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
