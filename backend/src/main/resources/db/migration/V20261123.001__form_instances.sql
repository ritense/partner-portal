-- The day a case got more than one form, and a form more than one round.
--
-- Until now a case had exactly one collaborative form, the Risicoduiding, so pp_form was keyed on
-- the case alone. A case now carries several forms (each portal form definition has a `key`), and
-- some of them run in rounds — the Reviewronde is held again for every review, and every round is
-- vastgesteld on its own. Finalisation is therefore per (case, form, instance), and the one-shot
-- UPDATE tests all three:
--
--   UPDATE pp_form SET finalised_on = :on
--    WHERE case_id = :id AND form_key = :form AND instance = :instance AND finalised_on IS NULL
--
-- The defaults classify the rows that already exist: every one of them belongs to a
-- Risicoduiding, which has no rounds. They stay, so a row is never ambiguous about either.

ALTER TABLE pp_form ADD COLUMN form_key VARCHAR(64) NOT NULL DEFAULT 'risicoduiding';
ALTER TABLE pp_form ADD COLUMN instance VARCHAR(64) NOT NULL DEFAULT '';

ALTER TABLE pp_form DROP CONSTRAINT pp_form_pkey;
ALTER TABLE pp_form ADD CONSTRAINT pp_form_pkey PRIMARY KEY (case_id, form_key, instance);

COMMENT ON COLUMN pp_form.form_key IS
    'The key of the portal form definition (resources/forms/*.form.json) within the case definition.';
COMMENT ON COLUMN pp_form.instance IS
    'Which round of the form: the value of the definition''s instanceColumn when the form was '
    'vastgesteld, or the empty string for a form without rounds.';

-- A form room's compartment_key is now `<form>/<instance>/<compartment>` — except a Risicoduiding
-- room without an instance, which keeps the bare compartment key every existing room already has.
-- An instance can be as long as 64 characters on its own, so 64 is no longer enough.
ALTER TABLE pp_room ALTER COLUMN compartment_key TYPE VARCHAR(255);

COMMENT ON COLUMN pp_room.compartment_key IS
    'The form compartment this room holds, as <form>/<instance>/<compartment>, or the bare '
    'compartment key for the Risicoduiding (which has no instances). NULL on a document room.';
