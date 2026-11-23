/*
 The task lists: Mijn taken and the Taken tab of one case.

 Open rows come from Valtimo's task lists. Afgerond rows come from the case audit, the only
 record of a finished task a partner may read: it names the task, who completed it and when —
 no task id, no team, no deadline — so those fields are null on an afgerond row.

 formKey   the collaborative form this task is for (its task key is the form's), or null
 formTab   the case tab that form is drawn on, for a link from the task to the form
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
    formKey: String?,
    formTab: String?,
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

/*
 One open task with its prefilled form, as a JSON string forwarded unchanged. `readOnly` when the
 caller may not submit it (not theirs, or another team's task on their case).

 Found through Valtimo's own task list rather than its single-task endpoint, which answers 200,
 403 or 204 depending on why a task is out of reach: absent from the list is one neutral 404.
*/
type TaskDetailDto {
    task: TaskRowDto,
    formDefinition: String?,
    readOnly: Boolean
}

endpoint GetTask GET /api/v1/tasks/{taskId: String} -> {
    200 -> TaskDetailDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

/*
 Claims the task for the caller. There is no body on purpose: Valtimo lets a team member assign a
 team task to anyone, so the portal never takes an assignee from the browser — it always sends
 the caller's own Keycloak subject. A task someone else already holds is a 409, never reassigned.
*/
endpoint ClaimTask POST /api/v1/tasks/{taskId: String}/claim -> {
    200 -> TaskDetailDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    409 -> ErrorResponseDto
    500 -> ErrorResponseDto
}

/* The form's data as a JSON object, in a string: Wirespec carries free-form JSON that way. */
type SubmitTaskRequestDto {
    data: String
}

type TaskSubmittedDto {
    caseId: String
}

/*
 Completes the caller's own task. Only the keys of the task's own form are forwarded, and a file
 value may only name a file the caller uploaded for this task. 409 when the task is not theirs
 (yet); 422 when Valtimo refuses the submission.
*/
endpoint SubmitTask POST SubmitTaskRequestDto /api/v1/tasks/{taskId: String}/submission -> {
    200 -> TaskSubmittedDto
    400 -> ErrorResponseDto
    403 -> ErrorResponseDto
    404 -> ErrorResponseDto
    409 -> ErrorResponseDto
    422 -> ErrorResponseDto
    500 -> ErrorResponseDto
}
