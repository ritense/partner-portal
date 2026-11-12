-- The PP owns messaging and read state, and nothing else. Case data, participants and
-- documents stay in Valtimo; access to a thread is checked by asking Valtimo for the case.
CREATE TABLE pp_thread (
    id          UUID PRIMARY KEY,
    case_id     UUID        NOT NULL,
    created_on  TIMESTAMPTZ NOT NULL
);

CREATE TABLE pp_message (
    id                     UUID PRIMARY KEY,
    thread_id              UUID        NOT NULL REFERENCES pp_thread (id),
    author                 VARCHAR(255) NOT NULL,
    body                   TEXT        NOT NULL,
    created_on             TIMESTAMPTZ NOT NULL,
    attachment_resource_id UUID
);

CREATE TABLE pp_read_state (
    username             VARCHAR(255) NOT NULL,
    thread_id            UUID         NOT NULL REFERENCES pp_thread (id),
    last_read_message_id UUID,
    PRIMARY KEY (username, thread_id)
);

CREATE INDEX idx_pp_thread_case_id ON pp_thread (case_id);
CREATE INDEX idx_pp_message_thread_id ON pp_message (thread_id);
