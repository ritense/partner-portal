-- Finalisation is the one thing in this feature that happens exactly once.
--
-- Everything else about a form is a toggle: a section is marked ready and unmarked, values are
-- written to Valtimo again and again. Vaststellen is not. It completes the Operaton sectie-* tasks,
-- and an Operaton user task cannot be un-completed — once the inclusive gateway has joined there is
-- no branch left to send back to a party. So this table exists for one column whose transition from
-- NULL has to be settled by the database rather than by a read-then-write:
--
--   UPDATE pp_form SET finalised_on = :on WHERE case_id = :id AND finalised_on IS NULL
--
-- Zero rows updated is the loser of that race, and becomes a 409. The row is created on the first
-- finalise attempt rather than with the case, because a case whose form nobody has tried to
-- finalise has nothing to say here, and the primary key settles two simultaneous creators.
--
-- case_id is the Valtimo document id, as everywhere else in this schema, and is deliberately not a
-- foreign key: the portal owns no case table.

CREATE TABLE pp_form (
    case_id      UUID PRIMARY KEY,
    finalised_on TIMESTAMPTZ,
    finalised_by VARCHAR(255),
    created_by   VARCHAR(255) NOT NULL,
    created_on   TIMESTAMPTZ  NOT NULL
);

COMMENT ON COLUMN pp_form.finalised_on IS
    'When the form was vastgesteld. NULL until then, and never set twice: the UPDATE that sets it '
    'tests for NULL, which is what makes finalisation one-shot under concurrency.';
