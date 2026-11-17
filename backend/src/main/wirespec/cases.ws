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

type CaseDetailDto {
    id: String,
    naam: String,
    zaaknummer: String,
    soort: String,
    status: CaseStatusDto?,
    bijgewerkt: String,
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
    data: String
}

type CaseWidgetTabDto {
    key: String,
    widgets: CaseWidgetDto[]
}

endpoint GetCase GET /api/v1/cases/{id: String} -> {
    200 -> CaseDetailDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

endpoint GetCaseWidgetTab GET /api/v1/cases/{id: String}/widget-tabs/{tabKey: String} -> {
    200 -> CaseWidgetTabDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
