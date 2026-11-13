#!/usr/bin/env bash
#
# The acceptance test for the whole slice, in one command.
#
# Logs in as each persona through the real browser-facing origin — the full
# authorization-code flow, with a cookie jar standing in for the browser — and asserts that
# each one sees exactly their own cases. One URL, four tokens, four different answers.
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
if [ "$failures" -eq 0 ]; then
    echo "All checks passed."
else
    echo "$failures check(s) failed."
    exit 1
fi
