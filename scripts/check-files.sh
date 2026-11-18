#!/usr/bin/env bash
#
# The acceptance test for "Valtimo holds this case's files", in one command.
#
# It proves the claim the document feature rests on: a file registered through Valtimo's generic
# resource API and attached to a case shows up in that case's `relatedFiles` for *every*
# participant and for nobody else — the same registry on both sides, demonstrated rather than
# asserted. It also pins the two facts the rest of the slice is built on and that a Valtimo
# upgrade could quietly change: that pre-signed-URL upload is the working mechanism (and temp-id
# registration is not), and what a `relatedFiles` entry's field names actually are.
#
# This one talks to Valtimo directly rather than through the portal, with direct-access-grant
# tokens the way valtimo-bootstrap/bootstrap.sh does — the portal has no file endpoints yet, and
# what is under test here is Valtimo's own PBAC against a partner's own identity. The browser
# never gets a token like this; scripts/smoke.sh is the script that drives the real login flow.
#
# Usage:  ./scripts/check-files.sh
#         VALTIMO_URL=http://host:8080 KEYCLOAK_URL=http://host:8081/auth ./scripts/check-files.sh
set -euo pipefail
cd "$(dirname "$0")/.."   # the seeded files are compared against their source in the repo

KEYCLOAK="${KEYCLOAK_URL:-http://localhost:8081/auth}"
VALTIMO="${VALTIMO_URL:-http://localhost:8080}"

# The object store, addressed exactly as Valtimo addresses it. Pre-signed URLs are used verbatim
# — SigV4 covers the Host header, so re-pointing one at localhost makes it a 403 — and only the
# TCP connection is redirected when the compose service name does not resolve, which is the case
# whenever this runs from a laptop rather than from inside the network. Note what is *not* here:
# any bucket credential. Nothing this script does needs one.
OBJECT_STORE="${OBJECT_STORE_URL:-http://object-store:9000}"
read -r store_host store_port <<<"$(python3 -c 'import sys
from urllib.parse import urlsplit
u = urlsplit(sys.argv[1]); print(u.hostname, u.port or 80)' "$OBJECT_STORE")"
store_curl=(curl)
if ! python3 -c 'import socket,sys; socket.getaddrinfo(sys.argv[1], None)' "$store_host" \
     > /dev/null 2>&1; then
    store_curl=(curl --resolve "$store_host:$store_port:127.0.0.1")
fi

# The seeded case every assertion runs against, and the one persona who is not on it.
# seed/01-velatrimab-nsclc.json lists jansen, de Vries and Bakker — Willems is on the other two.
CASE_NAME="Velatrimab"
MEMBER=j.jansen@farmabv.nl
OTHER_MEMBER=m.devries@neurologie.nl
OUTSIDER=p.willems@hoofdpijnvereniging.nl

failures=0
work_dir=$(mktemp -d)
trap 'rm -rf "$work_dir"' EXIT

pass() { echo "✓ $1"; }
fail() { echo "✗ $1"; failures=$((failures + 1)); }

token() {
    curl -fsS -d client_id=valtimo-console -d grant_type=password \
         -d "username=$1" -d "password=$2" \
         "$KEYCLOAK/realms/valtimo/protocol/openid-connect/token" \
      | python3 -c 'import sys,json;print(json.load(sys.stdin)["access_token"])'
}

# as <token> <curl args...>  — body on stdout.
as() { local t=$1; shift; curl -sS -H "Authorization: Bearer $t" "$@"; }
# status <token> <method> <path> [curl args...]  — HTTP status on stdout, body discarded.
status() {
    local t=$1 method=$2 path=$3; shift 3
    curl -sS -o /dev/null -w '%{http_code}' -X "$method" -H "Authorization: Bearer $t" \
         "$@" "$VALTIMO$path"
}

# upload <token> <local path> <display name>  — prints the new resource id.
# Mechanism B: Valtimo mints the key and signs a PUT, the caller puts the bytes, Valtimo
# registers the object that is now there. Nobody but Valtimo holds bucket credentials.
upload() {
    local t=$1 path=$2 name=$3 signed key size
    size=$(wc -c < "$path" | tr -d ' ')
    signed=$(as "$t" "$VALTIMO/api/v1/resource/pre-signed-url/$(
        python3 -c 'import sys,urllib.parse;print(urllib.parse.quote(sys.argv[1]))' "$name")")
    # Verbatim — not one character of the URL may change, or the signature stops matching.
    "${store_curl[@]}" -fsS -X PUT --data-binary @"$path" "$signed" -o /dev/null
    key=$(python3 -c 'import sys
from urllib.parse import urlsplit, unquote
print(unquote(urlsplit(sys.argv[1]).path.split("/", 2)[2]))' "$signed")
    as "$t" -X PUT -H 'Content-Type: application/json' \
       -d "$(python3 -c 'import json,sys
print(json.dumps({"key": sys.argv[1], "name": sys.argv[2], "sizeInBytes": int(sys.argv[3])}))' \
            "$key" "$name" "$size")" \
       "$VALTIMO/api/v1/resource" \
      | python3 -c 'import sys,json;print(json.load(sys.stdin)["id"])'
}

# related_files <token> <case id>  — the case's relatedFiles array, as JSON.
related_files() {
    as "$1" "$VALTIMO/api/v1/document/$2" \
      | python3 -c 'import sys,json;print(json.dumps(json.load(sys.stdin)["relatedFiles"]))'
}

# has_file <relatedFiles json> <resource id>
has_file() {
    python3 -c 'import sys,json
sys.exit(0 if any(f["fileId"] == sys.argv[2] for f in json.loads(sys.argv[1])) else 1)' "$1" "$2"
}

echo "Case files check against $VALTIMO"
echo

ADMIN=$(token admin admin)

# ---------------------------------------------------------------------------------------------
# As admin: find the case, round-trip a throwaway file, and print what the portal will have to map
# ---------------------------------------------------------------------------------------------

CASE_ID=$(as "$ADMIN" -X POST -H 'Content-Type: application/json' -d '{}' \
            "$VALTIMO/api/v1/case/tsg-instroom/search?page=0&size=200" \
          | python3 -c 'import sys,json
for c in json.load(sys.stdin)["content"]:
    items = {i["key"]: i["value"] for i in c["items"]}
    if sys.argv[1] in str(items.get("naam", "")):
        print(c["id"]); break' "$CASE_NAME")

if [ -z "$CASE_ID" ]; then
    echo "✗ no seeded case matching '$CASE_NAME' — run ./valtimo-bootstrap/bootstrap.sh first"
    exit 1
fi
pass "seeded case '$CASE_NAME' is $CASE_ID"

# Three seed files, and the demo needs all three: two editable (one of them the document the
# two-browser moment types into, the other proving `Bewerkbaar` is not one special file) and a
# read-only PDF. `-ge` rather than `-eq` because smoke.sh and this script both add files of their
# own, and a stack that has been demonstrated on is not a broken one.
SEEDED=$(related_files "$ADMIN" "$CASE_ID" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)))')
if [ "$SEEDED" -ge 3 ]; then
    pass "the bootstrap attached $SEEDED seed files to it"
else
    fail "expected the bootstrap's seed files on the case, found $SEEDED"
fi

printf 'check-files.sh was here at %s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" > "$work_dir/throwaway.txt"
ADMIN_RID=$(upload "$ADMIN" "$work_dir/throwaway.txt" "check-files throwaway.txt")
ATTACH=$(status "$ADMIN" POST "/api/v1/document/$CASE_ID/resource/$ADMIN_RID" \
                -H 'Content-Type: application/json' -d '{}')
[ "$ATTACH" = "204" ] \
    && pass "admin: pre-signed upload → register → attach ($ADMIN_RID)" \
    || fail "admin: attach returned $ATTACH, expected 204"

ADMIN_FILES=$(related_files "$ADMIN" "$CASE_ID")
has_file "$ADMIN_FILES" "$ADMIN_RID" \
    && pass "admin: the file is in the case's relatedFiles" \
    || fail "admin: the file is missing from relatedFiles"

echo
echo "  the relatedFiles entry the Documenten tab maps, verbatim:"
python3 -c 'import sys,json
for f in json.loads(sys.argv[1]):
    if f["fileId"] == sys.argv[2]:
        print("\n".join("    " + l for l in json.dumps(f, indent=2).splitlines()))' \
    "$ADMIN_FILES" "$ADMIN_RID"
echo

# ---------------------------------------------------------------------------------------------
# The mechanism, pinned. `POST /api/v1/resource/temp` happily takes a multipart upload and hands
# back an id, which makes "stage, then register the id" look like an upload path it is not:
# register derives `extension` from the key and a temp id has none, so this is a 400 — and were
# it ever to pass, register does not check the object exists, so it would store a resource whose
# bytes are in Valtimo's container /tmp and never in the bucket. Asserted so that an upgrade
# which changes it fails here rather than surfacing as an undownloadable file in the portal.
# ---------------------------------------------------------------------------------------------

TEMP_ID=$(as "$ADMIN" -F "file=@$work_dir/throwaway.txt" "$VALTIMO/api/v1/resource/temp" \
          | python3 -c 'import sys,json;print(json.load(sys.stdin)["id"])')
TEMP_REG=$(status "$ADMIN" PUT /api/v1/resource -H 'Content-Type: application/json' \
                  -d "{\"key\":\"$TEMP_ID\",\"name\":\"throwaway.txt\",\"extension\":\"txt\"}")
[ "$TEMP_REG" = "400" ] \
    && pass "mechanism A stays closed: registering a temp id is a $TEMP_REG" \
    || fail "registering a temp id returned $TEMP_REG — mechanism A may now work; re-read Phase 1"

# ---------------------------------------------------------------------------------------------
# As a participant: they see admin's file, and their own upload lands where admin can see it
# ---------------------------------------------------------------------------------------------

MEMBER_TOKEN=$(token "$MEMBER" demo)

MEMBER_STATUS=$(status "$MEMBER_TOKEN" GET "/api/v1/document/$CASE_ID")
[ "$MEMBER_STATUS" = "200" ] \
    && pass "$MEMBER: reads the case ($MEMBER_STATUS)" \
    || fail "$MEMBER: reading the case returned $MEMBER_STATUS, expected 200"

MEMBER_FILES=$(related_files "$MEMBER_TOKEN" "$CASE_ID")
has_file "$MEMBER_FILES" "$ADMIN_RID" \
    && pass "$MEMBER: sees the file admin put on the case" \
    || fail "$MEMBER: admin's file is missing from their relatedFiles"

# Download is a second pre-signed URL, minted by GET /api/v1/resource/{id} — there is no
# byte-serving route on Valtimo (/download is not in s3-resource's security config and 403s for
# everyone, including admin). The seeded .docx is the file the editor feeds to mammoth, so compare
# the bytes rather than the status code.
#
# Matched on the exact filename rather than on the extension: there is more than one .docx on this
# case, `relatedFiles` comes back in no particular order, and "the first .docx" would compare one
# seed file against another's bytes on whichever run the order happened to flip.
SEED_DOCX="valtimo-bootstrap/seed/files/velatrimab-nsclc/Risicoprofiel medicijn X.docx"
DOCX_RID=$(python3 -c 'import sys,json
print(next((f["fileId"] for f in json.loads(sys.argv[1]) if f["fileName"] == sys.argv[2]), ""))' \
           "$MEMBER_FILES" "$(basename "$SEED_DOCX")")
if [ -n "$DOCX_RID" ]; then
    DOCX_URL=$(as "$MEMBER_TOKEN" "$VALTIMO/api/v1/resource/$DOCX_RID" \
               | python3 -c 'import sys,json;print(json.load(sys.stdin)["url"])')
    "${store_curl[@]}" -fsS "$DOCX_URL" -o "$work_dir/downloaded.docx"
    cmp -s "$work_dir/downloaded.docx" "$SEED_DOCX" \
        && pass "$MEMBER: downloads the seeded .docx byte for byte" \
        || fail "$MEMBER: the downloaded .docx differs from $SEED_DOCX"
else
    fail "$(basename "$SEED_DOCX") is not on the case to download"
fi

printf 'uploaded by %s\n' "$MEMBER" > "$work_dir/partner.txt"
MEMBER_RID=$(upload "$MEMBER_TOKEN" "$work_dir/partner.txt" "check-files partner.txt")
MEMBER_ATTACH=$(status "$MEMBER_TOKEN" POST "/api/v1/document/$CASE_ID/resource/$MEMBER_RID" \
                       -H 'Content-Type: application/json' -d '{}')
[ "$MEMBER_ATTACH" = "204" ] \
    && pass "$MEMBER: uploads and attaches their own file ($MEMBER_RID)" \
    || fail "$MEMBER: attach returned $MEMBER_ATTACH, expected 204"

has_file "$(related_files "$ADMIN" "$CASE_ID")" "$MEMBER_RID" \
    && pass "admin sees the partner's file — the registry is the same on both sides" \
    || fail "the partner's file never reached admin's view of the case"

OTHER_TOKEN=$(token "$OTHER_MEMBER" demo)
has_file "$(related_files "$OTHER_TOKEN" "$CASE_ID")" "$MEMBER_RID" \
    && pass "$OTHER_MEMBER: sees it too" \
    || fail "$OTHER_MEMBER: a co-participant cannot see the file"

# Attribution: the Documenten tab's "Laatst gewijzigd door" column reads this field.
AUTHOR=$(python3 -c 'import sys,json
print(next(f["createdBy"] for f in json.loads(sys.argv[1]) if f["fileId"] == sys.argv[2]))' \
         "$(related_files "$ADMIN" "$CASE_ID")" "$MEMBER_RID")
[ "$AUTHOR" = "$MEMBER" ] \
    && pass "createdBy is the uploading partner, not a service account ($AUTHOR)" \
    || fail "createdBy is '$AUTHOR', expected '$MEMBER'"

# ---------------------------------------------------------------------------------------------
# The Risicoduiding write-back, pinned the same way the upload mechanism above is.
#
# Marking a section ready sends Valtimo a *partial* `content` object, and the whole compartment
# design rests on what Valtimo does with it: it diffs that object against the stored content and
# applies only the difference, so a write names exactly the keys it touches. That is what keeps
# one party's section out of another's — and keeps every write off `behandelaar`, which lives in
# the same subtree but is not a form field. Asserted here so a Valtimo upgrade that turned the
# merge back into an overwrite fails in this script rather than by silently emptying a section.
#
# The second fact pinned is the failure shape: a schema violation comes back as **400 with an
# `errors` array in the body**, not as a thrown problem document, which is why the portal reads
# the body rather than trusting the status (see ValtimoFailure).
#
# What is deliberately *not* asserted: the snapshot history. Valtimo does capture one snapshot
# per modification, attributed to the partner who made it — verified against this stack's
# json_schema_document_snapshot table — but `GET /api/v1/document-snapshot` is not mapped in the
# 13.53.0 image at all (500, "No static resource", for a partner and for admin alike), so there
# is no REST assertion to make about it.
# ---------------------------------------------------------------------------------------------

FORM_WIDGET="$VALTIMO/api/v1/document/$CASE_ID/widget-tab/risicoduiding/widget/waarden"

# value <token> <column key>  — one form value, as Valtimo resolves it out of the stored content.
value() {
    as "$1" "$FORM_WIDGET" \
      | python3 -c 'import sys,json;print(json.load(sys.stdin).get(sys.argv[1]) or "")' "$2"
}

# modify <token> <partial content json>  — status on stdout, body in $work_dir/modify.json.
modify() {
    curl -sS -o "$work_dir/modify.json" -w '%{http_code}' -X PUT \
         -H "Authorization: Bearer $1" -H 'Content-Type: application/json' \
         -d "$(python3 -c 'import json,sys
print(json.dumps({"documentId": sys.argv[1], "content": json.loads(sys.argv[2])}))' "$CASE_ID" "$2")" \
         "$VALTIMO/api/v1/document"
}

ORIGINAL=$(value "$MEMBER_TOKEN" farma.plaatsbepaling)
SIBLING=$(value "$MEMBER_TOKEN" farma.levering)
BEHANDELAAR=$(value "$MEMBER_TOKEN" meta.behandelaar.farma)
PROBE="check-files.sh was here at $(date -u '+%H:%M:%SZ')"

WRITE=$(modify "$MEMBER_TOKEN" "$(python3 -c 'import json,sys
print(json.dumps({"secties": {"farma": {"plaatsbepaling": sys.argv[1]}}}))' "$PROBE")")
ERRORS=$(python3 -c 'import json,sys;print(len(json.load(open(sys.argv[1])).get("errors") or []))' \
                 "$work_dir/modify.json")

if [ "$WRITE" = "200" ] && [ "$ERRORS" = "0" ]; then
    pass "$MEMBER: writes one section's values with MODIFY ($WRITE)"
else
    fail "$MEMBER: the partial write returned $WRITE with $ERRORS error(s), expected 200 and none"
fi

if [ "$(value "$MEMBER_TOKEN" farma.plaatsbepaling)" = "$PROBE" ]; then
    pass "the written key holds the new value"
else
    fail "the written key did not change"
fi

if [ "$(value "$MEMBER_TOKEN" farma.levering)" = "$SIBLING" ] &&
   [ "$(value "$MEMBER_TOKEN" meta.behandelaar.farma)" = "$BEHANDELAAR" ] &&
   [ "$(value "$MEMBER_TOKEN" fms.plaatsbepaling)" != "" ]; then
    pass "its sibling, its behandelaar and another compartment are untouched — a merge, not an overwrite"
else
    fail "the partial write reached keys it did not name; PUT /api/v1/document is no longer a merge"
fi

NULL_WRITE=$(modify "$MEMBER_TOKEN" '{"secties": {"farma": {"plaatsbepaling": null}}}')
NULL_ERRORS=$(python3 -c 'import json,sys;print(len(json.load(open(sys.argv[1])).get("errors") or []))' \
                      "$work_dir/modify.json")
if [ "$NULL_WRITE" = "400" ] && [ "$NULL_ERRORS" -gt 0 ]; then
    pass "clearing a field with null is refused, in the body ($NULL_WRITE, $NULL_ERRORS error(s)) — hence \"\""
else
    fail "a null value returned $NULL_WRITE with $NULL_ERRORS error(s), expected 400 and at least one"
fi

# Put the seed's own text back, so a demo after this script finds the case as it was.
modify "$MEMBER_TOKEN" "$(python3 -c 'import json,sys
print(json.dumps({"secties": {"farma": {"plaatsbepaling": sys.argv[1]}}}))' "$ORIGINAL")" > /dev/null

# ---------------------------------------------------------------------------------------------
# As a non-participant: nothing
# ---------------------------------------------------------------------------------------------

OUTSIDER_TOKEN=$(token "$OUTSIDER" demo)

OUTSIDER_READ=$(status "$OUTSIDER_TOKEN" GET "/api/v1/document/$CASE_ID")
[ "$OUTSIDER_READ" = "403" ] \
    && pass "$OUTSIDER: denied on a case they do not participate in ($OUTSIDER_READ)" \
    || fail "$OUTSIDER: reading the case returned $OUTSIDER_READ, expected 403"

OUTSIDER_ATTACH=$(status "$OUTSIDER_TOKEN" POST "/api/v1/document/$CASE_ID/resource/$MEMBER_RID" \
                         -H 'Content-Type: application/json' -d '{}')
[ "$OUTSIDER_ATTACH" = "403" ] \
    && pass "$OUTSIDER: cannot attach a file to it either ($OUTSIDER_ATTACH)" \
    || fail "$OUTSIDER: attach returned $OUTSIDER_ATTACH, expected 403"

# And the form's write-back is refused at Valtimo, not only at the portal: the `$.participants`
# condition on MODIFY is what stops it, before the portal's own compartment check is reached.
OUTSIDER_WRITE=$(modify "$OUTSIDER_TOKEN" '{"secties": {"farma": {"plaatsbepaling": "nee"}}}')
[ "$OUTSIDER_WRITE" = "403" ] \
    && pass "$OUTSIDER: cannot write a section's values either ($OUTSIDER_WRITE)" \
    || fail "$OUTSIDER: the partial write returned $OUTSIDER_WRITE, expected 403"

echo
if [ "$failures" -eq 0 ]; then
    echo "All checks passed."
else
    echo "$failures check(s) failed."
    exit 1
fi
