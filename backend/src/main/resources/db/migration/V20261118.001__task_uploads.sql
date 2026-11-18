-- Files staged for a task's form, waiting for its submit.
--
-- Valtimo stores no owner on a registered resource and lets any user resolve any resource id, and
-- a form submission attaches whatever `data.resourceId` it is given to the case. Without this
-- table a partner who learned another case's file id could submit it on their own task, have it
-- attached to their case and download it from the Documenten tab. So the upload records what it
-- staged, for which task and for whom, and the submit attaches nothing else.
--
-- task_id is Valtimo's (Operaton's) task id, which is a string, not a UUID. Rows are deleted once
-- the task is submitted; rows for a task never submitted are as inert as the resource they name.
CREATE TABLE pp_task_upload (
    resource_id UUID        PRIMARY KEY,
    task_id     TEXT        NOT NULL,
    username    TEXT        NOT NULL,
    created_on  TIMESTAMPTZ NOT NULL
);

CREATE INDEX ix_pp_task_upload_task_user ON pp_task_upload (task_id, username);
