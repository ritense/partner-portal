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
if [ "$failures" -eq 0 ]; then
    echo "All checks passed."
else
    echo "$failures check(s) failed."
    exit 1
fi
