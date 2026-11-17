/*
 The files on a case. Compiled as one module with cases.ws and common.ws — Wirespec has no
 import, so ErrorResponseDto is simply in scope.

 This file used to be caseDetail.ws and also declared `GetCase` and `CaseDetailDto`. Both moved
 into cases.ws when the tab-driven case detail landed there: one module cannot hold two
 definitions of the same name, and the screen wants one call carrying both the tabs and the
 participants. What is left is the documents list, which is its own endpoint and stays its own
 file.

 What is deliberately missing: the download. Wirespec hard-codes `application/json` on every
 request and every response arm and has no content-type syntax at all, so the bytes are served
 by a hand-written @GetMapping in DocumentBinaryController and fetched by hand in
 api/documents.ts. See the Phase 2 notes in the structure outline.
*/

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

endpoint GetCaseDocuments GET /api/v1/cases/{caseId: String}/documents -> {
    200 -> CaseDocumentListDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
