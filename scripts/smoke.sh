#!/usr/bin/env bash
#
# The acceptance test for the whole slice, in one command.
#
# Logs in as each persona through the real browser-facing origin — the full
# authorization-code flow, with a cookie jar standing in for the browser — and asserts that
# each one sees exactly their own cases, can open one of them, sees the files on it, and can
# add one that the next participant sees. One URL, four tokens, four different answers.
#
# Nothing here knows *why* the lists differ. The portal doesn't either: Valtimo's PBAC
# compiled the participants rule into the search SQL. If this script passes, the thing the
# demo claims is true.
#
# Usage:  ./scripts/smoke.sh            # against http://localhost:3000
#         PP_URL=http://host:3000 ./scripts/smoke.sh
set -euo pipefail

PP="${PP_URL:-http://localhost:3000}"

# persona:expected-row-count
PERSONAS=(
    "j.jansen@farmabv.nl:3"
    "m.devries@neurologie.nl:3"
    "s.bakker@zn.nl:3"
    "p.willems@hoofdpijnvereniging.nl:2"
)
PASSWORD=demo

jar_dir=$(mktemp -d)
trap 'rm -rf "$jar_dir"' EXIT
failures=0

# The case every detail assertion runs against, and who is and is not on it.
# seed/01-velatrimab-nsclc.json lists jansen, de Vries and Bakker — Willems is on the other two.
CASE_NAME="Velatrimab"
MEMBER=j.jansen@farmabv.nl
OTHER_MEMBER=m.devries@neurologie.nl
OUTSIDER=p.willems@hoofdpijnvereniging.nl

# as <persona> <curl args...>  — a request with that persona's session cookie, body on stdout.
as() { local user=$1; shift; curl -fsS -b "$jar_dir/$user.jar" "$@"; }
# status <persona> <path>  — HTTP status on stdout, body discarded.
status() {
    curl -sS -o /dev/null -w '%{http_code}' -b "$jar_dir/$1.jar" "$PP$2"
}

# csrf <persona>  — that persona's current CSRF token, for the X-XSRF-TOKEN header.
#
# The backend writes XSRF-TOKEN on every response (it is readable by design — the SPA echoes it),
# but curl only records a cookie when the jar is being written, and `as` above only reads. So
# refresh the jar with one GET first, then read the token out of it. Columns 6 and 7 of the
# Netscape cookie format are the name and the value.
csrf() {
    local jar="$jar_dir/$1.jar"
    curl -fsS -b "$jar" -c "$jar" -o /dev/null "$PP/api/v1/cases"
    awk '$6 == "XSRF-TOKEN" {print $7}' "$jar" | tail -1
}

# Logs a persona in and prints their case list as JSON.
fetch_cases() {
    local user=$1 jar="$jar_dir/$1.jar" login_page="$jar_dir/$1.html"

    # Follow the redirect to Keycloak and scrape the login form's action URL.
    curl -fsS -c "$jar" -o "$login_page" -L "$PP/oauth2/authorization/keycloak"
    local action
    action=$(python3 -c "
import re, html, sys
m = re.search(r'action=\"([^\"]+)\"', open(sys.argv[1]).read())
print(html.unescape(m.group(1)) if m else '')" "$login_page")

    if [ -z "$action" ]; then
        echo "   could not find the Keycloak login form — is the stack up?" >&2
        return 1
    fi

    # Submit credentials; the redirect chain ends back at the portal with a session cookie.
    curl -fsS -b "$jar" -c "$jar" -o /dev/null -L \
        --data-urlencode "username=$user" --data-urlencode "password=$PASSWORD" "$action"

    curl -fsS -b "$jar" "$PP/api/v1/cases"
}

# Requests one case by id as an already-logged-in persona and prints the HTTP status. No -f, so a
# 404 (the neutral answer for a case the persona may not see) is reported, not treated as an error.
fetch_case_status() {
    fetch_status "$1" "/api/v1/cases/$2"
}

# Same, for any API path; the body is kept in "$jar_dir/last.json" for follow-up assertions.
fetch_status() {
    local user=$1 path=$2 jar="$jar_dir/$1.jar"
    curl -s -b "$jar" -o "$jar_dir/last.json" -w '%{http_code}' "$PP$path"
}

echo "Partnerportaal smoke test against $PP"
echo

# Plain indexed arrays, not associative ones: macOS still ships bash 3.2, and this script
# has to run on whichever laptop is giving the demo. USERS_SEEN and IDS_SEEN stay index-aligned
# so the detail check below can look a persona's case ids up by email.
ROWS_SEEN=()
USERS_SEEN=()
IDS_SEEN=()

for entry in "${PERSONAS[@]}"; do
    user=${entry%:*}
    expected=${entry#*:}

    if ! body=$(fetch_cases "$user"); then
        echo "✗ $user — login failed"
        failures=$((failures + 1))
        continue
    fi

    # Prints "<count> <zaaknummer,...> <id,...>".
    read -r actual zaaknummers ids <<<"$(printf '%s' "$body" | python3 -c '
import sys, json
d = json.load(sys.stdin)
rows = d["rows"]
print(d["totalCount"],
      ",".join(sorted(r["zaaknummer"] for r in rows)),
      ",".join(r["id"] for r in rows))')"

    ROWS_SEEN+=("$zaaknummers")
    USERS_SEEN+=("$user")
    IDS_SEEN+=("$ids")

    if [ "$actual" = "$expected" ]; then
        echo "✓ $user — $actual dossiers: $zaaknummers"
    else
        echo "✗ $user — expected $expected dossiers, got $actual: $zaaknummers"
        failures=$((failures + 1))
    fi
done

echo

# Equal counts would pass the check above even if every persona saw the same rows, which is
# precisely the bug that would make the demo a lie. So assert the sets actually differ.
distinct=$(printf '%s\n' "${ROWS_SEEN[@]}" | sort -u | wc -l | tr -d ' ')
if [ "$distinct" -lt 2 ]; then
    echo "✗ every persona saw the same cases — PBAC is not filtering"
    failures=$((failures + 1))
else
    echo "✓ $distinct distinct case lists across ${#ROWS_SEEN[@]} personas"
fi

# An authenticated user outside the partner role must see nothing rather than be refused:
# a list denial in Valtimo is silent, and that is the behaviour we rely on.
anon_status=$(curl -s -o /dev/null -w '%{http_code}' "$PP/api/v1/cases")
if [ "$anon_status" = "401" ]; then
    echo "✓ unauthenticated request is 401"
else
    echo "✗ unauthenticated request returned $anon_status, expected 401"
    failures=$((failures + 1))
fi

# Detail access holds the same way the list does: a case one partner participates in is a neutral
# 404 for a partner who does not. Prove it with a single id — 200 for its owner, 404 for another
# persona — so the same URL gives two answers, decided by Valtimo's PBAC and not by the portal.
detail_owner="j.jansen@farmabv.nl"
detail_other="s.bakker@zn.nl"

# Looks a persona's comma-joined case ids up by email from the index-aligned arrays above.
ids_for() {
    local want=$1 i=0
    while [ "$i" -lt "${#USERS_SEEN[@]}" ]; do
        if [ "${USERS_SEEN[$i]}" = "$want" ]; then
            printf '%s' "${IDS_SEEN[$i]}"
            return 0
        fi
        i=$((i + 1))
    done
    return 1
}

owner_ids=$(ids_for "$detail_owner") || owner_ids=""
other_ids=$(ids_for "$detail_other") || other_ids=""

# An id the owner sees but the other persona does not — the one that must answer differently.
foreign_id=""
if [ -n "$owner_ids" ] && [ -n "$other_ids" ]; then
    IFS=',' read -r -a owner_arr <<<"$owner_ids"
    for cid in "${owner_arr[@]}"; do
        case ",$other_ids," in
            *",$cid,"*) ;; # the other persona sees it too — not a discriminating id
            *) foreign_id=$cid; break ;;
        esac
    done
fi

if [ -z "$foreign_id" ]; then
    echo "✗ could not find a case unique to $detail_owner — cannot test detail access"
    failures=$((failures + 1))
else
    owner_status=$(fetch_case_status "$detail_owner" "$foreign_id")
    other_status=$(fetch_case_status "$detail_other" "$foreign_id")

    if [ "$owner_status" = "200" ]; then
        echo "✓ $detail_owner opens their own case — 200"
    else
        echo "✗ $detail_owner got $owner_status on their own case, expected 200"
        failures=$((failures + 1))
    fi

    if [ "$other_status" = "404" ]; then
        echo "✓ $detail_other gets 404 on the same case — never 403, never the data"
    else
        echo "✗ $detail_other got $other_status on a foreign case, expected 404"
        failures=$((failures + 1))
    fi

    # The detail payload carries the tabs configured in Valtimo, including the seeded widgets tab.
    fetch_case_status "$detail_owner" "$foreign_id" >/dev/null
    if python3 -c 'import sys, json; sys.exit(0 if "gegevens" in [t["key"] for t in json.load(open(sys.argv[1]))["tabs"]] else 1)' "$jar_dir/last.json"; then
        echo "✓ case detail lists the gegevens tab"
    else
        echo "✗ case detail does not list the gegevens tab"
        failures=$((failures + 1))
    fi

    # …and the Documenten tab, which is Valtimo's own Documents tab (`standard`, `documents`) in the
    # same configuration rather than something the frontend hardcodes. If this fails, the portal has
    # silently gone back to deciding its own tabs and PBAC no longer governs which ones a partner gets.
    if python3 -c 'import sys, json
tabs = {t["key"]: t for t in json.load(open(sys.argv[1]))["tabs"]}
tab = tabs.get("documenten")
sys.exit(0 if tab and tab["tabType"] == "standard" and tab["contentKey"] == "documents" else 1)' \
        "$jar_dir/last.json"; then
        echo "✓ case detail lists the documenten tab, as Valtimo's standard documents tab"
    else
        echo "✗ case detail does not list documenten as a standard documents tab"
        failures=$((failures + 1))
    fi

    # The Taken tab is configured the same way: a `widgets` tab Valtimo hands over, not one the
    # portal appends.
    if python3 -c 'import sys, json
tabs = {t["key"]: t for t in json.load(open(sys.argv[1]))["tabs"]}
tab = tabs.get("taken")
sys.exit(0 if tab and tab["tabType"] == "widgets" else 1)' \
        "$jar_dir/last.json"; then
        echo "✓ case detail lists the taken tab, as a Valtimo widgets tab"
    else
        echo "✗ case detail does not list a widgets taken tab"
        failures=$((failures + 1))
    fi

    # The participants the Betrokken line names ride along on the same call, so the detail screen
    # makes one request rather than two.
    if python3 -c 'import sys, json; sys.exit(0 if json.load(open(sys.argv[1]))["participants"] else 1)' \
        "$jar_dir/last.json"; then
        echo "✓ case detail carries its participants"
    else
        echo "✗ case detail carries no participants"
        failures=$((failures + 1))
    fi

    # The Taken tab holds one Valtimo `custom` widget whose componentKey the portal draws as the
    # case's task cards.
    if [ "$(fetch_status "$detail_owner" "/api/v1/cases/$foreign_id/widget-tabs/taken")" = "200" ] &&
        python3 -c 'import sys, json
w = json.load(open(sys.argv[1]))["widgets"]
sys.exit(0 if any(x["widgetType"] == "custom" and json.loads(x["properties"]).get("componentKey") == "taken" for x in w) else 1)' \
            "$jar_dir/last.json"; then
        echo "✓ the taken widgets tab holds the custom taken widget"
    else
        echo "✗ the taken widgets tab does not hold a custom taken widget"
        failures=$((failures + 1))
    fi

    # The widgets tab is guarded the same way: Valtimo resolves it for the owner, refuses the other.
    widget_path="/api/v1/cases/$foreign_id/widget-tabs/gegevens"
    owner_widget_status=$(fetch_status "$detail_owner" "$widget_path")
    if [ "$owner_widget_status" = "200" ] &&
        python3 -c 'import sys, json; sys.exit(0 if json.load(open(sys.argv[1]))["widgets"] else 1)' "$jar_dir/last.json"; then
        echo "✓ $detail_owner gets the gegevens widgets — 200"
    else
        echo "✗ $detail_owner got $owner_widget_status (or no widgets) on the gegevens tab, expected 200"
        failures=$((failures + 1))
    fi

    other_widget_status=$(fetch_status "$detail_other" "$widget_path")
    if [ "$other_widget_status" = "404" ]; then
        echo "✓ $detail_other gets 404 on the same widgets tab"
    else
        echo "✗ $detail_other got $other_widget_status on a foreign widgets tab, expected 404"
        failures=$((failures + 1))
    fi

    unknown_tab_status=$(fetch_status "$detail_owner" "/api/v1/cases/$foreign_id/widget-tabs/does-not-exist")
    if [ "$unknown_tab_status" = "404" ]; then
        echo "✓ an unknown tab is a neutral 404"
    else
        echo "✗ an unknown tab returned $unknown_tab_status, expected 404"
        failures=$((failures + 1))
    fi
fi

echo

# ---------------------------------------------------------------------------------------------
# Case detail and its Documenten tab.
#
# The list proves PBAC filters; this proves the two reads behind the detail screen say the same
# thing about one named case — and, crucially, that *opening* a case is governed too. A list
# denial in Valtimo is silent, so a case that is simply absent from one persona's search result
# has to become a refusal when they ask for it by id. That translation is the portal's own, and
# it is the only authorization decision this app makes.
# ---------------------------------------------------------------------------------------------

CASE_ID=$(as "$MEMBER" "$PP/api/v1/cases" | python3 -c '
import sys, json
rows = json.load(sys.stdin)["rows"]
print(next((r["id"] for r in rows if sys.argv[1] in r["naam"]), ""))' "$CASE_NAME")

if [ -z "$CASE_ID" ]; then
    echo "✗ $MEMBER sees no case matching '$CASE_NAME' — run ./valtimo-bootstrap/bootstrap.sh"
    failures=$((failures + 1))
else
    read -r naam participants <<<"$(as "$MEMBER" "$PP/api/v1/cases/$CASE_ID" | python3 -c '
import sys, json
d = json.load(sys.stdin)
print(d["naam"].split()[0], ",".join(p["organisation"] for p in d["participants"]))' || true)"
    if [ -n "${participants:-}" ]; then
        echo "✓ $MEMBER — opens $naam, betrokken: $participants"
    else
        echo "✗ $MEMBER — case detail carried no participants; is the list column seeded?"
        failures=$((failures + 1))
    fi

    read -r doc_count first_id first_name <<<"$(as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/documents" \
        | python3 -c '
import sys, json
docs = json.load(sys.stdin)["documents"]
print(len(docs), docs[0]["resourceId"] if docs else "", docs[0]["naam"] if docs else "")' || echo 0)"
    if [ "${doc_count:-0}" -gt 0 ]; then
        echo "✓ $MEMBER — $doc_count documenten on the case, first: $first_name"
    else
        echo "✗ $MEMBER — the Documenten tab is empty; the bootstrap should have seeded files"
        failures=$((failures + 1))
    fi

    # The download is the portal's own bytes path: Valtimo serves none, so the BFF resolves a
    # pre-signed URL and streams the object itself. An empty body would still be a 200.
    if [ -n "${first_id:-}" ]; then
        bytes=$(as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/documents/$first_id/download" | wc -c | tr -d ' ')
        if [ "$bytes" -gt 0 ]; then
            echo "✓ $MEMBER — downloads $first_name ($bytes bytes)"
        else
            echo "✗ $MEMBER — the download returned no bytes"
            failures=$((failures + 1))
        fi

        # The resource id is real and the case id is real; the pairing is what must be refused,
        # because Valtimo's own resource lookup applies no PBAC at all.
        other_case=$(as "$OUTSIDER" "$PP/api/v1/cases" \
            | python3 -c 'import sys,json;rows=json.load(sys.stdin)["rows"];print(rows[0]["id"] if rows else "")')
        cross=$(status "$OUTSIDER" "/api/v1/cases/$other_case/documents/$first_id/download")
        if [ "$cross" = "403" ]; then
            echo "✓ a file is not downloadable through a case it is not attached to ($cross)"
        else
            echo "✗ downloading a foreign resource id through one's own case returned $cross, expected 403"
            failures=$((failures + 1))
        fi
    fi

    # -----------------------------------------------------------------------------------------
    # The first write: upload, and the CSRF header that now guards every non-GET.
    #
    # The portal stages the bytes at a URL Valtimo mints, registers the object and attaches it to
    # the case — so the proof that it worked is not the 201 but another participant seeing the
    # file in their own list, through their own session, from Valtimo's own registry.
    # -----------------------------------------------------------------------------------------

    UPLOAD_NAME="smoke upload $(date -u '+%Y-%m-%dT%H:%M:%SZ').txt"
    printf 'smoke.sh was here\n' > "$jar_dir/upload.txt"
    MEMBER_CSRF=$(csrf "$MEMBER")

    created=$(curl -sS -o "$jar_dir/upload.json" -w '%{http_code}' \
        -b "$jar_dir/$MEMBER.jar" -H "X-XSRF-TOKEN: $MEMBER_CSRF" \
        -F "file=@$jar_dir/upload.txt;filename=$UPLOAD_NAME" \
        "$PP/api/v1/cases/$CASE_ID/documents")

    if [ "$created" = "201" ]; then
        read -r new_id new_author <<<"$(python3 -c '
import sys, json
d = json.load(open(sys.argv[1]))
print(d["resourceId"], d["gewijzigdDoor"])' "$jar_dir/upload.json")"
        echo "✓ $MEMBER — uploads '$UPLOAD_NAME' ($created)"

        # createdBy is the partner's own username, not a service account: the attach happens as
        # them, which is what keeps per-user attribution in the shared registry.
        if [ "$new_author" = "$MEMBER" ]; then
            echo "✓ the new row is attributed to $new_author"
        else
            echo "✗ the new row says '$new_author' changed it, expected $MEMBER"
            failures=$((failures + 1))
        fi

        # The bytes really reached the bucket, rather than only the metadata reaching Valtimo:
        # the portal PUT them at a URL Valtimo signed, and this reads them back out through a
        # second signed URL. `$(...)` eats the trailing newline, hence the bare comparison.
        if [ "$(as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/documents/$new_id/download")" = "smoke.sh was here" ]; then
            echo "✓ the uploaded file downloads back byte for byte"
        else
            echo "✗ the uploaded file did not come back as it went in"
            failures=$((failures + 1))
        fi

        # The other half of "the same files on both sides", through a second session.
        if as "$OTHER_MEMBER" "$PP/api/v1/cases/$CASE_ID/documents" \
             | python3 -c 'import sys,json
docs = json.load(sys.stdin)["documents"]
sys.exit(0 if any(d["resourceId"] == sys.argv[1] for d in docs) else 1)' "$new_id"; then
            echo "✓ $OTHER_MEMBER — sees the file $MEMBER just uploaded"
        else
            echo "✗ $OTHER_MEMBER — the uploaded file never reached a co-participant's list"
            failures=$((failures + 1))
        fi
    else
        echo "✗ $MEMBER — upload returned $created, expected 201"
        failures=$((failures + 1))
    fi

    # The same request, minus the header. The session cookie is still sent — that is the point:
    # a cookie alone must no longer be enough to write.
    no_csrf=$(curl -sS -o /dev/null -w '%{http_code}' \
        -b "$jar_dir/$MEMBER.jar" \
        -F "file=@$jar_dir/upload.txt;filename=$UPLOAD_NAME" \
        "$PP/api/v1/cases/$CASE_ID/documents")
    if [ "$no_csrf" = "403" ]; then
        echo "✓ an upload without the X-XSRF-TOKEN header is refused ($no_csrf)"
    else
        echo "✗ an upload without the CSRF header returned $no_csrf, expected 403"
        failures=$((failures + 1))
    fi

    # A non-participant holding a valid session and a valid CSRF token still cannot write.
    OUTSIDER_CSRF=$(csrf "$OUTSIDER")
    outsider_upload=$(curl -sS -o /dev/null -w '%{http_code}' \
        -b "$jar_dir/$OUTSIDER.jar" -H "X-XSRF-TOKEN: $OUTSIDER_CSRF" \
        -F "file=@$jar_dir/upload.txt;filename=$UPLOAD_NAME" \
        "$PP/api/v1/cases/$CASE_ID/documents")
    if [ "$outsider_upload" = "403" ]; then
        echo "✓ $OUTSIDER — cannot upload to a case they are not on ($outsider_upload)"
    else
        echo "✗ $OUTSIDER — upload returned $outsider_upload, expected 403"
        failures=$((failures + 1))
    fi

    # -----------------------------------------------------------------------------------------
    # Opening a document for editing.
    #
    # The WebSocket itself is out of reach for curl, but everything that decides whether it may
    # open is not: the room is keyed on the document id this endpoint mints, and the handshake
    # asks the same question this POST does. Two properties matter. Get-or-create has to hold —
    # two people clicking the same file must land in the same room, or they type past each other
    # in two documents with one name. And a non-participant has to be refused here, because the
    # socket's authorization is this same predicate asked once at the upgrade.
    # -----------------------------------------------------------------------------------------

    # The seeded `.docx` specifically, not merely the first editable row. By this point this
    # script has uploaded a `.txt` of its own, which is editable too and sorts above it — and
    # picking that one would mean the seeded Word file, the only document the demo ever opens,
    # was never exercised and its absence would pass unnoticed.
    EDITABLE_ID=$(as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/documents" | python3 -c '
import sys, json
docs = [d for d in json.load(sys.stdin)["documents"] if d["editable"]]
print(next((d["resourceId"] for d in docs if d["naam"].lower().endswith(".docx")), ""))')

    if [ -z "$EDITABLE_ID" ]; then
        echo "✗ $MEMBER — no editable .docx on the case; the bootstrap should have seeded two"
        failures=$((failures + 1))
    else
        session_path="/api/v1/cases/$CASE_ID/documents/$EDITABLE_ID/session"
        first=$(as "$MEMBER" -X POST -H "X-XSRF-TOKEN: $(csrf "$MEMBER")" "$PP$session_path" \
            | python3 -c 'import sys,json;print(json.load(sys.stdin)["documentId"])' || true)
        second=$(as "$MEMBER" -X POST -H "X-XSRF-TOKEN: $(csrf "$MEMBER")" "$PP$session_path" \
            | python3 -c 'import sys,json;print(json.load(sys.stdin)["documentId"])' || true)

        if [ -n "$first" ] && [ "$first" = "$second" ]; then
            echo "✓ $MEMBER — opens the document session $first, and again to the same id"
        else
            echo "✗ $MEMBER — session ids differed ('$first' then '$second'); get-or-create is broken"
            failures=$((failures + 1))
        fi

        # The co-participant has to reach the *same* room, which is the whole point of the row.
        shared=$(as "$OTHER_MEMBER" -X POST -H "X-XSRF-TOKEN: $(csrf "$OTHER_MEMBER")" "$PP$session_path" \
            | python3 -c 'import sys,json;print(json.load(sys.stdin)["documentId"])' || true)
        if [ "$shared" = "$first" ]; then
            echo "✓ $OTHER_MEMBER — opens the same document as $MEMBER"
        else
            echo "✗ $OTHER_MEMBER — got document '$shared', expected '$first'"
            failures=$((failures + 1))
        fi

        outsider_session=$(curl -sS -o /dev/null -w '%{http_code}' -X POST \
            -b "$jar_dir/$OUTSIDER.jar" -H "X-XSRF-TOKEN: $(csrf "$OUTSIDER")" "$PP$session_path")
        if [ "$outsider_session" = "403" ]; then
            echo "✓ $OUTSIDER — cannot open a document on a case they are not on ($outsider_session)"
        else
            echo "✗ $OUTSIDER — session returned $outsider_session, expected 403"
            failures=$((failures + 1))
        fi

        # An unauthenticated upgrade never reaches the relay: SecurityConfig refuses it first.
        ws_anon=$(curl -sS -o /dev/null -w '%{http_code}' "$PP/ws/documents/$first")
        if [ "$ws_anon" = "401" ]; then
            echo "✓ an unauthenticated WebSocket handshake is 401"
        else
            echo "✗ an unauthenticated WebSocket handshake returned $ws_anon, expected 401"
            failures=$((failures + 1))
        fi

        # A handshake from another origin is refused even with a valid session cookie. This is
        # the socket's only CSRF-shaped defence: the upgrade is a GET, so the token that guards
        # every other write does not cover it, and the cookie is SameSite=Lax.
        ws_origin=$(curl -sS -o /dev/null -w '%{http_code}' \
            -b "$jar_dir/$MEMBER.jar" \
            -H "Origin: http://evil.example" \
            -H "Connection: Upgrade" -H "Upgrade: websocket" \
            -H "Sec-WebSocket-Version: 13" -H "Sec-WebSocket-Key: c21va2V0ZXN0MTIzNDU2Nw==" \
            "$PP/ws/documents/$first")
        if [ "$ws_origin" = "403" ]; then
            echo "✓ a WebSocket handshake from a foreign origin is refused ($ws_origin)"
        else
            echo "✗ a foreign-origin handshake returned $ws_origin, expected 403"
            failures=$((failures + 1))
        fi

        # -------------------------------------------------------------------------------------
        # Versie vastleggen.
        #
        # The live document is the portal's and Valtimo knows nothing about it — which is the
        # price of having collaborative editing at all. A committed version is how the agreed
        # text leaves that private space: the browser serializes the editor (the server has no
        # CRDT and cannot), the portal registers that HTML with Valtimo under the committing
        # partner's own token, and the case gets another file. So the proof is not the 201 but
        # the snapshot turning up in `relatedFiles` — and the live row's `Versie` column no
        # longer saying `concept`.
        #
        # Written to be re-runnable: a second run of this script commits the next number, so
        # every assertion below is relative to what the commit returned.
        # -------------------------------------------------------------------------------------

        committed=$(curl -sS -o "$jar_dir/version.json" -w '%{http_code}' -X POST \
            -b "$jar_dir/$MEMBER.jar" -H "X-XSRF-TOKEN: $(csrf "$MEMBER")" \
            -H 'Content-Type: application/json' \
            --data-binary '{"html":"<h1>Risicoprofiel</h1><p>Vastgelegd door de smoke test.</p>"}' \
            "$PP/api/v1/documents/$first/versions")

        if [ "$committed" = "201" ]; then
            read -r version snapshot_id version_author <<<"$(python3 -c '
import sys, json
d = json.load(open(sys.argv[1]))
print(d["version"], d["resourceId"], d["createdBy"])' "$jar_dir/version.json")"
            echo "✓ $MEMBER — commits version $version.0 of the document"

            # Registered as them, not as a service account: the same property the upload has,
            # and the reason a partner who has lost access cannot commit at all.
            if [ "$version_author" != "$MEMBER" ]; then
                echo "✗ the version says '$version_author' committed it, expected $MEMBER"
                failures=$((failures + 1))
            fi

            # The two halves of "it reached Valtimo": the snapshot is a file on the case, and the
            # live document now reports the version it has reached.
            read -r snapshot_versie snapshot_editable live_versie <<<"$(
                as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/documents" | python3 -c '
import sys, json
docs = {d["resourceId"]: d for d in json.load(sys.stdin)["documents"]}
snap = docs.get(sys.argv[1], {})
live = docs.get(sys.argv[2], {})
print(snap.get("versie", "-"), snap.get("editable", "-"), live.get("versie", "-"))' \
                    "$snapshot_id" "$EDITABLE_ID")"

            if [ "$snapshot_versie" = "$version.0" ] && [ "$snapshot_editable" = "False" ]; then
                echo "✓ the snapshot is on the case as version $version.0, read-only"
            else
                echo "✗ the snapshot reads versie '$snapshot_versie' editable '$snapshot_editable'," \
                     "expected '$version.0' and read-only"
                failures=$((failures + 1))
            fi

            if [ "$live_versie" = "$version.0" ]; then
                echo "✓ the document's Versie column is $live_versie rather than concept"
            else
                echo "✗ the document's Versie column reads '$live_versie', expected '$version.0'"
                failures=$((failures + 1))
            fi

            # And the bytes are the ones the browser sent, through the ordinary download path —
            # a committed version is a file like any other, which is what makes it readable
            # outside the portal at all.
            if as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/documents/$snapshot_id/download" \
                 | grep -q 'Vastgelegd door de smoke test'; then
                echo "✓ the snapshot downloads back as the text that was committed"
            else
                echo "✗ the snapshot did not come back as the text that was committed"
                failures=$((failures + 1))
            fi
        else
            echo "✗ $MEMBER — committing a version returned $committed, expected 201"
            failures=$((failures + 1))
        fi

        # A non-participant cannot commit, which is the backstop the socket's periodic re-check
        # leans on: whatever a lapsed user typed, it dies here.
        outsider_commit=$(curl -sS -o /dev/null -w '%{http_code}' -X POST \
            -b "$jar_dir/$OUTSIDER.jar" -H "X-XSRF-TOKEN: $(csrf "$OUTSIDER")" \
            -H 'Content-Type: application/json' --data-binary '{"html":"<p>nee</p>"}' \
            "$PP/api/v1/documents/$first/versions")
        if [ "$outsider_commit" = "403" ]; then
            echo "✓ $OUTSIDER — cannot commit a version of a document they may not see ($outsider_commit)"
        else
            echo "✗ $OUTSIDER — committing returned $outsider_commit, expected 403"
            failures=$((failures + 1))
        fi

        # -------------------------------------------------------------------------------------
        # Opmerkingen.
        #
        # The first writer pp_thread / pp_message / pp_read_state have ever had. Three things
        # are worth asserting below the browser, and all three would be invisible on screen if
        # they broke: one partner's comment reaches another partner's panel through their own
        # session, the author is recorded as the username the rest of the stack uses rather than
        # as Keycloak's subject UUID, and the unread count is a fact about *one reader* — it is
        # non-zero for the co-participant and zero again once they have marked the thread read.
        #
        # What cannot be asserted here is the part that makes it feel live: the one-byte nudge
        # the server fans out over the editor's own socket. curl holds no WebSocket, so that
        # stays a two-browser check in the manual list.
        # -------------------------------------------------------------------------------------

        COMMENT_BODY="smoke.sh zegt hallo tegen @Beroepsvereniging Neurologie"
        posted=$(curl -sS -o "$jar_dir/comment.json" -w '%{http_code}' -X POST \
            -b "$jar_dir/$MEMBER.jar" -H "X-XSRF-TOKEN: $(csrf "$MEMBER")" \
            -H 'Content-Type: application/json' \
            --data-binary "$(python3 -c '
import json, sys
print(json.dumps({"body": sys.argv[1]}))' "$COMMENT_BODY")" \
            "$PP/api/v1/documents/$first/comments")

        if [ "$posted" = "201" ]; then
            read -r comment_author comment_label <<<"$(python3 -c '
import json, sys
d = json.load(open(sys.argv[1]))
print(d["author"], d["authorLabel"].replace(" ", "_"))' "$jar_dir/comment.json")"
            echo "✓ $MEMBER — posts a comment, signed ${comment_label//_/ }"

            # The lesson of the version commit, re-asserted: Authentication.getName() is the
            # `sub` claim, and a thread attributing remarks to UUIDs would be unreadable.
            if [ "$comment_author" != "$MEMBER" ]; then
                echo "✗ the comment says '$comment_author' wrote it, expected $MEMBER"
                failures=$((failures + 1))
            fi
        else
            echo "✗ $MEMBER — posting a comment returned $posted, expected 201"
            failures=$((failures + 1))
        fi

        read -r seen unread <<<"$(as "$OTHER_MEMBER" "$PP/api/v1/documents/$first/comments" \
            | python3 -c '
import sys, json
d = json.load(sys.stdin)
print(len(d["comments"]), d["unreadCount"])' || echo "0 0")"
        if [ "${seen:-0}" -gt 0 ] && [ "${unread:-0}" -gt 0 ]; then
            echo "✓ $OTHER_MEMBER — reads $seen comment(s), $unread of them unread"
        else
            echo "✗ $OTHER_MEMBER — saw $seen comment(s) with $unread unread, expected both non-zero"
            failures=$((failures + 1))
        fi

        as "$OTHER_MEMBER" -o /dev/null -X POST -H "X-XSRF-TOKEN: $(csrf "$OTHER_MEMBER")" \
            "$PP/api/v1/documents/$first/comments/read"
        after_read=$(as "$OTHER_MEMBER" "$PP/api/v1/documents/$first/comments" \
            | python3 -c 'import sys,json;print(json.load(sys.stdin)["unreadCount"])' || echo -1)
        # And unread for one reader is not unread for everyone: the author's own count was never
        # anything but zero, because writing something is reading it.
        author_unread=$(as "$MEMBER" "$PP/api/v1/documents/$first/comments" \
            | python3 -c 'import sys,json;print(json.load(sys.stdin)["unreadCount"])' || echo -1)
        if [ "$after_read" = "0" ] && [ "$author_unread" = "0" ]; then
            echo "✓ marking the thread read clears it for that reader alone"
        else
            echo "✗ after marking read the count was $after_read for the reader and" \
                 "$author_unread for the author, expected 0 and 0"
            failures=$((failures + 1))
        fi

        outsider_comments=$(status "$OUTSIDER" "/api/v1/documents/$first/comments")
        outsider_post=$(curl -sS -o /dev/null -w '%{http_code}' -X POST \
            -b "$jar_dir/$OUTSIDER.jar" -H "X-XSRF-TOKEN: $(csrf "$OUTSIDER")" \
            -H 'Content-Type: application/json' --data-binary '{"body":"mag ik meelezen?"}' \
            "$PP/api/v1/documents/$first/comments")
        if [ "$outsider_comments" = "403" ] && [ "$outsider_post" = "403" ]; then
            echo "✓ $OUTSIDER — can neither read nor write the thread ($outsider_comments/$outsider_post)"
        else
            echo "✗ $OUTSIDER — comments returned $outsider_comments reading and $outsider_post" \
                 "writing, expected 403 for both"
            failures=$((failures + 1))
        fi
    fi

    # -----------------------------------------------------------------------------------------
    # Taken. The lists, one task, and the whole claim → upload → submit path for one of them.
    #
    # Valtimo decides everything here: which tasks a persona's team is offered (the TEAM list),
    # which tasks of a case they may read (PBAC on the case), whether a claim is allowed. The
    # portal's own rules are narrower and are what these checks pin down: it claims only for the
    # caller, forwards only the form's own fields, and attaches only files the caller staged.
    # Completing or uploading needs the caller's own claim, so a partner who can read another
    # organisation's task — or one a colleague holds — still cannot act on it.
    #
    # Submitting really completes a task, so nothing below asserts an absolute count: it picks
    # any claimable Farma task and checks what changed. A reset leaves three, so the script can
    # run three times before it asks for ./valtimo-bootstrap/bootstrap.sh.
    # -----------------------------------------------------------------------------------------

    # verdict <0|1> <message> — one ✓ or ✗ line, counting failures.
    verdict() {
        if [ "$1" = "1" ]; then echo "✓ $2"; else echo "✗ $2"; failures=$((failures + 1)); fi
    }
    post_json() { # post_json <persona> <path> [body] — status on stdout, body in last.json
        curl -sS -o "$jar_dir/last.json" -w '%{http_code}' -X POST -b "$jar_dir/$1.jar" \
            -H "X-XSRF-TOKEN: $(csrf "$1")" -H 'Content-Type: application/json' \
            --data-binary "${3:-}" "$PP$2"
    }
    submission() { # submission <form data as JSON> — the request body SubmitTask expects
        python3 -c 'import sys,json;print(json.dumps({"data":sys.argv[1]}))' "$1"
    }

    for entry in "${PERSONAS[@]}"; do
        user=${entry%%:*}
        organisation=$(as "$user" "$PP/api/v1/me" | python3 -c 'import sys,json;print(json.load(sys.stdin)["organisation"] or "")')
        badge=$(as "$user" "$PP/api/v1/cases" | python3 -c 'import sys,json;print(json.load(sys.stdin)["openTaskTotal"])')
        read -r ok open <<<"$(as "$user" "$PP/api/v1/tasks" | python3 -c '
import sys, json
d = json.load(sys.stdin)
rows = [r for r in d["rows"] if r["status"] == "open"]
own = all(r["voor"] == sys.argv[1] for r in rows)
print(int(own and d["openCount"] == len(rows) == int(sys.argv[2])), len(rows))' "$organisation" "$badge")"
        verdict "$ok" "$user — Mijn taken: $open open, all voor $organisation, equal to the Dossiers badge ($badge)"
    done

    task_ids() { as "$1" "$PP/api/v1/tasks?status=open" | python3 -c 'import sys,json;print(" ".join(sorted(r["id"] for r in json.load(sys.stdin)["rows"])))'; }
    shared=$(python3 -c 'import sys;print(len(set(sys.argv[1].split()) & set(sys.argv[2].split())))' \
        "$(task_ids "$MEMBER")" "$(task_ids "$OTHER_MEMBER")")
    verdict "$([ "$shared" = "0" ] && echo 1)" "$MEMBER and $OTHER_MEMBER are offered no task in common"

    as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/tasks" >"$jar_dir/case-tasks.json"
    read -r teams farma_task other_task <<<"$(python3 -c '
import sys, json
d = json.load(open(sys.argv[1]))
claimable = [r["id"] for r in d["open"] if r["canClaim"]]
other = [r["id"] for r in d["open"] if not r["canClaim"] and r["assignee"] is None]
print(len({r["voor"] for r in d["open"]}), claimable[0] if claimable else "-", other[0] if other else "-")' "$jar_dir/case-tasks.json")"
    verdict "$([ "$teams" -ge 2 ] && echo 1)" "$MEMBER — the case's Taken tab lists open tasks of $teams organisations"
    verdict "$([ "$(status "$OUTSIDER" "/api/v1/cases/$CASE_ID/tasks")" = "404" ] && echo 1)" \
        "$OUTSIDER — neutral 404 on the case's tasks"

    if [ "$farma_task" = "-" ]; then
        verdict 0 "$MEMBER — no claimable task left on $CASE_NAME; run ./valtimo-bootstrap/bootstrap.sh"
    else
        detail_ok=$(as "$MEMBER" "$PP/api/v1/tasks/$farma_task" | python3 -c '
import sys, json
d = json.load(sys.stdin)
print(int(d["readOnly"] and d["task"]["canClaim"] and bool(d["formDefinition"])))')
        verdict "$detail_ok" "$MEMBER — task detail carries its form, read-only until claimed"
        verdict "$([ "$(status "$OUTSIDER" "/api/v1/tasks/$farma_task")" = "404" ] && echo 1)" \
            "$OUTSIDER — neutral 404 on that task"
        verdict "$([ "$(status "$MEMBER" "/api/v1/tasks/00000000-0000-0000-0000-000000000000")" = "404" ] && echo 1)" \
            "an unknown task id is a 404"

        if [ "$other_task" != "-" ]; then
            verdict "$([ "$(post_json "$MEMBER" "/api/v1/tasks/$other_task/claim")" = "403" ] && echo 1)" \
                "$MEMBER — cannot claim another organisation's task (403)"
        fi
        no_csrf=$(curl -sS -o /dev/null -w '%{http_code}' -X POST -b "$jar_dir/$MEMBER.jar" \
            "$PP/api/v1/tasks/$farma_task/claim")
        verdict "$([ "$no_csrf" = "403" ] && echo 1)" "a claim without the X-XSRF-TOKEN header is refused (403)"

        # Someone else's task. De Vries is on this case, so they can read Jansen's task — and that
        # is all: completing or uploading needs the claim, and Valtimo will not let them claim
        # outside their team. Willems is not on the case, so to them the task does not exist.
        printf '%%PDF-1.4\n%% smoke\n' >"$jar_dir/vreemd.pdf"
        verdict "$([ "$(post_json "$OTHER_MEMBER" "/api/v1/tasks/$farma_task/submission" "$(submission '{}')")" = "409" ] && echo 1)" \
            "$OTHER_MEMBER — cannot complete another organisation's task (409)"
        foreign_upload=$(curl -sS -o /dev/null -w '%{http_code}' -X POST -b "$jar_dir/$OTHER_MEMBER.jar" \
            -H "X-XSRF-TOKEN: $(csrf "$OTHER_MEMBER")" -F "file=@$jar_dir/vreemd.pdf;type=application/pdf" \
            "$PP/api/v1/tasks/$farma_task/files")
        verdict "$([ "$foreign_upload" = "409" ] && echo 1)" \
            "$OTHER_MEMBER — cannot upload to another organisation's task ($foreign_upload)"
        verdict "$([ "$(post_json "$OTHER_MEMBER" "/api/v1/tasks/$farma_task/claim")" = "403" ] && echo 1)" \
            "$OTHER_MEMBER — cannot claim another organisation's task (403)"
        verdict "$([ "$(post_json "$OUTSIDER" "/api/v1/tasks/$farma_task/claim")" = "404" ] && echo 1)" \
            "$OUTSIDER — neutral 404 on claiming a task of a case they are not on"
        verdict "$([ "$(post_json "$MEMBER" "/api/v1/tasks/$farma_task/submission" "$(submission '{}')")" = "409" ] && echo 1)" \
            "$MEMBER — cannot complete a task before claiming it (409)"

        # A task someone else holds: De Vries claims one of their own on this case, and Jansen sees it
        # as held — read-only, nothing to claim, nothing to submit. Claiming is idempotent for the
        # holder, so a rerun finds the same task already theirs.
        fms_task=$(as "$OTHER_MEMBER" "$PP/api/v1/cases/$CASE_ID/tasks" | python3 -c '
import sys, json
rows = [r for r in json.load(sys.stdin)["open"] if r["canClaim"] or r["assignee"] == sys.argv[1]]
print(rows[0]["id"] if rows else "-")' "$OTHER_MEMBER")
        if [ "$fms_task" = "-" ]; then
            verdict 0 "$OTHER_MEMBER — no task of their own left on $CASE_NAME; run ./valtimo-bootstrap/bootstrap.sh"
        else
            verdict "$([ "$(post_json "$OTHER_MEMBER" "/api/v1/tasks/$fms_task/claim")" = "200" ] && echo 1)" \
                "$OTHER_MEMBER — claims a task of their own on $CASE_NAME"
            held=$(python3 -c '
import sys, json
row = next(r for r in json.loads(sys.argv[1])["open"] if r["id"] == sys.argv[2])
detail = json.loads(sys.argv[3])
print(int(row["assignee"] == sys.argv[4] and not row["canClaim"] and detail["readOnly"] and not detail["task"]["canSubmit"]))' \
                "$(as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/tasks")" "$fms_task" \
                "$(as "$MEMBER" "$PP/api/v1/tasks/$fms_task")" "$OTHER_MEMBER")
            verdict "$held" "$MEMBER — sees that task as held by $OTHER_MEMBER, read-only"
            verdict "$([ "$(post_json "$MEMBER" "/api/v1/tasks/$fms_task/submission" "$(submission '{}')")" = "409" ] && echo 1)" \
                "$MEMBER — cannot complete a task someone else holds (409)"
            verdict "$([ "$(post_json "$MEMBER" "/api/v1/tasks/$fms_task/claim")" = "409" ] && echo 1)" \
                "$MEMBER — cannot take over a task someone else holds (409)"
        fi

        before_open=$(as "$MEMBER" "$PP/api/v1/tasks" | python3 -c 'import sys,json;d=json.load(sys.stdin);print(d["openCount"], sum(r["status"]=="afgerond" for r in d["rows"]))')
        before_case=$(as "$MEMBER" "$PP/api/v1/cases" | python3 -c 'import sys,json;print(next(r["openTaskCount"] for r in json.load(sys.stdin)["rows"] if r["id"]==sys.argv[1]))' "$CASE_ID")
        before_docs=$(as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/documents" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["documents"]))')

        claimed=$(post_json "$MEMBER" "/api/v1/tasks/$farma_task/claim")
        editable=$(python3 -c 'import json,sys;d=json.load(open(sys.argv[1]));print(int(not d["readOnly"]))' "$jar_dir/last.json" 2>/dev/null || echo 0)
        verdict "$([ "$claimed" = "200" ] && [ "$editable" = "1" ] && echo 1)" "$MEMBER — claims the task, which becomes editable"

        seeded=$(as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/documents" | python3 -c 'import sys,json;print(json.load(sys.stdin)["documents"][0]["resourceId"])')
        foreign=$(post_json "$MEMBER" "/api/v1/tasks/$farma_task/submission" \
            "$(submission "{\"bijlagen\":[{\"name\":\"x\",\"data\":{\"resourceId\":\"$seeded\"}}]}")")
        verdict "$([ "$foreign" = "400" ] && echo 1)" "a file the user did not upload for the task cannot be attached (400)"

        printf 'Smoke bijlage %s\n' "$(date -u +%FT%TZ)" >"$jar_dir/bijlage.txt"
        refused=$(curl -sS -o /dev/null -w '%{http_code}' -X POST -b "$jar_dir/$MEMBER.jar" \
            -H "X-XSRF-TOKEN: $(csrf "$MEMBER")" -F "file=@$jar_dir/bijlage.txt;type=text/plain" \
            "$PP/api/v1/tasks/$farma_task/files")
        verdict "$([ "$refused" = "415" ] && echo 1)" "$MEMBER — a file type outside the allowlist is refused ($refused)"

        cp "$jar_dir/bijlage.txt" "$jar_dir/bijlage.pdf"
        uploaded=$(curl -sS -o "$jar_dir/bijlage.json" -w '%{http_code}' -X POST -b "$jar_dir/$MEMBER.jar" \
            -H "X-XSRF-TOKEN: $(csrf "$MEMBER")" -F "file=@$jar_dir/bijlage.pdf;type=application/pdf" \
            "$PP/api/v1/tasks/$farma_task/files")
        verdict "$([ "$uploaded" = "201" ] && echo 1)" "$MEMBER — stages a file for the task's form ($uploaded)"

        form_data=$(python3 -c '
import json, sys
print(json.dumps({"toelichting": "Ingevuld door de smoke test.", "redenVertraging": "Smoke test.",
                  "bijlagen": [json.load(open(sys.argv[1]))]}))' "$jar_dir/bijlage.json")
        submitted=$(post_json "$MEMBER" "/api/v1/tasks/$farma_task/submission" "$(submission "$form_data")")
        verdict "$([ "$submitted" = "200" ] && echo 1)" "$MEMBER — submits the task ($submitted)"

        after_open=$(as "$MEMBER" "$PP/api/v1/tasks" | python3 -c 'import sys,json;d=json.load(sys.stdin);print(d["openCount"], sum(r["status"]=="afgerond" for r in d["rows"]))')
        after_case=$(as "$MEMBER" "$PP/api/v1/cases" | python3 -c 'import sys,json;print(next(r["openTaskCount"] for r in json.load(sys.stdin)["rows"] if r["id"]==sys.argv[1]))' "$CASE_ID")
        after_docs=$(as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/documents" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["documents"]))')
        moved=$(python3 -c '
import sys
bo, ba = map(int, sys.argv[1].split()); ao, aa = map(int, sys.argv[2].split())
print(int(ao == bo - 1 and aa == ba + 1 and int(sys.argv[4]) == int(sys.argv[3]) - 1 and int(sys.argv[6]) == int(sys.argv[5]) + 1))' \
            "$before_open" "$after_open" "$before_case" "$after_case" "$before_docs" "$after_docs")
        verdict "$moved" "after the submit: open $before_open → $after_open (open afgerond), case count $before_case → $after_case, documenten $before_docs → $after_docs"
        verdict "$([ "$(status "$MEMBER" "/api/v1/tasks/$farma_task")" = "404" ] && echo 1)" \
            "the completed task is no longer an open task (404)"
    fi

    # Two different refusals on purpose, and the difference is the contract.
    #
    #   /cases/{id}           404 — the neutral answer, so the portal never confirms that a case
    #                               this persona may not see exists at all.
    #   /cases/{id}/documents 403 — a sub-resource of a case. There is nothing to conceal that the
    #                               404 above has not already concealed, and the document paths
    #                               all answer alike (see the session/commit/comment checks above).
    #
    # The case detail used to answer 403 here too; it became 404 when the tab-driven detail
    # landed. Both assertions are kept rather than one being dropped.
    outsider_detail=$(status "$OUTSIDER" "/api/v1/cases/$CASE_ID")
    if [ "$outsider_detail" = "404" ]; then
        echo "✓ $OUTSIDER — neutral 404 on /api/v1/cases/$CASE_ID"
    else
        echo "✗ $OUTSIDER — /api/v1/cases/$CASE_ID returned $outsider_detail, expected 404"
        failures=$((failures + 1))
    fi

    for path in "/api/v1/cases/$CASE_ID/documents" "/api/v1/cases/$CASE_ID/widget-tabs/gegevens"; do
        denied=$(status "$OUTSIDER" "$path")
        case "$path:$denied" in
            */documents:403 | */widget-tabs/gegevens:404)
                echo "✓ $OUTSIDER — denied on $path ($denied)"
                ;;
            *)
                echo "✗ $OUTSIDER — $path returned $denied"
                failures=$((failures + 1))
                ;;
        esac
    done

    anon_detail=$(curl -s -o /dev/null -w '%{http_code}' "$PP/api/v1/cases/$CASE_ID")
    if [ "$anon_detail" = "401" ]; then
        echo "✓ unauthenticated case detail is 401"
    else
        echo "✗ unauthenticated case detail returned $anon_detail, expected 401"
        failures=$((failures + 1))
    fi
fi

echo
if [ "$failures" -eq 0 ]; then
    echo "All checks passed."
else
    echo "$failures check(s) failed."
    exit 1
fi
