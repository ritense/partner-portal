-- The live working copy, and nothing else. The baseline migration's line still holds: the bytes,
-- the filenames and the case metadata are Valtimo's. What the portal owns is the one thing Valtimo
-- has no answer for at any version — a CRDT document several people type into at once.
--
-- pp_doc_update is opaque to this database and to this backend. A row is a Yjs update: a binary
-- the server never parses, appends in arrival order, and replays verbatim to the next client that
-- asks. Only a Yjs client can turn the log back into a document, which is exactly why a Kotlin
-- backend can host this at all.

CREATE TABLE pp_document (
    id                  UUID PRIMARY KEY,
    case_id             UUID         NOT NULL,
    -- The Valtimo resource this editing session is for. A string, not a UUID: `relatedFiles`
    -- hands back ids as strings and the portal never parses them.
    valtimo_resource_id VARCHAR(64)  NOT NULL,
    -- The atomic claim on importing the Valtimo file into an empty document. NULL means nobody
    -- has imported it yet; the first client to win `UPDATE ... WHERE seeded_on IS NULL` does the
    -- mammoth conversion, and everyone else leaves it alone. Without this, two people opening a
    -- .docx at the same moment both import it and the document ends up with two copies.
    seeded_on           TIMESTAMPTZ,
    created_by          VARCHAR(255) NOT NULL,
    created_on          TIMESTAMPTZ  NOT NULL,
    updated_by          VARCHAR(255),
    updated_on          TIMESTAMPTZ,
    -- One live session per file, enforced in SQL rather than by a read-then-write in Kotlin:
    -- get-or-create races, and this is what makes the loser's insert fail instead of succeed.
    CONSTRAINT uq_pp_document_case_resource UNIQUE (case_id, valtimo_resource_id)
);

CREATE TABLE pp_doc_update (
    seq         BIGSERIAL PRIMARY KEY,
    document_id UUID        NOT NULL REFERENCES pp_document (id),
    payload     BYTEA       NOT NULL,
    created_on  TIMESTAMPTZ NOT NULL
);

-- Every read of this table is "the whole log for one document, in order", which is the one query
-- syncStep1 makes and the one a future compaction job would make.
CREATE INDEX idx_pp_doc_update_document_seq ON pp_doc_update (document_id, seq);
