-- A version is an immutable snapshot somebody chose to make, and the only part of a live document
-- that reaches the system of record. The bytes of it are not here: the browser serializes the
-- editor to HTML, the portal registers that HTML with Valtimo exactly as it registers an upload,
-- and the case gets another file. What this table owns is the pairing — which snapshot is which
-- version of which live document — because Valtimo has no concept of a version at any release.
--
-- One integer per commit, displayed `1.0`, `2.0`. The prototype's `2.1` and `0.2` are not
-- reproduced: a minor part that ticked on a background checkpoint would be a number moving under
-- a reader while somebody else types, and there is no save button for it to count.

CREATE TABLE pp_document_version (
    id                  UUID PRIMARY KEY,
    document_id         UUID         NOT NULL REFERENCES pp_document (id),
    version             INT          NOT NULL,
    -- The snapshot as Valtimo now holds it. It is a file on the case like any other, which is
    -- what makes a committed version visible on the Valtimo side too — and what lets the editor
    -- read an old version back through the download endpoint that already exists.
    valtimo_resource_id VARCHAR(64)  NOT NULL,
    -- The committing partner, under their own token: a lapsed user's commit is refused by
    -- Valtimo's PBAC before it ever gets this far, which is the backstop the socket's periodic
    -- re-check leans on.
    created_by          VARCHAR(255) NOT NULL,
    created_on          TIMESTAMPTZ  NOT NULL,
    -- The counter is enforced rather than advisory. Two people pressing `Versie vastleggen` in
    -- the same second both compute the same next number; this is what stops both from keeping it.
    CONSTRAINT uq_pp_document_version UNIQUE (document_id, version)
);

CREATE INDEX idx_pp_document_version_document ON pp_document_version (document_id, version);

-- 0 means "never committed", which the Documenten tab renders as `concept`. Denormalized from
-- MAX(version) above on purpose: the list reads it once per case, and the conditional UPDATE on
-- this column is what settles a race between two commits.
ALTER TABLE pp_document ADD COLUMN committed_version INT NOT NULL DEFAULT 0;
