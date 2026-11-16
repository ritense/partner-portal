/*
 Everything the case detail screen reads. Compiled as one module with cases.ws and common.ws —
 Wirespec has no import, so CaseStatusDto and ErrorResponseDto are simply in scope.

 What is deliberately missing: the download. Wirespec hard-codes `application/json` on every
 request and every response arm and has no content-type syntax at all, so the bytes are served
 by a hand-written @GetMapping in DocumentBinaryController and fetched by hand in
 api/documents.ts. See the Phase 2 notes in the structure outline.
*/

type ParticipantDto {
    username: String,
    organisation: String,
    role: String
}

type CaseDetailDto {
    id: String,
    naam: String,
    zaaknummer: String,
    soort: String,
    status: CaseStatusDto?,
    participants: ParticipantDto[],
    bijgewerkt: String
}

type CaseDocumentDto {
    resourceId: String,
    naam: String,
    editable: Boolean,
    versie: String,
    gewijzigdDoor: String,
    datum: String
}

type CaseDocumentListDto {
    documents: CaseDocumentDto[]
}

endpoint GetCase GET /api/v1/cases/{caseId: String} -> {
    200 -> CaseDetailDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

endpoint GetCaseDocuments GET /api/v1/cases/{caseId: String}/documents -> {
    200 -> CaseDocumentListDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
