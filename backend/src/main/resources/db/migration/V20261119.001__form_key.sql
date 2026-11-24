-- A case can carry several form tabs, each named by the `<tab>` of its form tasks
-- (`form-<tab>-<sectie>`). Compartment keys only have to be unique within one form, and
-- vaststellen is per form, so both tables gain that key. Existing rows are Risicoduiding's.

ALTER TABLE pp_room ADD COLUMN form_key VARCHAR(64);
UPDATE pp_room SET form_key = 'risicoduiding' WHERE kind = 'compartment';

DROP INDEX uq_pp_room_case_compartment;
CREATE UNIQUE INDEX uq_pp_room_case_form_compartment
    ON pp_room (case_id, form_key, compartment_key) WHERE compartment_key IS NOT NULL;

ALTER TABLE pp_form ADD COLUMN form_key VARCHAR(64) NOT NULL DEFAULT 'risicoduiding';
ALTER TABLE pp_form ALTER COLUMN form_key DROP DEFAULT;
ALTER TABLE pp_form DROP CONSTRAINT pp_form_pkey;
ALTER TABLE pp_form ADD CONSTRAINT pp_form_pkey PRIMARY KEY (case_id, form_key);
