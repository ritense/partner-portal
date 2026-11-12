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

endpoint GetCurrentUser GET /api/v1/me -> {
    200 -> CurrentUserDto
    500 -> ErrorResponseDto
}

endpoint GetCases GET /api/v1/cases ?{soort: String?, status: String?, onlyOpenTasks: Boolean?, q: String?} -> {
    200 -> CaseListDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
