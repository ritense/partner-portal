-- The day a room stopped having to be a file.
--
-- A collaborative form is split into compartments, each of which is a group of fields that share
-- an audience, and each of those is its own Yjs room — because "you may not see these fields" is
-- then "you are not in this room", which the relay already enforces without reading a byte. What
-- a compartment room needs is everything pp_document already was, minus the one thing it cannot
-- have: a Valtimo file behind it. Its values live in the case document's JSON, written there when
-- a section is marked ready, and there is no `relatedFiles` entry to point at in the meantime.
--
-- So the table is generalised rather than duplicated. The relay, the room registry, the
-- re-authorizer, the seed claim and the comment thread all key on one opaque room id already;
-- giving them one table to key on keeps it that way, and pp_doc_update / pp_document_version /
-- pp_thread keep their foreign keys across the rename untouched.
--
-- Those three keep their `document_id` column names too. The relay's whole vocabulary — the
-- WebSocket path /ws/documents/{id}, DocumentRoomRegistry, ATTR_DOCUMENT_ID — is `documentId`,
-- and renaming the column would ripple through all of it for no behavioural gain.

ALTER TABLE pp_document RENAME TO pp_room;
ALTER TABLE pp_room RENAME CONSTRAINT pp_document_pkey TO pp_room_pkey;

-- 'document' | 'compartment'. Defaulted so the existing rows — all of them files — classify
-- themselves, then undefaulted so every future insert has to say which kind it is.
ALTER TABLE pp_room ADD COLUMN kind VARCHAR(32) NOT NULL DEFAULT 'document';
ALTER TABLE pp_room ALTER COLUMN kind DROP DEFAULT;

COMMENT ON COLUMN pp_room.kind IS
    'document = one Valtimo file being edited; compartment = one group of form fields.';

-- Which compartment of the case's form this room holds. NULL on a document room.
ALTER TABLE pp_room ADD COLUMN compartment_key VARCHAR(64);

-- NULL on a compartment room: there is no file. The uniqueness this column carried moves to a
-- partial index below, which is the only way to keep it once the column can be absent.
ALTER TABLE pp_room ALTER COLUMN valtimo_resource_id DROP NOT NULL;

ALTER TABLE pp_room DROP CONSTRAINT uq_pp_document_case_resource;

-- One room per file, as before. Partial because a case now holds rows with no file at all, and a
-- plain unique constraint would treat each of those NULLs as distinct anyway — stating the
-- restriction is what makes the intent readable rather than accidental. The precedent is
-- uq_pp_thread_document in V20261116.003.
CREATE UNIQUE INDEX uq_pp_room_case_resource
    ON pp_room (case_id, valtimo_resource_id) WHERE valtimo_resource_id IS NOT NULL;

-- One room per compartment, and this is what settles the get-or-create race for it: two partners
-- opening the Risicoduiding tab at the same moment both find no row and both insert, and two room
-- ids for one compartment would be two CRDT logs — two people typing into the same section and
-- never seeing each other.
CREATE UNIQUE INDEX uq_pp_room_case_compartment
    ON pp_room (case_id, compartment_key) WHERE compartment_key IS NOT NULL;
