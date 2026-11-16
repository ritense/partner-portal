#!/usr/bin/env bash
#
# The acceptance test for the whole slice, in one command.
#
# Logs in as each persona through the real browser-facing origin — the full
# authorization-code flow, with a cookie jar standing in for the browser — and asserts that
# each one sees exactly their own cases, can open one of them, and sees the files on it.
# One URL, four tokens, four different answers.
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
OUTSIDER=p.willems@hoofdpijnvereniging.nl

# as <persona> <curl args...>  — a request with that persona's session cookie, body on stdout.
as() { local user=$1; shift; curl -fsS -b "$jar_dir/$user.jar" "$@"; }
# status <persona> <path>  — HTTP status on stdout, body discarded.
status() {
    curl -sS -o /dev/null -w '%{http_code}' -b "$jar_dir/$1.jar" "$PP$2"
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

echo "Partnerportaal smoke test against $PP"
echo

# Plain indexed array, not an associative one: macOS still ships bash 3.2, and this script
# has to run on whichever laptop is giving the demo.
ROWS_SEEN=()

for entry in "${PERSONAS[@]}"; do
    user=${entry%:*}
    expected=${entry#*:}

    if ! body=$(fetch_cases "$user"); then
        echo "✗ $user — login failed"
        failures=$((failures + 1))
        continue
    fi

    # Prints "<count> <zaaknummer,zaaknummer,...>".
    read -r actual zaaknummers <<<"$(printf '%s' "$body" | python3 -c '
import sys, json
d = json.load(sys.stdin)
rows = d["rows"]
print(d["totalCount"], ",".join(sorted(r["zaaknummer"] for r in rows)))')"

    ROWS_SEEN+=("$zaaknummers")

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

    for path in "/api/v1/cases/$CASE_ID" "/api/v1/cases/$CASE_ID/documents"; do
        denied=$(status "$OUTSIDER" "$path")
        if [ "$denied" = "403" ]; then
            echo "✓ $OUTSIDER — denied on $path ($denied)"
        else
            echo "✗ $OUTSIDER — $path returned $denied, expected 403"
            failures=$((failures + 1))
        fi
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
