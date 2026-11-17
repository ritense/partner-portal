-- The day messaging landed.
--
-- pp_thread, pp_message and pp_read_state arrived whole in the baseline migration and have been
-- empty ever since, deliberately: the commit that added them said they exist "so the database
-- wiring is provable now rather than on the day messaging lands". Nothing about their shape
-- turned out to be wrong, which is why this migration is two nullable columns rather than a
-- table.
--
-- A thread hangs off a document or off a case. The Opmerkingen panel in the editor is the first
-- kind; the Gesprek tab, when it is built, is the second, and it needs no further schema.

ALTER TABLE pp_thread
    ADD COLUMN document_id UUID REFERENCES pp_document (id);

COMMENT ON COLUMN pp_thread.document_id IS
    'The live document this thread belongs to. NULL is a case-level thread (the Gesprek tab).';

-- One thread per document, enforced rather than assumed, and for the same reason
-- uq_pp_document_case_resource exists: two partners opening the panel at the same moment both
-- find no thread and both insert. Two threads would split the conversation in half with nothing
-- on screen to say so. Partial, so case-level threads (document_id IS NULL) are unconstrained —
-- a case can have several.
CREATE UNIQUE INDEX uq_pp_thread_document ON pp_thread (document_id) WHERE document_id IS NOT NULL;

-- The `Bij versie 1.0:` prefix the prototype draws. It records what the document had reached when
-- the comment was written, not what it is now: a remark about the text as it stood should not
-- silently re-label itself the next time somebody presses `Versie vastleggen`. NULL means the
-- comment was written against the concept, which is every comment until the first commit.
ALTER TABLE pp_message
    ADD COLUMN committed_version INT;

-- Chronological, scoped to one thread — the one query the panel makes.
CREATE INDEX idx_pp_message_thread_created ON pp_message (thread_id, created_on);

-- A column that has been waiting for a meaning since the baseline, and still has none: this
-- slice's comments are text only, because the mockup's panel draws no attachment affordance and
-- a file on a comment is a file on the case by any other name. Saying so here is cheaper than
-- leaving the next reader to guess which id space it draws from.
COMMENT ON COLUMN pp_message.attachment_resource_id IS
    'Unused. Reserved for a Valtimo resource id if comments ever carry files; nothing writes it.';
