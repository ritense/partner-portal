/*
 Collaborative forms: a case carries one or more (Risicoduiding, Reviewronde, ...), each keyed by
 `formKey` and assembled from compartments, each its own Yjs room.

   veldType  `type` is a Wirespec keyword and cannot be a field name — cf. CaseTabDto's `tabType`
   waarden   field key -> value as text, a String because Wirespec has no map type
   access    `write`, `read`, `wait` or `none`. `wait` is the owner of a section in a sequential
             form whose turn has not come (an earlier section is not ready yet): like `none`, it
             arrives with no velden and no waarden, and its room may not be joined
   baseline  base64 of the room's full `Y.encodeStateAsUpdate`, never a diff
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

/*
   instance  which round of the form this is: `""` for a form without rounds, null when the form
             runs in rounds and none is running now — then `compartments` is empty
   closed    vastgesteld, or no open Valtimo task for this form: nobody writes in it any more
*/
type CaseFormDto {
    key: String,
    titel: String,
    instance: String?,
    compartments: FormCompartmentDto[],
    finalisedOn: String?,
    finalisedDoor: String?,
    closed: Boolean,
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

/* An unknown formKey is the same neutral 404 as a case the caller may not see. */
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
 The one irreversible action, per round of the form. The 409 is "a section is not ready",
 "somebody already finalised this" and "the form is closed": the caller's answer to each is to
 refetch and look. Completes only the open tasks with this form's task key on this case.
*/
endpoint FinaliseForm POST FinaliseFormDto /api/v1/cases/{caseId: String}/forms/{formKey: String}/finalise -> {
    200 -> CaseFormDto
    400 -> ErrorResponseDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    409 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
