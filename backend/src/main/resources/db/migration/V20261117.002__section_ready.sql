-- "Gereed" is a signal, not a state transition.
--
-- A party marking their section ready is saying "we are done for now", and the form is finished
-- only when the Pakketinstituut finalises the whole of it. So this flag is set and cleared as often
-- as the parties need: it is an ordinary UPDATE with no conditional WHERE and no uniqueness to
-- defend, unlike seeded_on and committed_version beside it. Setting an already-ready section is a
-- 200, not a conflict.
--
-- It lives on pp_room rather than in a table of its own because pp_room already holds exactly one
-- row per (case, compartment) with exactly this lifecycle; a second table would carry the same key
-- and the same emptiness. Both columns stay NULL on a document room, which has no ready about it.
--
-- What the flag means is checked against the values every time: the browser clears it on the first
-- edit after it was set, so it can never come to describe values that have since moved.

ALTER TABLE pp_room ADD COLUMN ready_on TIMESTAMPTZ;
ALTER TABLE pp_room ADD COLUMN ready_by VARCHAR(255);

COMMENT ON COLUMN pp_room.ready_on IS
    'When this compartment was last marked ready. NULL on a document room and on an unready one.';
