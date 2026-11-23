/*
 Versions of a live document: the snapshot half of the editor.

 The request body is HTML the *browser* produced, which is the one place the relay's central
 trade-off surfaces in the UI. The server has no CRDT and cannot render a Y.Doc, so it cannot
 serialize the document itself — the editor does it and posts the result. Everything after that
 is the ordinary upload choreography: register the HTML with Valtimo, attach it to the case, and
 the snapshot is a file both systems can see.

 The snapshot's bytes are not read back through here. A committed version is a file on the case,
 so the download endpoint that already exists serves it, with the same two assertions it makes
 for every other file.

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

type CommitVersionRequestDto {
    html: String
}

endpoint ListDocumentVersions GET /api/v1/documents/{documentId: String}/versions -> {
    200 -> DocumentVersionListDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

endpoint CommitDocumentVersion POST CommitVersionRequestDto /api/v1/documents/{documentId: String}/versions -> {
    201 -> DocumentVersionDto
    403 -> ErrorResponseDto
    409 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
