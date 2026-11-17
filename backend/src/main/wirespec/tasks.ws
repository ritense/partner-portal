/*
 The task lists: Mijn taken and the Taken tab of one case.

 Open rows come from Valtimo's task lists. Afgerond rows come from the case audit, the only
 record of a finished task a partner may read: it names the task, who completed it and when —
 no task id, no team, no deadline — so those fields are null on an afgerond row.
*/

type TaskCaseDto {
    id: String,
    naam: String,
    zaaknummer: String,
    soort: String
}

type TaskRowDto {
    id: String?,
    naam: String,
    beschrijving: String?,
    status: String,
    dossier: TaskCaseDto,
    voor: String?,
    uiterlijk: String?,
    verlopen: Boolean,
    assignee: String?,
    canClaim: Boolean,
    canSubmit: Boolean,
    afgerondOp: String?,
    afgerondDoor: String?
}

type TaskListDto {
    rows: TaskRowDto[],
    soortOptions: String[],
    voorOptions: String[],
    openCount: Integer,
    totalCount: Integer
}

type CaseTasksDto {
    open: TaskRowDto[],
    afgerond: TaskRowDto[]
}

/* `status` is `open` or `afgerond`; absent means both. */
endpoint GetTasks GET /api/v1/tasks ?{status: String?, soort: String?, voor: String?, q: String?} -> {
    200 -> TaskListDto
    400 -> ErrorResponseDto
    403 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

/* A case the caller may not see is a neutral 404, as for GetCase. */
endpoint GetCaseTasks GET /api/v1/cases/{caseId: String}/tasks -> {
    200 -> CaseTasksDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
