-- The day a thread stopped being about a document.
--
-- pp_document became pp_room in V20261117.001, and pp_thread's foreign key followed it there
-- silently — the column still said `document_id` while pointing at a table that also holds form
-- compartments. That rename was deferred then because the relay's whole vocabulary is `documentId`
-- and nothing was gained by churning it. Discussion per compartment is what finally earns it: a
-- thread now hangs off a room of either kind, and "may this user read this thread" becomes "is this
-- user in that room", which is the same question the relay already answers for the values.
--
-- field_key arrives with the rename rather than in a second migration, and nothing writes it yet.
-- The argument that kept document comments unanchored does not hold for a form: a comment on a
-- paragraph cannot survive somebody rewriting it, but /rapidReview/risicoprofiel means the same
-- thing after its value changes.

ALTER TABLE pp_thread RENAME COLUMN document_id TO room_id;
ALTER TABLE pp_thread RENAME CONSTRAINT pp_thread_document_id_fkey TO pp_thread_room_id_fkey;

COMMENT ON COLUMN pp_thread.room_id IS
    'The room this thread belongs to — a document being edited or a form compartment. NULL is a '
    'case-level thread (the Gesprek tab).';

ALTER TABLE pp_thread ADD COLUMN field_key VARCHAR(64);

COMMENT ON COLUMN pp_thread.field_key IS
    'Unwritten. Reserved for a form field key, so a remark can hang off one field rather than the '
    'whole compartment; NULL is the compartment-level thread every comment uses today.';

DROP INDEX uq_pp_thread_document;

-- The same race uq_pp_thread_document settled, one key wider: two partners opening a compartment's
-- panel at the same moment both find no thread and both insert. NULLS NOT DISTINCT is what keeps
-- that true for the unanchored thread — without it Postgres would read every NULL field_key as its
-- own value and let the conversation split in two with nothing on screen to say so.
CREATE UNIQUE INDEX uq_pp_thread_room ON pp_thread (room_id, field_key) NULLS NOT DISTINCT
    WHERE room_id IS NOT NULL;
