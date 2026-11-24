/*
 Versions of a live document: the snapshot half of the editor.

 Only the list is here. The commit is a `multipart/form-data` POST on this same path, one method
 along, and it cannot be expressed in this file at all: Wirespec hard-codes `application/json`
 and has no content-type syntax, so the request lands in `DocumentVersionBinaryController`
 beside the generated handler — as the document upload and download already do.

 The bytes in that request are the *browser's*, which is the one place the relay's central
 trade-off surfaces in the UI. The server has no CRDT and cannot render a Y.Doc, so it cannot
 serialize the document itself — the editor does it, converts it back to the document's own file
 type, and posts the result. Everything after that is the ordinary upload choreography: register
 the bytes with Valtimo, attach them to the case, and the snapshot is a file both systems see.

 The snapshot's bytes are not read back through here either. A committed version is a file on the
 case, so the download endpoint that already exists serves it, with the same two assertions it
 makes for every other file.

 `fileName` is the snapshot's own name in Valtimo, not the live document's. It is the only thing
 that describes every version uniformly: a version committed before the portal kept a document's
 type is an `.html` file sitting on a `.docx` document, so the reader has to be told what the
 file it is about to fetch actually is. An empty name means the resource is no longer on the
 case, which the download would refuse anyway.
*/

type DocumentVersionDto {
    version: Integer,
    resourceId: String,
    fileName: String,
    createdBy: String,
    createdOn: String
}

type DocumentVersionListDto {
    versions: DocumentVersionDto[]
}

endpoint ListDocumentVersions GET /api/v1/documents/{documentId: String}/versions -> {
    200 -> DocumentVersionListDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
