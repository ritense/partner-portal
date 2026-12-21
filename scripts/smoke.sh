#!/usr/bin/env bash
#
# The acceptance test for the whole slice, in one command.
#
# Logs in as each persona through the real browser-facing origin — the full
# authorization-code flow, with a cookie jar standing in for the browser — and asserts that
# each one sees exactly their own cases, can open one of them, sees the files on it, and can
# add one that the next participant sees. One URL, five tokens, five different answers.
#
# Nothing here knows *why* the lists differ. The portal doesn't either: Valtimo's PBAC
# compiled the participants rule into the search SQL. The fifth persona is the coordinator,
# whose permissions carry no condition at all, so their list is a superset rather than another
# slice. If this script passes, the thing the demo claims is true.
#
# Usage:  ./scripts/smoke.sh            # against http://localhost:3000
#         PP_URL=http://host:3000 ./scripts/smoke.sh
set -euo pipefail

PP="${PP_URL:-http://localhost:3000}"

# The plugin host as the *browser* reaches it, which is also the authority Valtimo stamps into
# every bundleUrl it hands out. One name resolving to the container from inside compose and to
# loopback from a browser — see the plugin-host service in docker-compose.yaml.
PLUGIN_HOST_BASE_URL="${PLUGIN_HOST_BASE_URL:-http://plugin-host.localhost:8091}"

# persona:expected-row-count
PERSONAS=(
    "j.jansen@farmabv.nl:3"
    "m.devries@neurologie.nl:3"
    "s.bakker@zn.nl:3"
    "p.willems@hoofdpijnvereniging.nl:3"
    "r.dekker@pakketinstituut.test:4"
)
PASSWORD=demo

jar_dir=$(mktemp -d)
trap 'rm -rf "$jar_dir"' EXIT
failures=0

# The case every detail assertion runs against, and who is and is not on it.
# seed/01-velatrimab-nsclc.json lists jansen, de Vries and Bakker — Willems is on the other three.
CASE_NAME="Velatrimab"
MEMBER=j.jansen@farmabv.nl
OTHER_MEMBER=m.devries@neurologie.nl
OUTSIDER=p.willems@hoofdpijnvereniging.nl
# On no case's participants at all — the Pakketinstituut reaches every one of them by role.
COORDINATOR=r.dekker@pakketinstituut.test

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

# Looks a persona's comma-joined zaaknummers up by email from the index-aligned arrays above.
rows_for() {
    local want=$1 i=0
    while [ "$i" -lt "${#USERS_SEEN[@]}" ]; do
        if [ "${USERS_SEEN[$i]}" = "$want" ]; then
            printf '%s' "${ROWS_SEEN[$i]}"
            return 0
        fi
        i=$((i + 1))
    done
    return 1
}

# Against every partner at once: the coordinator holds all of their cases together, and more than
# any one of them, so a coordinator who could only see some partner's slice fails this.
superset=$(python3 -c '
import sys
coord, *partners = (set(a.split(",")) - {""} for a in sys.argv[1:])
union = set().union(*partners)
print("yes" if coord >= union and all(coord > p for p in partners) and len({frozenset(p) for p in partners}) > 1 else "no")' \
    "$(rows_for "$COORDINATOR")" \
    "$(rows_for j.jansen@farmabv.nl)" "$(rows_for m.devries@neurologie.nl)" \
    "$(rows_for s.bakker@zn.nl)" "$(rows_for p.willems@hoofdpijnvereniging.nl)")

if [ "$superset" = "yes" ]; then
    echo "✓ $COORDINATOR — sees every partner's cases together, and more than any one partner"
else
    echo "✗ $COORDINATOR — $(rows_for "$COORDINATOR") is not a strict superset of the partner lists"
    failures=$((failures + 1))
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

    # The Metroline, Highlight and Form.io demo widgets each arrive with their data, none failed.
    if [ "$owner_widget_status" = "200" ] && python3 -c 'import sys, json
w = json.load(open(sys.argv[1]))["widgets"]
types = {x["widgetType"] for x in w}
sys.exit(0 if {"metroline", "highlight", "formio"} <= types and not any(x.get("dataError") for x in w) else 1)' \
        "$jar_dir/last.json"; then
        echo "✓ gegevens holds metroline, highlight and formio widgets with their data"
    else
        echo "✗ gegevens lacks a metroline, highlight or formio widget, or one failed to load"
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

    # The Ruggespraak tab, which Valtimo serves out of the plugin host rather than out of itself.
    # The type is `external_plugin` with an underscore — CaseTabType is a plain enum at 13.53.0,
    # and an import naming the hyphen is refused — so the frontend's switch arm matches this
    # string exactly.
    fetch_case_status "$detail_owner" "$foreign_id" >/dev/null
    if python3 -c 'import sys, json
tabs = {t["key"]: t for t in json.load(open(sys.argv[1]))["tabs"]}
tab = tabs.get("gesprek")
sys.exit(0 if tab and tab["tabType"] == "external_plugin" and ":ruggespraak" in tab["contentKey"] else 1)' \
        "$jar_dir/last.json"; then
        echo "✓ case detail lists the gesprek tab, as an external_plugin tab on the ruggespraak bundle"
    else
        echo "✗ case detail does not list gesprek as an external_plugin ruggespraak tab"
        failures=$((failures + 1))
    fi

    # And where that tab's iframe points. The portal never composes this URL — a tab's contentKey
    # is `{configurationId}[:{bundleKey}]` and only Valtimo can resolve it into a bundle — so this
    # asserts the BFF asked and forwarded, context and all.
    plugin_tab_path="/api/v1/cases/$foreign_id/plugin-tabs/gesprek"
    owner_plugin_status=$(fetch_status "$detail_owner" "$plugin_tab_path")
    if [ "$owner_plugin_status" = "200" ] &&
        python3 -c 'import sys, json
tab = json.load(open(sys.argv[1]))
base = sys.argv[2]
sys.exit(0 if tab["bundleUrl"].startswith(base + "/") and tab["configurationId"]
         and json.loads(tab["context"]).get("documentId") == sys.argv[3] else 1)' \
            "$jar_dir/last.json" "$PLUGIN_HOST_BASE_URL" "$foreign_id"; then
        echo "✓ $detail_owner gets the gesprek bundle URL on $PLUGIN_HOST_BASE_URL — 200"
    else
        echo "✗ $detail_owner got $owner_plugin_status (or an unusable bundle URL) on the gesprek tab"
        failures=$((failures + 1))
    fi

    other_plugin_status=$(fetch_status "$detail_other" "$plugin_tab_path")
    if [ "$other_plugin_status" = "404" ]; then
        echo "✓ $detail_other gets 404 on the same plugin tab — never 403, never the bundle URL"
    else
        echo "✗ $detail_other got $other_plugin_status on a foreign plugin tab, expected 404"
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
    # Ruggespraak: one conversation, moved through the portal's own relay.
    #
    # This is the longest chain in the script and it asserts five things at once. A message posted
    # here travels pp-frontend → pp-backend → a user token minted at Valtimo → the plugin host →
    # the plugin's wasm → `gzacApi.asUser PUT /api/v1/document` → `content.overleg` on the case.
    # Reading it back as a *different* participant proves the whole chain in both directions and
    # that it is one shared conversation rather than two; the outsider's 404 proves the relay
    # re-asks the same case question every other endpoint here asks, before it mints anything.
    #
    # Note that the body carries a plugin path (`/berichten`), not a Valtimo one. The portal
    # neither composes nor validates it — the plugin host runs it inside the sandbox against the
    # endpoints the configuration granted, as whoever the user token names.
    # -----------------------------------------------------------------------------------------

    # plugin_data <persona> <method> <path> [body JSON] [query JSON] — HTTP status out, answer in
    # last.json. `query` is its own field rather than a query string on the path: that is what the
    # SDK sends and so what the plugin's handlers read.
    plugin_data() {
        local user=$1 method=$2 path=$3 body=${4:-} query=${5:-}
        curl -sS -o "$jar_dir/last.json" -w '%{http_code}' -X POST -b "$jar_dir/$user.jar" \
            -H "X-XSRF-TOKEN: $(csrf "$user")" -H 'Content-Type: application/json' \
            --data-binary "$(python3 -c '
import json, sys
request = {"method": sys.argv[1], "path": sys.argv[2]}
if sys.argv[3]:
    request["body"] = sys.argv[3]
if sys.argv[4]:
    request["query"] = sys.argv[4]
print(json.dumps(request))' "$method" "$path" "$body" "$query")" \
            "$PP/api/v1/cases/$CASE_ID/plugin-tabs/gesprek/data"
    }

    NONCE="smoke $(date -u '+%Y-%m-%dT%H:%M:%SZ')"
    posted=$(plugin_data "$MEMBER" POST /berichten "$(python3 -c '
import json, sys
print(json.dumps({"tekst": sys.argv[1], "antwoordOp": None}))' "$NONCE")")
    # The plugin's own status rides inside the envelope — a 200 from the BFF only says the relay
    # arrived, so both halves are asserted.
    if [ "$posted" = "200" ] && python3 -c 'import sys, json
answer = json.load(open(sys.argv[1]))
body = json.loads(answer["body"])
sys.exit(0 if answer["status"] == 200 and body.get("bericht", {}).get("tekst") == sys.argv[2] else 1)' \
        "$jar_dir/last.json" "$NONCE"; then
        echo "✓ $MEMBER — posts into the case's Ruggespraak conversation through the relay"
    else
        echo "✗ $MEMBER — posting to the Ruggespraak relay returned $posted ($(head -c 200 "$jar_dir/last.json"))"
        failures=$((failures + 1))
    fi

    read_back=$(plugin_data "$OTHER_MEMBER" GET /berichten)
    if [ "$read_back" = "200" ] && python3 -c 'import sys, json
answer = json.load(open(sys.argv[1]))
body = json.loads(answer["body"])
sys.exit(0 if answer["status"] == 200
         and any(b.get("tekst") == sys.argv[2] for b in body.get("berichten", [])) else 1)' \
        "$jar_dir/last.json" "$NONCE"; then
        echo "✓ $OTHER_MEMBER — reads that same message back: one shared conversation"
    else
        echo "✗ $OTHER_MEMBER — did not read '$NONCE' back ($read_back)"
        failures=$((failures + 1))
    fi

    # The `@` picker, which is the one call in the conversation that leaves the case behind: the
    # plugin asks Valtimo for users as the partner themselves. Two things are asserted, and the
    # second is the point — `via: "gebruiker"` says the partner's own token found the coordinator,
    # where `via: "plugin"` would mean the plugin fell back to its service token and the
    # permission row this needs is missing. An empty `200` from Valtimo is not a refusal, so
    # without that row this answers 200 with nobody in it and nothing else looks wrong.
    mentions=$(plugin_data "$MEMBER" GET /gebruikers '' '{"q":"dekker"}')
    if [ "$mentions" = "200" ] && python3 -c 'import sys, json
answer = json.load(open(sys.argv[1]))
body = json.loads(answer["body"])
sys.exit(0 if answer["status"] == 200 and body.get("via") == "gebruiker"
         and any(u.get("naam") for u in body.get("gebruikers", [])) else 1)' "$jar_dir/last.json"; then
        echo "✓ $MEMBER — the @ picker finds the coordinator, as themselves rather than as the plugin"
    else
        echo "✗ $MEMBER — the @ picker found nobody ($mentions, $(head -c 200 "$jar_dir/last.json"))"
        failures=$((failures + 1))
    fi

    outsider_data=$(plugin_data "$OUTSIDER" GET /berichten)
    if [ "$outsider_data" = "404" ]; then
        echo "✓ $OUTSIDER — neutral 404 on the relay, before a token is minted"
    else
        echo "✗ $OUTSIDER — the Ruggespraak relay returned $outsider_data, expected 404"
        failures=$((failures + 1))
    fi

    # The relay is a POST like every other write here, and a session cookie alone is not enough.
    relay_no_csrf=$(curl -sS -o /dev/null -w '%{http_code}' -X POST -b "$jar_dir/$MEMBER.jar" \
        -H 'Content-Type: application/json' --data-binary '{"method":"GET","path":"/berichten"}' \
        "$PP/api/v1/cases/$CASE_ID/plugin-tabs/gesprek/data")
    if [ "$relay_no_csrf" = "403" ]; then
        echo "✓ a relayed call without the X-XSRF-TOKEN header is refused ($relay_no_csrf)"
    else
        echo "✗ a relayed call without the CSRF header returned $relay_no_csrf, expected 403"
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
        # CRDT and cannot), converts it back out to the document's own file type, and posts the
        # bytes; the portal registers them with Valtimo under the committing partner's own token,
        # and the case gets another file. So the proof is not the 201 but the snapshot turning up
        # in `relatedFiles` — under a name that still ends in `.docx`, because the document it was
        # taken from does — and the live row's `Versie` column no longer saying `concept`.
        #
        # The bytes below are plain text: the shell cannot author a real `.docx`, and what this
        # script is for is the transport and the naming. That the conversion itself produces a
        # Word file Word and mammoth both read is Vitest's round trip, in exportDocument.test.ts.
        #
        # Written to be re-runnable: a second run of this script commits the next number, so
        # every assertion below is relative to what the commit returned.
        # -------------------------------------------------------------------------------------

        printf '<h1>Risicoprofiel</h1><p>Vastgelegd door de smoke test.</p>' > "$jar_dir/version.bin"

        # Multipart, like the upload: a version is a file now, so the contract cannot express the
        # request and the part's own filename is ignored — the portal names the snapshot after the
        # live document, which it re-reads from Valtimo.
        committed=$(curl -sS -o "$jar_dir/version.json" -w '%{http_code}' -X POST \
            -b "$jar_dir/$MEMBER.jar" -H "X-XSRF-TOKEN: $(csrf "$MEMBER")" \
            -F "file=@$jar_dir/version.bin" \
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
            # live document now reports the version it has reached. The name's spaces come back as
            # underscores because `read` would otherwise split it into fields.
            read -r snapshot_versie snapshot_editable live_versie snapshot_naam <<<"$(
                as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/documents" | python3 -c '
import sys, json
docs = {d["resourceId"]: d for d in json.load(sys.stdin)["documents"]}
snap = docs.get(sys.argv[1], {})
live = docs.get(sys.argv[2], {})
print(snap.get("versie", "-"), snap.get("editable", "-"), live.get("versie", "-"),
      snap.get("naam", "-").replace(" ", "_"))' \
                    "$snapshot_id" "$EDITABLE_ID")"

            if [ "$snapshot_versie" = "$version.0" ] && [ "$snapshot_editable" = "False" ]; then
                echo "✓ the snapshot is on the case as version $version.0, read-only"
            else
                echo "✗ the snapshot reads versie '$snapshot_versie' editable '$snapshot_editable'," \
                     "expected '$version.0' and read-only"
                failures=$((failures + 1))
            fi

            # The whole point of the version keeping its document's type: the document this was
            # taken from is a `.docx`, so the permanent record of it is one too, and an internal
            # user reading the case through Valtimo sees a Word file beside the original.
            case "$snapshot_naam" in
                *"_v$version.docx")
                    echo "✓ the snapshot is named ${snapshot_naam//_/ }, keeping the document's own type"
                    ;;
                *)
                    echo "✗ the snapshot is named '${snapshot_naam//_/ }', expected it to end in" \
                         "'v$version.docx'"
                    failures=$((failures + 1))
                    ;;
            esac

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
            -F "file=@$jar_dir/version.bin" \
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
            "$PP/api/v1/rooms/$first/comments")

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

        read -r seen unread <<<"$(as "$OTHER_MEMBER" "$PP/api/v1/rooms/$first/comments" \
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
            "$PP/api/v1/rooms/$first/comments/read"
        after_read=$(as "$OTHER_MEMBER" "$PP/api/v1/rooms/$first/comments" \
            | python3 -c 'import sys,json;print(json.load(sys.stdin)["unreadCount"])' || echo -1)
        # And unread for one reader is not unread for everyone: the author's own count was never
        # anything but zero, because writing something is reading it.
        author_unread=$(as "$MEMBER" "$PP/api/v1/rooms/$first/comments" \
            | python3 -c 'import sys,json;print(json.load(sys.stdin)["unreadCount"])' || echo -1)
        if [ "$after_read" = "0" ] && [ "$author_unread" = "0" ]; then
            echo "✓ marking the thread read clears it for that reader alone"
        else
            echo "✗ after marking read the count was $after_read for the reader and" \
                 "$author_unread for the author, expected 0 and 0"
            failures=$((failures + 1))
        fi

        outsider_comments=$(status "$OUTSIDER" "/api/v1/rooms/$first/comments")
        outsider_post=$(curl -sS -o /dev/null -w '%{http_code}' -X POST \
            -b "$jar_dir/$OUTSIDER.jar" -H "X-XSRF-TOKEN: $(csrf "$OUTSIDER")" \
            -H 'Content-Type: application/json' --data-binary '{"body":"mag ik meelezen?"}' \
            "$PP/api/v1/rooms/$first/comments")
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


    # Risicoduiding: compartments, and the claim the tender answer rests on.
    #
    # Field-level access control is room membership, so this has to assert something about the
    # network rather than about the page. Three things, in order: the pharmaceutical section
    # reads `none` for the insurer, none of its values appear anywhere in the insurer's response,
    # and the insurer's handshake on that room is refused while their own section's is not.
    # -----------------------------------------------------------------------------------------

    INSURER=s.bakker@zn.nl

    farma_values=$(as "$MEMBER" "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding" | python3 -c '
import sys, json
form = json.load(sys.stdin)
farma = next((c for c in form["compartments"] if c["key"] == "farma"), None)
if farma is None or farma["access"] != "write":
    sys.exit(1)
print("\n".join(v for v in json.loads(farma["waarden"]).values() if isinstance(v, str) and v.strip()))' || true)

    if [ -z "$farma_values" ]; then
        echo "✗ $MEMBER — does not write the farma compartment; the form or the seed has changed"
        failures=$((failures + 1))
    else
        echo "✓ $MEMBER — writes the farma compartment ($(printf '%s\n' "$farma_values" | wc -l | tr -d ' ') values)"
    fi

    insurer_form=$(as "$INSURER" "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding" || true)
    read -r farma_access farma_room zn_access zn_room <<<"$(printf '%s' "$insurer_form" | python3 -c '
import sys, json
c = {x["key"]: x for x in json.load(sys.stdin)["compartments"]}
print(c["farma"]["access"], c["farma"]["roomId"], c["zn"]["access"], c["zn"]["roomId"])' || true)"

    if [ "${farma_access:-}" = "none" ] && [ "${zn_access:-}" = "write" ]; then
        echo "✓ $INSURER — farma is '$farma_access', their own zn is '$zn_access'"
    else
        echo "✗ $INSURER — farma read '${farma_access:-}' and zn '${zn_access:-}', expected none and write"
        failures=$((failures + 1))
    fi

    # Not "the UI hides it": the bytes must not be in the response at all.
    leaked=0
    while IFS= read -r value; do
        [ -z "$value" ] && continue
        case "$insurer_form" in *"$value"*) leaked=$((leaked + 1)) ;; esac
    done <<<"$farma_values"

    if [ -n "$farma_values" ] && [ "$leaked" -eq 0 ]; then
        echo "✓ none of the farma values appear anywhere in $INSURER's form response"
    else
        echo "✗ $leaked farma value(s) reached $INSURER's form response"
        failures=$((failures + 1))
    fi

    # The definition is Valtimo's FormIO form, which arrives prefilled with every value on the case.
    formio_keys=$(printf '%s' "$insurer_form" | python3 -c '
import sys, json
found = set()
def walk(n):
    if isinstance(n, dict):
        found.update(k for k in n if k in ("defaultValue", "components", "properties", "sourceKey"))
        [walk(v) for v in n.values()]
    elif isinstance(n, list):
        [walk(v) for v in n]
walk(json.load(sys.stdin))
print(" ".join(sorted(found)))' || echo "unreadable")

    if [ -z "$formio_keys" ]; then
        echo "✓ $INSURER's form response carries nothing of Valtimo's prefilled FormIO form"
    else
        echo "✗ $INSURER's form response carries FormIO keys: $formio_keys"
        failures=$((failures + 1))
    fi

    # The relay's own answer, which curl cannot ask for: a real upgrade, then whatever the server
    # says next. A refused room closes with 1008 before any frame; a joined room answers
    # syncStep1 with syncStep2.
    cat >"$jar_dir/ws_probe.py" <<'WSPROBE'
import base64, os, socket, sys, urllib.parse

url, jar_path, room = sys.argv[1], sys.argv[2], sys.argv[3]
parts = urllib.parse.urlparse(url)

cookies = []
for line in open(jar_path):
    fields = line.rstrip("\n").replace("#HttpOnly_", "").split("\t")
    if len(fields) == 7 and not fields[0].startswith("#"):
        cookies.append("%s=%s" % (fields[5], fields[6]))

handshake = (
    "GET /ws/documents/%s HTTP/1.1\r\nHost: %s\r\n"
    "Upgrade: websocket\r\nConnection: Upgrade\r\n"
    "Sec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\nCookie: %s\r\n\r\n"
) % (room, parts.netloc, base64.b64encode(os.urandom(16)).decode(), "; ".join(cookies))

sock = socket.create_connection((parts.hostname, parts.port or 80), timeout=10)
sock.settimeout(10)
sock.sendall(handshake.encode())

buffered = b""
while b"\r\n\r\n" not in buffered:
    chunk = sock.recv(4096)
    if not chunk:
        print("eof")
        raise SystemExit
    buffered += chunk

head, buffered = buffered.split(b"\r\n\r\n", 1)
status = head.split(b"\r\n")[0].decode("latin-1")
if " 101 " not in status:
    print("http " + status.split(" ")[1])
    raise SystemExit


def take(n):
    global buffered
    while len(buffered) < n:
        chunk = sock.recv(max(n - len(buffered), 4096))
        if not chunk:
            raise EOFError
        buffered += chunk
    out, buffered = buffered[:n], buffered[n:]
    return out


# messageSync, syncStep1, an empty state vector — masked, as a client frame must be.
payload = bytes([0, 0, 1, 0])
mask = os.urandom(4)
sock.sendall(
    bytes([0x82, 0x80 | len(payload)])
    + mask
    + bytes(b ^ mask[i % 4] for i, b in enumerate(payload))
)

try:
    first, second = take(2)
    length = second & 0x7F
    if length == 126:
        length = int.from_bytes(take(2), "big")
    elif length == 127:
        length = int.from_bytes(take(8), "big")
    body = take(length) if length else b""
    opcode = first & 0x0F
    print("closed %d" % int.from_bytes(body[:2], "big") if opcode == 8 else "frame %d" % opcode)
except (EOFError, socket.timeout):
    print("silent")
WSPROBE

    farma_ws=$(python3 "$jar_dir/ws_probe.py" "$PP" "$jar_dir/$INSURER.jar" "$farma_room")
    zn_ws=$(python3 "$jar_dir/ws_probe.py" "$PP" "$jar_dir/$INSURER.jar" "$zn_room")

    if [ "$farma_ws" = "closed 1008" ]; then
        echo "✓ $INSURER — the farma room refuses their socket ($farma_ws)"
    else
        echo "✗ $INSURER — the farma room answered '$farma_ws', expected 'closed 1008'"
        failures=$((failures + 1))
    fi

    # The control: the same persona, the same probe, a room they do belong in.
    if [ "$zn_ws" = "frame 2" ]; then
        echo "✓ $INSURER — their own zn room syncs ($zn_ws)"
    else
        echo "✗ $INSURER — the zn room answered '$zn_ws', expected a binary frame"
        failures=$((failures + 1))
    fi

    # -----------------------------------------------------------------------------------------
    # The discussion inherits the compartment's audience.
    #
    # A thread hangs off a room, so "may I read this thread" is "am I in this room" — the question
    # the handshake above just answered with a 1008. All three directions, because a read path and
    # a write path that disagree is exactly how a confidential remark leaks, and two controls
    # beside them, because three refusals on their own would also pass if nothing worked at all.
    # -----------------------------------------------------------------------------------------

    # comments_status <persona> <room> <list|post|read> [body] — the HTTP status of that call.
    comments_status() {
        case "$3" in
            list) status "$1" "/api/v1/rooms/$2/comments" ;;
            post)
                curl -sS -o /dev/null -w '%{http_code}' -X POST -b "$jar_dir/$1.jar" \
                    -H "X-XSRF-TOKEN: $(csrf "$1")" -H 'Content-Type: application/json' \
                    --data-binary "$(python3 -c '
import json, sys
print(json.dumps({"body": sys.argv[1]}))' "${4:-mag ik meelezen?}")" \
                    "$PP/api/v1/rooms/$2/comments"
                ;;
            read)
                curl -sS -o /dev/null -w '%{http_code}' -X POST -b "$jar_dir/$1.jar" \
                    -H "X-XSRF-TOKEN: $(csrf "$1")" "$PP/api/v1/rooms/$2/comments/read"
                ;;
        esac
    }

    farma_thread="$(comments_status "$INSURER" "$farma_room" list)/$(comments_status "$INSURER" "$farma_room" post)/$(comments_status "$INSURER" "$farma_room" read)"
    if [ "$farma_thread" = "403/403/403" ]; then
        echo "✓ $INSURER — refused the farma thread reading, writing and read-marking ($farma_thread)"
    else
        echo "✗ $INSURER — the farma thread answered $farma_thread, expected 403 three times"
        failures=$((failures + 1))
    fi

    zn_thread="$(comments_status "$INSURER" "$zn_room" post "smoke.sh over de sectie zorgverzekeraar")/$(comments_status "$INSURER" "$zn_room" list)"
    if [ "$zn_thread" = "201/200" ]; then
        echo "✓ $INSURER — posts and reads in their own zn section's thread ($zn_thread)"
    else
        echo "✗ $INSURER — their own zn thread answered $zn_thread, expected 201/200"
        failures=$((failures + 1))
    fi

    coord_farma_thread=$(comments_status "$COORDINATOR" "$farma_room" list)
    if [ "$coord_farma_thread" = "200" ]; then
        echo "✓ $COORDINATOR — reads the farma thread the insurer cannot ($coord_farma_thread)"
    else
        echo "✗ $COORDINATOR — the farma thread answered $coord_farma_thread, expected 200"
        failures=$((failures + 1))
    fi

    # -----------------------------------------------------------------------------------------
    # The coordinator, and the compartment nobody else is in.
    #
    # Every audience so far is a fact about the case — who is on it, who handles a section. The
    # internal control actions are not: they are a realm-role test, resolved against the ID token,
    # and they are the one compartment whose audience no partner can ever match. So the same
    # assertion the farma block makes is made again from the other end — the values exist, one
    # persona has them, and none of the four partners' responses contain them anywhere.
    # -----------------------------------------------------------------------------------------

    coordinator_form=$(as "$COORDINATOR" "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding" || true)
    read -r coord_intern coord_profiel coord_fms <<<"$(printf '%s' "$coordinator_form" | python3 -c '
import sys, json
c = {x["key"]: x for x in json.load(sys.stdin)["compartments"]}
print(c["intern"]["access"], c["profiel"]["access"], c["fms"]["access"])' || true)"

    if [ "${coord_intern:-}" = "write" ] && [ "${coord_profiel:-}" = "write" ] && [ "${coord_fms:-}" = "read" ]; then
        echo "✓ $COORDINATOR — writes intern and the product profile, reads the fms section"
    else
        echo "✗ $COORDINATOR — intern '${coord_intern:-}', profiel '${coord_profiel:-}', fms '${coord_fms:-}'," \
             "expected write, write and read"
        failures=$((failures + 1))
    fi

    # Read from the coordinator's own view rather than from the seed file, so this cannot quietly
    # stop testing anything. Every cell of every internal row, since any of them would be a leak.
    intern_values=$(printf '%s' "$coordinator_form" | python3 -c '
import sys, json
c = {x["key"]: x for x in json.load(sys.stdin)["compartments"]}
rows = json.loads(c["intern"]["waarden"]).get("controlActionsIntern") or []
print("\n".join(v for row in rows for v in row.values() if isinstance(v, str) and v.strip()))' || true)

    if [ -z "$intern_values" ]; then
        echo "✗ $COORDINATOR — the intern compartment is empty; the seed has changed"
        failures=$((failures + 1))
    else
        intern_leaks=0
        intern_scanned=0
        for partner in "${USERS_SEEN[@]}"; do
            [ "$partner" = "$COORDINATOR" ] && continue
            # A partner off this case is refused the form outright, which is a stronger answer
            # still — and the body of that refusal is not a form to scan.
            [ "$(fetch_status "$partner" "/api/v1/cases/$CASE_ID/forms/risicoduiding")" = "200" ] || continue
            partner_form=$(cat "$jar_dir/last.json")

            partner_intern=$(printf '%s' "$partner_form" | python3 -c '
import sys, json
c = {x["key"]: x for x in json.load(sys.stdin)["compartments"]}
print(c["intern"]["access"] if "intern" in c else "absent")' || true)
            if [ "$partner_intern" != "none" ]; then
                echo "✗ $partner — intern reads '$partner_intern', expected none"
                failures=$((failures + 1))
            fi

            intern_scanned=$((intern_scanned + 1))
            while IFS= read -r value; do
                [ -z "$value" ] && continue
                case "$partner_form" in *"$value"*) intern_leaks=$((intern_leaks + 1)) ;; esac
            done <<<"$intern_values"
        done

        if [ "$intern_leaks" -eq 0 ] && [ "$intern_scanned" -gt 0 ]; then
            echo "✓ none of $(printf '%s\n' "$intern_values" | wc -l | tr -d ' ') internal values" \
                 "appear in any of $intern_scanned partner form responses"
        else
            echo "✗ $intern_leaks internal value(s) reached a partner's form response," \
                 "over $intern_scanned response(s)"
            failures=$((failures + 1))
        fi
    fi

    # -----------------------------------------------------------------------------------------
    # Gereedmelden: the form's write-back, and the regression that it stays repeatable.
    #
    # Marking a section ready is the one moment the CRDT becomes legible — the browser hands over
    # the values and the portal writes that compartment's subtree onto the case document. The
    # proof that it landed is not the 200 but the *next* read: `waarden` comes back from Valtimo
    # resolving the widget's `doc:` paths against the stored content, so a value that shows up
    # there is a value that reached the case.
    #
    # The regression this guards against is a section that silently becomes read-only the first
    # time anyone declares it done. So: ready, withdraw, change a value, ready again — and the
    # second write has to land as surely as the first.
    #
    # Written to leave the case as it found it: the last write puts the seeded values back and
    # the last call withdraws the flag.
    # -----------------------------------------------------------------------------------------

    SECTION=fms
    SECTION_OWNER=$OTHER_MEMBER   # the behandelaar of the fms section in seed 01

    # <persona> — prints "<access> <readyOn> <aandachtspunten>" for the section under test.
    section_state() {
        as "$1" "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding" | python3 -c '
import sys, json
c = next((x for x in json.load(sys.stdin)["compartments"] if x["key"] == sys.argv[1]), None)
if c is None:
    print("absent - -"); raise SystemExit
print(c["access"], c.get("readyOn") or "-", json.loads(c["waarden"]).get("aandachtspunten", "-") or "-")' "$SECTION"
    }

    # <persona> <aandachtspunten> — marks ready with the section's values, that one changed.
    #
    # `baseline` is deliberately empty: it replaces the room's whole update log, this script has
    # no Yjs with which to produce an honest one, and the server leaves the log alone without it.
    mark_ready() {
        local user=$1 note=$2 waarden
        waarden=$(as "$user" "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding" | python3 -c '
import sys, json
c = next(x for x in json.load(sys.stdin)["compartments"] if x["key"] == sys.argv[1])
w = json.loads(c["waarden"])
w["aandachtspunten"] = sys.argv[2]
print(json.dumps({"waarden": json.dumps(w), "baseline": ""}))' "$SECTION" "$note")
        curl -sS -o "$jar_dir/ready.json" -w '%{http_code}' -X POST \
            -b "$jar_dir/$user.jar" -H "X-XSRF-TOKEN: $(csrf "$user")" \
            -H 'Content-Type: application/json' --data-binary "$waarden" \
            "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding/sections/$SECTION/ready"
    }

    withdraw_ready() {
        curl -sS -o "$jar_dir/ready.json" -w '%{http_code}' -X DELETE \
            -b "$jar_dir/$1.jar" -H "X-XSRF-TOKEN: $(csrf "$1")" \
            "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding/sections/$SECTION/ready"
    }

    read -r owner_access _ ORIGINAL_NOTE <<<"$(section_state "$SECTION_OWNER")"
    FIRST_NOTE="gereed door smoke.sh $(date -u '+%H:%M:%S')"
    SECOND_NOTE="$FIRST_NOTE, en nog eens"

    if [ "$owner_access" != "write" ]; then
        echo "✗ $SECTION_OWNER — does not write the $SECTION section ('$owner_access'); the seed has changed"
        failures=$((failures + 1))
    else
        first_ready=$(mark_ready "$SECTION_OWNER" "$FIRST_NOTE")
        read -r ready_on ready_door <<<"$(python3 -c '
import json, sys
d = json.load(open(sys.argv[1]))
print(d.get("readyOn") or "-", (d.get("readyDoor") or "-").replace(" ", "_"))' "$jar_dir/ready.json" 2>/dev/null || echo "- -")"

        if [ "$first_ready" = "200" ] && [ "$ready_on" != "-" ] && [ "$ready_door" != "-" ]; then
            echo "✓ $SECTION_OWNER — marks $SECTION gereed (${ready_door//_/ }, $ready_on)"
        else
            echo "✗ $SECTION_OWNER — marking $SECTION ready returned $first_ready," \
                 "readyOn '$ready_on' readyDoor '$ready_door'"
            failures=$((failures + 1))
        fi

        # Back out of Valtimo, not out of the portal's own memory: this value took the widget's
        # `doc:` path through the stored case content on its way here.
        read -r _ after_ready landed <<<"$(section_state "$SECTION_OWNER")"
        if [ "$landed" = "$FIRST_NOTE" ] && [ "$after_ready" != "-" ]; then
            echo "✓ the values are on the case document, read back through Valtimo"
        else
            echo "✗ the ready values did not reach the case document (read back '$landed', ready '$after_ready')"
            failures=$((failures + 1))
        fi

        withdrawn=$(withdraw_ready "$SECTION_OWNER")
        read -r _ after_withdraw _ <<<"$(section_state "$SECTION_OWNER")"
        if [ "$withdrawn" = "200" ] && [ "$after_withdraw" = "-" ]; then
            echo "✓ $SECTION_OWNER — withdraws the gereedmelding, and the section stays writable"
        else
            echo "✗ withdrawing returned $withdrawn and left readyOn '$after_withdraw', expected 200 and none"
            failures=$((failures + 1))
        fi

        # The regression itself: a section that has been ready once must still take a second write.
        second_ready=$(mark_ready "$SECTION_OWNER" "$SECOND_NOTE")
        read -r _ _ second_landed <<<"$(section_state "$SECTION_OWNER")"
        if [ "$second_ready" = "200" ] && [ "$second_landed" = "$SECOND_NOTE" ]; then
            echo "✓ a second ready after a withdrawal writes again ($second_ready)"
        else
            echo "✗ the second ready returned $second_ready and left '$second_landed', expected a new value"
            failures=$((failures + 1))
        fi

        # A partner who may not see this section may not declare it done either, in either
        # direction — the same refusal the room's handshake gives.
        refuse_post=$(mark_ready "$MEMBER" "mag ik?")
        refuse_delete=$(withdraw_ready "$MEMBER")
        if [ "$refuse_post" = "403" ] && [ "$refuse_delete" = "403" ]; then
            echo "✓ $MEMBER — cannot mark or withdraw a section they do not write ($refuse_post/$refuse_delete)"
        else
            echo "✗ $MEMBER — marking returned $refuse_post and withdrawing $refuse_delete, expected 403 twice"
            failures=$((failures + 1))
        fi

        # The DELETE is a write like any other, so the cookie alone must not be enough for it.
        no_csrf_ready=$(curl -sS -o /dev/null -w '%{http_code}' -X DELETE -b "$jar_dir/$SECTION_OWNER.jar" \
            "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding/sections/$SECTION/ready")
        if [ "$no_csrf_ready" = "403" ]; then
            echo "✓ withdrawing without the X-XSRF-TOKEN header is refused ($no_csrf_ready)"
        else
            echo "✗ withdrawing without the CSRF header returned $no_csrf_ready, expected 403"
            failures=$((failures + 1))
        fi

        # -------------------------------------------------------------------------------------
        # A file on the section's `bijlagen` field.
        #
        # The chain is the Documenten tab's — sign, PUT, register, attach — reached through the
        # form instead, so the proof that matters is that both ends agree: the file is on the
        # *case* the moment it is uploaded (which is what lets a co-editor open it), and the
        # field holds nothing but a resource id until a gereedmelding turns it into FormIO's own
        # file shape on the document. The browser's `naam` is deliberately a lie below, because
        # the write is supposed to take that from Valtimo's registry and not from the caller.
        # -------------------------------------------------------------------------------------

        printf '%%PDF-1.4 smoke\n' > "$jar_dir/bijlage.pdf"
        cp "$jar_dir/upload.txt" "$jar_dir/bijlage.txt"

        # <persona> <path> — status out, the answer in field-file.json.
        upload_field_file() {
            curl -sS -o "$jar_dir/field-file.json" -w '%{http_code}' -X POST \
                -b "$jar_dir/$1.jar" -H "X-XSRF-TOKEN: $(csrf "$1")" -F "file=@$2" \
                "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding/sections/$SECTION/fields/bijlagen/files"
        }

        # <persona> <bijlagen JSON array> — withdraws first, because a ready over an already-ready
        # section answers 200 and writes nothing.
        mark_ready_with_bijlagen() {
            local user=$1 bijlagen=$2 waarden
            withdraw_ready "$user" > /dev/null
            waarden=$(as "$user" "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding" | python3 -c '
import sys, json
c = next(x for x in json.load(sys.stdin)["compartments"] if x["key"] == sys.argv[1])
w = json.loads(c["waarden"])
w["bijlagen"] = json.loads(sys.argv[2])
print(json.dumps({"waarden": json.dumps(w), "baseline": ""}))' "$SECTION" "$bijlagen")
            curl -sS -o "$jar_dir/ready.json" -w '%{http_code}' -X POST \
                -b "$jar_dir/$user.jar" -H "X-XSRF-TOKEN: $(csrf "$user")" \
                -H 'Content-Type: application/json' --data-binary "$waarden" \
                "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding/sections/$SECTION/ready"
        }

        attached=$(upload_field_file "$SECTION_OWNER" "$jar_dir/bijlage.pdf")
        BIJLAGE_ID=$(python3 -c '
import json, sys
print(json.load(open(sys.argv[1])).get("resourceId", ""))' "$jar_dir/field-file.json" 2>/dev/null || echo "")

        if [ "$attached" = "201" ] && [ -n "$BIJLAGE_ID" ]; then
            echo "✓ $SECTION_OWNER — attaches a file to the $SECTION section's bijlagen field ($attached)"
        else
            echo "✗ $SECTION_OWNER — the field upload returned $attached ($(head -c 200 "$jar_dir/field-file.json"))"
            failures=$((failures + 1))
        fi

        # On the case, not merely staged for the form: this is what makes it downloadable, and it
        # is the difference between this upload and the task form's.
        if [ -n "$BIJLAGE_ID" ] && as "$SECTION_OWNER" "$PP/api/v1/cases/$CASE_ID/documents" \
             | python3 -c 'import sys, json
docs = json.load(sys.stdin)["documents"]
sys.exit(0 if any(d["resourceId"] == sys.argv[1] for d in docs) else 1)' "$BIJLAGE_ID"; then
            echo "✓ the field's file is on the case, so the Documenten tab lists it and it downloads"
        else
            echo "✗ the file uploaded on the form field never reached the case's documents"
            failures=$((failures + 1))
        fi

        # The form's own `filePattern` is the allowlist, and it is enforced here rather than only
        # offered to the file picker.
        wrong_type=$(upload_field_file "$SECTION_OWNER" "$jar_dir/bijlage.txt")
        if [ "$wrong_type" = "415" ]; then
            echo "✓ an extension the field does not declare is refused ($wrong_type)"
        else
            echo "✗ uploading a .txt to a .pdf field returned $wrong_type, expected 415"
            failures=$((failures + 1))
        fi

        # Writing the section is what the upload is authorized against — the same predicate the
        # gereedmelding uses, asked before a single byte is stored.
        foreign_upload=$(upload_field_file "$MEMBER" "$jar_dir/bijlage.pdf")
        if [ "$foreign_upload" = "403" ]; then
            echo "✓ $MEMBER — cannot put a file on a section they do not write ($foreign_upload)"
        else
            echo "✗ $MEMBER — the field upload returned $foreign_upload, expected 403"
            failures=$((failures + 1))
        fi

        if [ -n "$BIJLAGE_ID" ]; then
            named=$(mark_ready_with_bijlagen "$SECTION_OWNER" \
                "$(python3 -c '
import json, sys
print(json.dumps([{"resourceId": sys.argv[1], "naam": "niet waar.pdf", "grootte": 1,
                   "type": "application/pdf"}]))' "$BIJLAGE_ID")")
            read -r landed_id landed_name <<<"$(as "$SECTION_OWNER" "$PP/api/v1/cases/$CASE_ID/forms/risicoduiding" \
                | python3 -c '
import sys, json
c = next(x for x in json.load(sys.stdin)["compartments"] if x["key"] == sys.argv[1])
files = json.loads(c["waarden"]).get("bijlagen") or [{}]
print(files[0].get("resourceId", "-"), (files[0].get("naam") or "-").replace(" ", "_"))' "$SECTION")"

            if [ "$named" = "200" ] && [ "$landed_id" = "$BIJLAGE_ID" ] && [ "$landed_name" = "bijlage.pdf" ]; then
                echo "✓ gereedmelden writes the file onto the case, named by the registry rather than by the browser"
            else
                echo "✗ the bijlage did not round-trip ($named, id '$landed_id', name '${landed_name//_/ }')"
                failures=$((failures + 1))
            fi

            # A resource id the case does not have is refused rather than written: the field names
            # files, and naming one is not the same as having it.
            elsewhere=$(mark_ready_with_bijlagen "$SECTION_OWNER" \
                '[{"resourceId": "11111111-2222-3333-4444-555555555555", "naam": "elders.pdf", "grootte": 1, "type": "application/pdf"}]')
            if [ "$elsewhere" = "400" ]; then
                echo "✓ a file that is not on this case cannot be named by the field ($elsewhere)"
            else
                echo "✗ naming a foreign resource returned $elsewhere, expected 400"
                failures=$((failures + 1))
            fi

            # Leave the field empty again. The bytes stay on the case, as they do after the
            # Documenten upload above — nothing in this stack sweeps the registry.
            mark_ready_with_bijlagen "$SECTION_OWNER" '[]' > /dev/null
        fi

        # Put the seed's own text back and leave the section unmarked, so a demo after this script
        # finds the case as the bootstrap left it. The withdrawal first is not tidiness: a ready
        # over an already-ready section is a 200 that writes nothing, so a restore without it
        # would quietly leave the probe's text on the case.
        withdraw_ready "$SECTION_OWNER" >/dev/null
        mark_ready "$SECTION_OWNER" "$ORIGINAL_NOTE" >/dev/null
        withdraw_ready "$SECTION_OWNER" >/dev/null
    fi

    echo

    # -----------------------------------------------------------------------------------------
    # Two form tabs on one case: Teprotumumab runs Risicoduiding and an Uitvoeringsplan.
    #
    # Each tab is its own set of form tasks, so who sees it is decided per tab, its rooms are its
    # own, and a gereedmelding in one leaves the other alone. Reversible only: the gereedmelding
    # is withdrawn again, and nothing here is vastgesteld.
    # -----------------------------------------------------------------------------------------

    MULTI_CASE_NAME="Teprotumumab"
    MULTI_CASE_ID=$(as "$COORDINATOR" "$PP/api/v1/cases" | python3 -c '
import sys, json
print(next((r["id"] for r in json.load(sys.stdin)["rows"] if sys.argv[1] in r["naam"]), ""))' "$MULTI_CASE_NAME")

    # <persona> — that persona's form tabs on the case, comma-joined in tab order.
    form_tabs_of() {
        as "$1" "$PP/api/v1/cases/$MULTI_CASE_ID" | python3 -c '
import sys, json
print(",".join(t["key"] for t in json.load(sys.stdin)["tabs"] if t["tabType"] == "form"))' || echo "?"
    }

    # <persona> <form> <section> — that section's readyOn, or "-".
    ready_on_of() {
        as "$1" "$PP/api/v1/cases/$MULTI_CASE_ID/forms/$2" | python3 -c '
import sys, json
c = next(x for x in json.load(sys.stdin)["compartments"] if x["key"] == sys.argv[1])
print(c.get("readyOn") or "-")' "$3" || echo "?"
    }

    if [ -z "$MULTI_CASE_ID" ]; then
        echo "✗ $COORDINATOR sees no case matching '$MULTI_CASE_NAME' — cannot test two form tabs"
        failures=$((failures + 1))
    else
        for expectation in \
            "$COORDINATOR:risicoduiding,uitvoeringsplan" \
            "s.bakker@zn.nl:risicoduiding,uitvoeringsplan" \
            "j.jansen@farmabv.nl:risicoduiding,uitvoeringsplan" \
            "m.devries@neurologie.nl:risicoduiding" \
            "p.willems@hoofdpijnvereniging.nl:risicoduiding"; do
            persona=${expectation%%:*}
            want=${expectation#*:}
            got=$(form_tabs_of "$persona")
            plan_status=$(fetch_status "$persona" "/api/v1/cases/$MULTI_CASE_ID/forms/uitvoeringsplan")
            want_status=200
            [ "${want#*uitvoeringsplan}" = "$want" ] && want_status=404
            if [ "$got" = "$want" ] && [ "$plan_status" = "$want_status" ]; then
                echo "✓ $persona — $MULTI_CASE_NAME's form tabs are '$got', Uitvoeringsplan answers $plan_status"
            else
                echo "✗ $persona — form tabs '$got' (expected '$want'), Uitvoeringsplan $plan_status (expected $want_status)"
                failures=$((failures + 1))
            fi
        done

        shared_rooms=$(python3 -c '
import json, sys
a, b = (set(c["roomId"] for c in json.loads(x)["compartments"]) for x in sys.argv[1:])
print(len(a & b))' \
            "$(as "$COORDINATOR" "$PP/api/v1/cases/$MULTI_CASE_ID/forms/risicoduiding")" \
            "$(as "$COORDINATOR" "$PP/api/v1/cases/$MULTI_CASE_ID/forms/uitvoeringsplan")" || echo "?")
        if [ "$shared_rooms" = "0" ]; then
            echo "✓ the two forms on $MULTI_CASE_NAME share no room"
        else
            echo "✗ the two forms on $MULTI_CASE_NAME share $shared_rooms room(s)"
            failures=$((failures + 1))
        fi

        PLAN_OWNER=s.bakker@zn.nl
        risico_before=$(ready_on_of "$PLAN_OWNER" risicoduiding zn)
        plan_body=$(as "$PLAN_OWNER" "$PP/api/v1/cases/$MULTI_CASE_ID/forms/uitvoeringsplan" | python3 -c '
import sys, json
c = next(x for x in json.load(sys.stdin)["compartments"] if x["key"] == "zn")
print(json.dumps({"waarden": c["waarden"], "baseline": ""}))')
        plan_ready=$(curl -sS -o /dev/null -w '%{http_code}' -X POST \
            -b "$jar_dir/$PLAN_OWNER.jar" -H "X-XSRF-TOKEN: $(csrf "$PLAN_OWNER")" \
            -H 'Content-Type: application/json' --data-binary "$plan_body" \
            "$PP/api/v1/cases/$MULTI_CASE_ID/forms/uitvoeringsplan/sections/zn/ready")
        plan_after=$(ready_on_of "$PLAN_OWNER" uitvoeringsplan zn)
        risico_after=$(ready_on_of "$PLAN_OWNER" risicoduiding zn)
        plan_withdrawn=$(curl -sS -o /dev/null -w '%{http_code}' -X DELETE \
            -b "$jar_dir/$PLAN_OWNER.jar" -H "X-XSRF-TOKEN: $(csrf "$PLAN_OWNER")" \
            "$PP/api/v1/cases/$MULTI_CASE_ID/forms/uitvoeringsplan/sections/zn/ready")
        if [ "$plan_ready" = "200" ] && [ "$plan_after" != "-" ] && [ "$risico_after" = "$risico_before" ] &&
            [ "$plan_withdrawn" = "200" ] && [ "$(ready_on_of "$PLAN_OWNER" uitvoeringsplan zn)" = "-" ]; then
            echo "✓ $PLAN_OWNER — zn gereed in the Uitvoeringsplan leaves Risicoduiding's zn as it was ('$risico_after'), and withdraws again"
        else
            echo "✗ $PLAN_OWNER — plan ready $plan_ready ('$plan_after'), Risicoduiding zn '$risico_before' → '$risico_after', withdraw $plan_withdrawn"
            failures=$((failures + 1))
        fi
    fi

    echo

    # -----------------------------------------------------------------------------------------
    # Vaststellen: the one irreversible action in the feature.
    #
    # An Operaton task cannot be un-completed, so unlike every block above this one cannot put the
    # case back. It runs against **Olaritinib** rather than the case the demo presents, and leaves
    # it vastgesteld; `POST /api/demo/reset` puts the four cases back as the bootstrap made them.
    # On a stack where it already ran, the transition is skipped and only the end state asserted.
    # -----------------------------------------------------------------------------------------

    FINAL_CASE_NAME="Olaritinib"
    FINAL_CASE_ID=$(as "$COORDINATOR" "$PP/api/v1/cases" | python3 -c '
import sys, json
rows = json.load(sys.stdin)["rows"]
print(next((r["id"] for r in rows if sys.argv[1] in r["naam"]), ""))' "$FINAL_CASE_NAME")

    # <persona> — vaststellen, carrying every compartment that persona holds. Prints the status.
    finalise_as() {
        local user=$1 body
        body=$(as "$user" "$PP/api/v1/cases/$FINAL_CASE_ID/forms/risicoduiding" | python3 -c '
import sys, json
d = json.load(sys.stdin)
print(json.dumps({"compartments": [
    {"key": c["key"], "waarden": c["waarden"], "baseline": ""}
    for c in d["compartments"] if c["access"] != "none"]}))' 2>/dev/null || echo '{"compartments": []}')
        curl -sS -o "$jar_dir/finalise.json" -w '%{http_code}' -X POST \
            -b "$jar_dir/$user.jar" -H "X-XSRF-TOKEN: $(csrf "$user")" \
            -H 'Content-Type: application/json' --data-binary "$body" \
            "$PP/api/v1/cases/$FINAL_CASE_ID/forms/risicoduiding/finalise"
    }

    # <persona> <section> — a gereedmelding with that section's values unchanged.
    ready_section() {
        local user=$1 section=$2 body
        body=$(as "$user" "$PP/api/v1/cases/$FINAL_CASE_ID/forms/risicoduiding" | python3 -c '
import sys, json
c = next(x for x in json.load(sys.stdin)["compartments"] if x["key"] == sys.argv[1])
print(json.dumps({"waarden": c["waarden"], "baseline": ""}))' "$section")
        curl -sS -o /dev/null -w '%{http_code}' -X POST \
            -b "$jar_dir/$user.jar" -H "X-XSRF-TOKEN: $(csrf "$user")" \
            -H 'Content-Type: application/json' --data-binary "$body" \
            "$PP/api/v1/cases/$FINAL_CASE_ID/forms/risicoduiding/sections/$section/ready"
    }

    # <persona> — the open-task count on this case from that persona's own list, which is
    # Valtimo's answer to filter=MINE and so counts their own form task and nothing else.
    open_tasks_for() {
        as "$1" "$PP/api/v1/cases" | python3 -c '
import sys, json
print(next((r["openTaskCount"] for r in json.load(sys.stdin)["rows"] if r["id"] == sys.argv[1]), -1))' \
            "$FINAL_CASE_ID"
    }

    # seed/02-olaritinib-crc.json runs two sections, and names these two as their behandelaars.
    # Willems is a third participant with no section, so no form task: the tab is not theirs.
    FMS_OWNER=m.devries@neurologie.nl
    ZN_OWNER=s.bakker@zn.nl
    NO_TASK=p.willems@hoofdpijnvereniging.nl

    if [ -z "$FINAL_CASE_ID" ]; then
        echo "✗ $COORDINATOR sees no case matching '$FINAL_CASE_NAME' — cannot test vaststellen"
        failures=$((failures + 1))
    else
        # A 403 while the form exists; once vastgesteld there is no form left to refuse, so a 404.
        expect_refused=403
        [ "$(fetch_status "$COORDINATOR" "/api/v1/cases/$FINAL_CASE_ID/forms/risicoduiding")" = "404" ] && expect_refused=404
        refused=$(finalise_as "$ZN_OWNER")
        if [ "$refused" = "$expect_refused" ]; then
            echo "✓ $ZN_OWNER — cannot vaststellen a form they are only a party to ($refused)"
        else
            echo "✗ $ZN_OWNER — vaststellen returned $refused, expected $expect_refused"
            failures=$((failures + 1))
        fi

        # Vaststellen completes the form tasks, and a form tab exists only while one is open.
        if [ "$(fetch_status "$COORDINATOR" "/api/v1/cases/$FINAL_CASE_ID/forms/risicoduiding")" = "404" ]; then
            echo "✓ $FINAL_CASE_NAME was already vastgesteld — asserting the end state only"
        else
            # Valtimo lets anyone on the case read any task's form, so this refusal is the portal's.
            no_task_case=$(fetch_status "$NO_TASK" "/api/v1/cases/$FINAL_CASE_ID")
            no_task_form=$(fetch_status "$NO_TASK" "/api/v1/cases/$FINAL_CASE_ID/forms/risicoduiding")
            no_task_tabs=$(as "$NO_TASK" "$PP/api/v1/cases/$FINAL_CASE_ID" | python3 -c '
import sys, json
print(sum(1 for t in json.load(sys.stdin)["tabs"] if t["tabType"] == "form"))' || echo "?")
            acties_room=$(as "$COORDINATOR" "$PP/api/v1/cases/$FINAL_CASE_ID/forms/risicoduiding" | python3 -c '
import sys, json
print(next(c["roomId"] for c in json.load(sys.stdin)["compartments"] if c["key"] == "acties"))' || true)
            no_task_thread=$(comments_status "$NO_TASK" "$acties_room" list)
            if [ "$no_task_case" = "200" ] && [ "$no_task_form" = "404" ] && [ "$no_task_tabs" = "0" ] &&
                [ "$no_task_thread" = "403" ]; then
                echo "✓ $NO_TASK — on the case but holding no form task: no tab, the form is a 404, the shared room's thread a 403"
            else
                echo "✗ $NO_TASK — case $no_task_case, form $no_task_form, $no_task_tabs form tab(s), thread $no_task_thread;" \
                     "expected 200, 404, 0 and 403"
                failures=$((failures + 1))
            fi

            fms_before=$(open_tasks_for "$FMS_OWNER")
            zn_before=$(open_tasks_for "$ZN_OWNER")

            too_early=$(finalise_as "$COORDINATOR")
            if [ "$too_early" = "409" ]; then
                echo "✓ $COORDINATOR — vaststellen with a section still open is a 409"
            else
                echo "✗ $COORDINATOR — vaststellen with an open section returned $too_early, expected 409"
                failures=$((failures + 1))
            fi

            fms_ready=$(ready_section "$FMS_OWNER" fms)
            zn_ready=$(ready_section "$ZN_OWNER" zn)
            if [ "$fms_ready" = "200" ] && [ "$zn_ready" = "200" ]; then
                echo "✓ both parties mark their section gereed ($fms_ready/$zn_ready)"
            else
                echo "✗ marking the two sections ready returned $fms_ready and $zn_ready, expected 200 twice"
                failures=$((failures + 1))
            fi

            vastgesteld=$(finalise_as "$COORDINATOR")
            if [ "$vastgesteld" = "200" ]; then
                echo "✓ $COORDINATOR — vaststellen with every section gereed is a 200"
            else
                echo "✗ $COORDINATOR — vaststellen returned $vastgesteld, expected 200"
                failures=$((failures + 1))
            fi

            if [ "$fms_before" -gt 0 ] && [ "$zn_before" -gt 0 ]; then
                echo "✓ both parties had an open sectie-taak before vaststellen ($fms_before/$zn_before)"
            else
                echo "✗ expected an open task per party before vaststellen, saw $fms_before and $zn_before"
                failures=$((failures + 1))
            fi
        fi

        # The process half, and the portal's only window on it: every form task the BPMN put
        # on this case is gone, which is what lets the section branch join. The case's other tasks
        # (the organisations' own, in the parallel branch) are not this form's business and stay.
        sections_left=$(as "$FMS_OWNER" "$PP/api/v1/cases/$FINAL_CASE_ID/tasks" | python3 -c '
import sys, json
print(sum(1 for r in json.load(sys.stdin)["open"] if r["sectionTask"]))')
        if [ "$sections_left" = "0" ]; then
            echo "✓ no open form task is left on $FINAL_CASE_NAME"
        else
            echo "✗ $FINAL_CASE_NAME still lists $sections_left open form task(s), expected 0"
            failures=$((failures + 1))
        fi

        # With its tasks completed the tab is gone for everyone, the coördinator included.
        for persona in "$COORDINATOR" "$FMS_OWNER" "$ZN_OWNER"; do
            gone_status=$(fetch_status "$persona" "/api/v1/cases/$FINAL_CASE_ID/forms/risicoduiding")
            gone_tab=$(as "$persona" "$PP/api/v1/cases/$FINAL_CASE_ID" | python3 -c '
import sys, json
print(sum(1 for t in json.load(sys.stdin)["tabs"] if t["tabType"] == "form"))')
            if [ "$gone_status" = "404" ] && [ "$gone_tab" = "0" ]; then
                echo "✓ $persona — after vaststellen the form is a 404 and no form tab is listed"
            else
                echo "✗ $persona — after vaststellen the form answered $gone_status with $gone_tab form tab(s)"
                failures=$((failures + 1))
            fi
        done

        # Verified against this stack: completing an already-completed task is a Valtimo 500, so
        # the conditional UPDATE is what stands between a double click and that.
        again=$(finalise_as "$COORDINATOR")
        if [ "$again" = "404" ]; then
            echo "✓ a second vaststellen is a 404 rather than a second pass over the tasks"
        else
            echo "✗ a second vaststellen returned $again, expected 404"
            failures=$((failures + 1))
        fi
    fi

    echo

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

    for path in "/api/v1/cases/$CASE_ID/documents" "/api/v1/cases/$CASE_ID/widget-tabs/gegevens" \
        "/api/v1/cases/$CASE_ID/plugin-tabs/gesprek"; do
        denied=$(status "$OUTSIDER" "$path")
        case "$path:$denied" in
            */documents:403 | */widget-tabs/gegevens:404 | */plugin-tabs/gesprek:404)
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
