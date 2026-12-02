/*
 Risicoduiding: one form per case, assembled from compartments, each its own Yjs room.

   veldType  `type` is a Wirespec keyword and cannot be a field name — cf. CaseTabDto's `tabType`
   waarden   field key -> value as text, a String because Wirespec has no map type
   access    `write`, `read` or `none`; a `none` compartment arrives with no velden and no waarden
   baseline  base64 of the room's full `Y.encodeStateAsUpdate`, never a diff
   extensies a `bestanden` field's accepted extensions, without the dot; empty accepts anything
*/

type FormKolomDto {
    key: String,
    label: String,
    kolomType: String
}

type FormOptieDto {
    waarde: String,
    label: String
}

type FormVeldDto {
    key: String,
    label: String,
    veldType: String,
    pointer: String,
    kolommen: FormKolomDto[],
    extensies: String[],
    opties: FormOptieDto[]
}

type FormCompartmentDto {
    key: String,
    titel: String,
    roomId: String,
    access: String,
    eigenaar: String?,
    seeded: Boolean,
    velden: FormVeldDto[],
    waarden: String,
    readyOn: String?,
    readyDoor: String?,
    opmerkingen: Integer,
    ongelezen: Integer
}

type CaseFormDto {
    compartments: FormCompartmentDto[],
    finalisedOn: String?,
    finalisedDoor: String?,
    mayFinalise: Boolean
}

/* The values come from the caller because the backend has no CRDT and will not grow one. */
type SectionValuesDto {
    waarden: String,
    baseline: String
}

type CompartmentStateDto {
    key: String,
    waarden: String,
    baseline: String
}

type FinaliseFormDto {
    compartments: CompartmentStateDto[]
}

endpoint GetCaseForm GET /api/v1/cases/{caseId: String}/forms/{formKey: String} -> {
    200 -> CaseFormDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

/* A toggle, not a transition: marking an already-ready section is a 200, not a 409. */
endpoint MarkSectionReady POST SectionValuesDto /api/v1/cases/{caseId: String}/forms/{formKey: String}/sections/{sectionKey: String}/ready -> {
    200 -> FormCompartmentDto
    400 -> ErrorResponseDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

endpoint WithdrawSectionReady DELETE /api/v1/cases/{caseId: String}/forms/{formKey: String}/sections/{sectionKey: String}/ready -> {
    200 -> FormCompartmentDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

/*
 The one irreversible action. The 409 is both "a section is not ready" and "somebody already
 finalised this": the caller's answer to either is to refetch and look.
*/
endpoint FinaliseForm POST FinaliseFormDto /api/v1/cases/{caseId: String}/forms/{formKey: String}/finalise -> {
    200 -> CaseFormDto
    400 -> ErrorResponseDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    409 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
