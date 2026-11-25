type CurrentUserDto {
    username: String,
    displayName: String,
    organisation: String?
}

type CaseStatusDto {
    key: String,
    title: String,
    color: String
}

type CaseRowDto {
    id: String,
    naam: String,
    zaaknummer: String,
    soort: String,
    status: CaseStatusDto?,
    openTaskCount: Integer,
    bijgewerkt: String
}

type CaseListDto {
    rows: CaseRowDto[],
    soortOptions: String[],
    statusOptions: CaseStatusDto[],
    openTaskTotal: Integer,
    totalCount: Integer
}

type CaseTabDto {
    key: String,
    name: String,
    tabType: String,
    contentKey: String,
    showTasks: Boolean
}

type ParticipantDto {
    username: String,
    organisation: String,
    role: String
}

/*
 One case's identity, as both halves of the detail screen need it: `tabs` drives the tab bar
 (Valtimo's own case-tab configuration, filtered by the caller's CaseTab view permission) and
 `participants` the Betrokken line. They were two endpoints on two branches and are one here —
 the screen makes one call.
*/
type CaseDetailDto {
    id: String,
    naam: String,
    zaaknummer: String,
    soort: String,
    status: CaseStatusDto?,
    bijgewerkt: String,
    participants: ParticipantDto[],
    tabs: CaseTabDto[]
}

endpoint GetCurrentUser GET /api/v1/me -> {
    200 -> CurrentUserDto
    500 -> ErrorResponseDto
}

endpoint GetCases GET /api/v1/cases ?{soort: String?, status: String?, onlyOpenTasks: Boolean?, q: String?} -> {
    200 -> CaseListDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

type CaseWidgetDto {
    key: String,
    widgetType: String,
    title: String,
    width: Integer,
    color: String,
    highContrast: Boolean,
    icon: String?,
    isCompact: Boolean?,
    properties: String,
    data: String,
    dataError: Boolean?
}

type CaseWidgetTabDto {
    key: String,
    widgets: CaseWidgetDto[]
}

/*
 `caseId`, not `id`: every other case-scoped endpoint in the contract (documents, sessions)
 already spells it that way, and the generated handlers read `request.path.<name>`.

 404, not 403, for a case the caller may not see — the neutral answer that never confirms a
 case's existence. 403 stays in the arms because a refusal from Valtimo itself is passed
 straight through by AppExceptionHandler.
*/
endpoint GetCase GET /api/v1/cases/{caseId: String} -> {
    200 -> CaseDetailDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

endpoint GetCaseWidgetTab GET /api/v1/cases/{caseId: String}/widget-tabs/{tabKey: String} -> {
    200 -> CaseWidgetTabDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
