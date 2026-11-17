/*
 Risicoduiding: one structured form on the case, assembled from compartments.

 A compartment is a group of fields that share an audience, and each one is its own Yjs room on
 the existing relay — so "you may not see these fields" becomes "you are not in this room". The
 typing itself never comes near this contract, because the socket cannot be in it (see
 documentSession.ws); `roomId` is the only link between the two.

 Two field notes, because Wirespec has no per-field comment syntax:
   veldType  `type` is a Wirespec keyword and cannot be a field name, so this is spelled the way
             CaseTabDto says `tabType` and CaseWidgetDto `widgetType`
   waarden   a JSON object of field key -> value, serialised as text: a string per scalar field
             and an array of row objects per `rijen` field. A String for the reason
             CaseWidgetDto.data is one: Wirespec has no map type, and the backend has no reason
             to model the shape
   access    `write`, `read` or `none`. A `none` compartment arrives with no velden and empty
             waarden — it is named and nothing more, and its room is refused at the handshake
   eigenaar  the organisation behind the section's behandelaar, so a compartment nobody here may
             enter still says whose it is
*/

type FormKolomDto {
    key: String,
    label: String
}

type FormVeldDto {
    key: String,
    label: String,
    veldType: String,
    pointer: String,
    kolommen: FormKolomDto[]
}

type FormCompartmentDto {
    key: String,
    titel: String,
    roomId: String,
    access: String,
    eigenaar: String?,
    seeded: Boolean,
    velden: FormVeldDto[],
    waarden: String
}

type CaseFormDto {
    compartments: FormCompartmentDto[]
}

endpoint GetCaseForm GET /api/v1/cases/{caseId: String}/form -> {
    200 -> CaseFormDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
