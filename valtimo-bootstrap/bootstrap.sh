#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

# Default is the host's view; the demo reset runs this same script inside pp-backend and passes
# KEYCLOAK_URL=http://keycloak:8081/auth instead. Either is fine, because nothing below presents
# a token anywhere but back to the host it asked for it.
KEYCLOAK="${KEYCLOAK_URL:-http://localhost:8081/auth}"
VALTIMO="${VALTIMO_URL:-http://localhost:8080}"
KEY=tsg-instroom

# The external plugin host, as Valtimo is told to reach it. One name for both halves, because a
# host has exactly one baseUrl and Valtimo uses it twice: it polls the host server-side AND builds
# the browser-facing bundleUrl from it. See the plugin-host service in docker-compose.yaml for why
# that name is plugin-host.localhost:8091.
#
# Nothing here ever calls the host directly — this value is a string handed to Valtimo, and the
# secret is the host's own ADMIN_TOKEN, which Valtimo stores encrypted and HMAC-signs with.
PLUGIN_HOST_BASE_URL="${PLUGIN_HOST_BASE_URL:-http://plugin-host.localhost:8091}"
PLUGIN_HOST_ADMIN_TOKEN="${PLUGIN_HOST_ADMIN_TOKEN:-plugin-host-local-dev-admin-token}"
PLUGIN_HOST_NAME="Lokale plugin host"
PLUGIN_HOST_FRONTEND_ORIGINS='["http://localhost:4200", "http://localhost:3000"]'
RUGGESPRAAK_PACKAGE=plugins/ruggespraak-0.1.1.zip
RUGGESPRAAK_PLUGIN_ID=ruggespraak
RUGGESPRAAK_VERSION=0.1.1
RUGGESPRAAK_TITLE=Ruggespraak

# The object store, addressed exactly as Valtimo addresses it. Every pre-signed URL Valtimo mints
# names this authority, and SigV4 covers the Host header, so the URL cannot be re-pointed at
# localhost — it is used verbatim and only the TCP connection is redirected; see store_curl.
OBJECT_STORE="${OBJECT_STORE_URL:-http://object-store:9000}"
# Needed for exactly one call, the CreateBucket in step 0. Defaults match docker-compose.yaml.
OBJECT_STORE_REGION="${OBJECT_STORE_REGION:-eu-west-1}"
OBJECT_STORE_ACCESS_KEY="${OBJECT_STORE_ACCESS_KEY:-valtimo}"
OBJECT_STORE_SECRET_KEY="${OBJECT_STORE_SECRET_KEY:-valtimo-local-dev}"

read -r store_host store_port <<<"$(python3 -c 'import sys
from urllib.parse import urlsplit
u = urlsplit(sys.argv[1]); print(u.hostname, u.port or 80)' "$OBJECT_STORE")"

# Inside the compose network `object-store` resolves and plain curl is enough. From a laptop it
# does not, and rewriting the URL would invalidate the signature — so keep the URL exactly as
# minted and point the connection at the published port instead. This is why docker-compose.yaml
# publishes 9000 at all.
store_curl=(curl)
if ! python3 -c 'import socket,sys; socket.getaddrinfo(sys.argv[1], None)' "$store_host" \
     > /dev/null 2>&1; then
  store_curl=(curl --resolve "$store_host:$store_port:127.0.0.1")
fi

token() {  # direct access grant on the public console client; valtimo-console has it enabled
  curl -fsS -d client_id=valtimo-console -d grant_type=password \
       -d "username=$1" -d "password=$2" \
       "$KEYCLOAK/realms/valtimo/protocol/openid-connect/token" \
    | python3 -c 'import sys,json;print(json.load(sys.stdin)["access_token"])'
}
ADMIN=$(token admin admin)
api() { curl -sS -H "Authorization: Bearer $ADMIN" "$@"; }

# 0. The bucket Valtimo writes into. In a real deployment it is provisioned alongside the
#    cluster; locally nothing else creates it, and Valtimo never will — PutObject against a
#    missing bucket is a 404 NoSuchBucket, not an auto-create. This is the one call in the repo
#    that needs the store's own credentials, and the only reason the script has them. The name
#    has to match AWS_S3_BUCKETNAME on valtimo-backend.
#
#    409 BucketAlreadyOwnedByYou is the ordinary answer on every run but the first, so both
#    success codes are spelled out rather than swallowing every failure with `|| true`, which
#    would hide a store that is unreachable or a credential that does not authenticate.
echo "→ ensuring the object store bucket"
bucket_status=$("${store_curl[@]}" -sS -o /dev/null -w '%{http_code}' -X PUT \
    --aws-sigv4 "aws:amz:$OBJECT_STORE_REGION:s3" \
    --user "$OBJECT_STORE_ACCESS_KEY:$OBJECT_STORE_SECRET_KEY" \
    "$OBJECT_STORE/valtimo")
case "$bucket_status" in
  200|409) ;;
  *) echo "   could not create the bucket at $OBJECT_STORE/valtimo (HTTP $bucket_status)" >&2
     exit 1 ;;
esac

# 0b. The external plugin host, the Ruggespraak package on it, and the configuration the case tab
#     points at.
#
#     Ahead of the case import rather than after it, and that ordering is forced: an
#     `external_plugin` case tab's contentKey *is* `{configurationId}[:{bundleKey}]`, so the
#     configuration has to exist before the zip in step 1 is built. Probed at 13.53.0: POST
#     /configuration ignores a client-supplied `id` and mints its own, and PUT /configuration/{id}
#     404s rather than upserting, so the id cannot be pinned to a constant and step 1 has to
#     substitute it.
#
#     Every call has to be idempotent, because this script is also the demo reset. Two of the three
#     are not idempotent by default:
#       - POST /host does NOT dedupe. Re-posting the same baseUrl answers 201 with a *second* host,
#         which then polls the same plugin host alongside the first. So look the host up and reuse.
#       - POST /upload without `overwrite` answers 409 PLUGIN_VERSION_EXISTS even for byte-identical
#         content. With `overwrite=true` an identical re-upload is a 201 no-op, and differing bytes
#         land as a pending hash the admin must re-accept — which is the review step working, not a
#         failure to swallow.
EXTERNAL_PLUGIN="$VALTIMO/api/management/v1/external-plugin"

echo "→ ensuring the external plugin host"
plugin_host_id=$(api "$EXTERNAL_PLUGIN/host" \
  | python3 -c 'import sys, json
hosts = json.load(sys.stdin)
match = [h for h in hosts if h["baseUrl"] == sys.argv[1]]
print(match[0]["id"] if match else "")' "$PLUGIN_HOST_BASE_URL")

if [ -n "$plugin_host_id" ]; then
  echo "   reusing $plugin_host_id ($PLUGIN_HOST_BASE_URL)"
else
  # gzacCallbackBaseUrl is how the sandbox reaches Valtimo back, so it is container-facing even
  # when this script runs from a laptop: the caller is the plugin host, never us.
  plugin_host_id=$(api -X POST -H 'Content-Type: application/json' \
      -d "$(python3 -c 'import json, sys
print(json.dumps({
    "name": sys.argv[1],
    "kind": "PLUGIN_HOST",
    "baseUrl": sys.argv[2],
    "secret": sys.argv[3],
    "gzacCallbackBaseUrl": "http://valtimo-backend:8080",
    "frontendOrigins": json.loads(sys.argv[4]),
}))' "$PLUGIN_HOST_NAME" "$PLUGIN_HOST_BASE_URL" "$PLUGIN_HOST_ADMIN_TOKEN" \
     "$PLUGIN_HOST_FRONTEND_ORIGINS")" \
      "$EXTERNAL_PLUGIN/host" \
    | python3 -c 'import sys, json
answer = json.load(sys.stdin)
if "id" not in answer:
    sys.exit("   could not register the plugin host: %s" % json.dumps(answer)[:400])
print(answer["id"])')
  echo "   registered $plugin_host_id ($PLUGIN_HOST_BASE_URL)"
fi

echo "→ uploading $RUGGESPRAAK_PACKAGE"
api -X POST -F "file=@$RUGGESPRAAK_PACKAGE" \
    "$EXTERNAL_PLUGIN/host/$plugin_host_id/upload?overwrite=true" \
  | python3 -c 'import sys, json
answer = json.load(sys.stdin)
if "pluginId" not in answer:
    sys.exit("   the plugin host rejected the upload: %s" % json.dumps(answer)[:400])
print("   %s@%s %s" % (answer["pluginId"], answer["version"], answer["contentHash"]))'

# Discovery is a poll on a fixed interval (valtimo.external-plugin.polling.rate, PT60S), so the
# definition a configuration needs does not exist the instant the upload returns. An upload made
# through Valtimo's own management API is in practice picked up within seconds rather than at the
# next full interval, but the wait is real and the echo is so a pause does not read as a hang. The
# loop gives it 150s — comfortably past one interval — and then fails rather than carrying on with
# no definitionId, because that is what a host Valtimo cannot reach looks like from here.
echo "→ waiting for Valtimo to discover $RUGGESPRAAK_PLUGIN_ID@$RUGGESPRAAK_VERSION (polled every 60s)"
ruggespraak_definition_id=
for _ in $(seq 1 30); do
  ruggespraak_definition_id=$(api "$EXTERNAL_PLUGIN/definition" \
    | python3 -c 'import sys, json
plugin_id, version = sys.argv[1], sys.argv[2]
match = [d for d in json.load(sys.stdin)
         if d["pluginId"] == plugin_id and d["version"] == version and not d["awaitingDiscovery"]]
print(match[0]["id"] if match else "")' "$RUGGESPRAAK_PLUGIN_ID" "$RUGGESPRAAK_VERSION")
  [ -z "$ruggespraak_definition_id" ] || break
  sleep 5
done
if [ -z "$ruggespraak_definition_id" ]; then
  echo "   $RUGGESPRAAK_PLUGIN_ID@$RUGGESPRAAK_VERSION never appeared under $EXTERNAL_PLUGIN/definition." >&2
  echo "   Check that plugin-host is healthy and that valtimo-backend can reach $PLUGIN_HOST_BASE_URL." >&2
  exit 1
fi
echo "   $ruggespraak_definition_id"

# A package whose bytes changed under an already-accepted version arrives as a pending hash and
# serves nothing until an admin re-accepts it. Only then — accept-content answers 500 when there is
# nothing pending, so it is not a call to make unconditionally.
api "$EXTERNAL_PLUGIN/definition/$ruggespraak_definition_id" > /tmp/$KEY.ruggespraak-definition.json
if python3 -c 'import sys, json
sys.exit(0 if json.load(open(sys.argv[1]))["requiresReacceptance"] else 1)' \
     /tmp/$KEY.ruggespraak-definition.json; then
  echo "→ re-accepting the changed package content"
  api -X POST -H 'Content-Type: application/json' \
      -d "$(python3 -c 'import json, sys
definition = json.load(open(sys.argv[1]))
print(json.dumps({"contentHash": definition["pendingContentHash"] or definition["contentHash"]}))' \
        /tmp/$KEY.ruggespraak-definition.json)" \
      "$EXTERNAL_PLUGIN/definition/$ruggespraak_definition_id/accept-content" > /dev/null
fi

# The configuration is the permission grant as much as the settings bag, and this one grants
# exactly what the discovered manifest asks for — read from the definition rather than restated
# here, so the grant cannot drift from the package. That makes the content hash above the thing
# doing the reviewing: a repacked plugin asking for more would be granted more, but only after it
# arrived as a pending hash this script had to re-accept.
#
# Reused by title when it already exists, because its id is what the case tab points at and a
# second configuration would leave the imported tab naming the first.
echo "→ ensuring the $RUGGESPRAAK_TITLE configuration"
RUGGESPRAAK_CONFIGURATION_ID=$(api "$EXTERNAL_PLUGIN/configuration" \
  | python3 -c 'import sys, json
definition_id, title = sys.argv[1], sys.argv[2]
match = [c for c in json.load(sys.stdin)
         if c["definitionId"] == definition_id and c["title"] == title]
print(match[0]["id"] if match else "")' "$ruggespraak_definition_id" "$RUGGESPRAAK_TITLE")

if [ -n "$RUGGESPRAAK_CONFIGURATION_ID" ]; then
  echo "   reusing $RUGGESPRAAK_CONFIGURATION_ID"
else
  RUGGESPRAAK_CONFIGURATION_ID=$(api -X POST -H 'Content-Type: application/json' \
      -d "$(python3 -c 'import json, sys
definition = json.load(open(sys.argv[1]))
permissions = definition["manifest"]["permissions"]
print(json.dumps({
    "definitionId": definition["id"],
    "title": sys.argv[2],
    "properties": {},
    "grantedCapabilities": permissions["capabilities"],
    "grantedEndpoints": permissions["endpoints"],
    "grantedEvents": [{"eventType": e} for e in definition["manifest"].get("eventSubscriptions", [])],
}))' /tmp/$KEY.ruggespraak-definition.json "$RUGGESPRAAK_TITLE")" \
      "$EXTERNAL_PLUGIN/configuration" \
    | python3 -c 'import sys, json
answer = json.load(sys.stdin)
if "id" not in answer:
    sys.exit("   could not create the configuration: %s" % json.dumps(answer)[:400])
print(answer["id"])')
  echo "   created $RUGGESPRAAK_CONFIGURATION_ID"
fi

# 1. Case definition, document definition, statuses, BPMN, links — one multipart upload.
#    The zip is the classpath layout, zipped; ValtimoImportService reads its entries directly
#    and needs no manifest.
#
#    Staged into a temp directory first, because one entry is templated: the Ruggespraak case tab's
#    contentKey carries the configuration id minted in step 0b, which is new on every stack and
#    cannot be committed. The committed JSON holds the literal ${RUGGESPRAAK_CONFIGURATION_ID} and
#    the substitution happens on the copy, so the working tree never changes and a re-run is clean.
echo "→ importing case definition"
rm -f /tmp/$KEY.case.zip
case_stage=$(mktemp -d)
cp -R case/config "$case_stage/config"
python3 - "$case_stage/config" "$RUGGESPRAAK_CONFIGURATION_ID" <<'PY'
import pathlib, sys
root, configuration_id = sys.argv[1], sys.argv[2]
token = "${RUGGESPRAAK_CONFIGURATION_ID}"
substituted = []
for path in sorted(pathlib.Path(root).rglob("*.json")):
    text = path.read_text(encoding="utf-8")
    if token in text:
        path.write_text(text.replace(token, configuration_id), encoding="utf-8")
        substituted.append(path.name)
if not substituted:
    sys.exit("   %s appears in no staged case file — the Ruggespraak tab would import with a "
             "literal placeholder as its contentKey" % token)
print("   %s → %s in %s" % (token, configuration_id, ", ".join(substituted)))
PY
( cd "$case_stage" && zip -qr /tmp/$KEY.case.zip config )
rm -rf "$case_stage"
#    Checked rather than echoed, now that one of these files is generated: a rejected tab answers
#    500 with the reason in the body, and an import that carried on regardless would leave every
#    later step green over a case with no Ruggespraak tab on it. A success answers the imported
#    definition's id, which is the thing to assert on.
api -X POST -F "file=@/tmp/$KEY.case.zip" "$VALTIMO/api/management/v1/case/import" \
  | python3 -c 'import sys, json
answer = json.load(sys.stdin)
if "caseDefinitionId" not in answer:
    sys.exit("   the case import was refused: %s" % json.dumps(answer)[:400])
print("   %s" % json.dumps(answer["caseDefinitionId"]))'

# 2. The roles. 409 when one already exists, which is fine.
#
#    Two of them, and they answer the case-visibility question differently: a partner sees the
#    cases that name them, a coordinator sees every case of the definition. That difference is
#    the empty `conditions` in role-zin-coordinator.json, and it is the first thing in this stack
#    that $.participants does not decide.
echo "→ creating the portal roles"
for role in ROLE_EXTERNAL_PARTNER ROLE_ZIN_COORDINATOR; do
  api -X POST -H 'Content-Type: application/json' \
      -d "{\"roleKey\":\"$role\"}" \
      "$VALTIMO/api/management/v1/roles" > /dev/null || true
  echo "   $role"
done

# 3. Their permissions. Full replace of one role's rows per call, each in one transaction.
#
#    `modify` on JsonSchemaDocument is what lets a partner put a file on a case:
#    POST /api/v1/document/{id}/resource/{id} authorizes MODIFY on the *document*, not on any
#    file-shaped resource type. ResourcePermission looks like the right grant and is not — the
#    management API silently rewrites it to ZgwDocument, which governs the Documenten API path
#    this stack does not run, so the row would authorize nothing.
#
#    The cost: `modify` also admits PUT /api/v1/document, so a partner holding a Valtimo token
#    could rewrite the content — including `participants` — of a case they already participate
#    in. Visibility is unchanged, the portal exposes no content-modify endpoint, and the browser
#    never holds a Valtimo token. Narrowing it needs an action distinct from MODIFY, which does
#    not exist in 13.53.0.
#
#    Tasks are offered to an organisation's team (step 3d). Claiming one is
#    POST /api/v1/task/{id}/assign with the user's own Keycloak id, and 13.53.0 compares that id
#    with the *username*, so the `claim` branch never matches and Valtimo falls back to `assign`
#    + `assignable` — hence those two, scoped to tasks whose candidate group is one of the user's
#    teams. `assignable` resolves ${currentUserTeams} for the acting user, not the assignee, so
#    a team member could also hand a team task to anyone; the portal only ever self-claims.
#    `complete` is scoped to the assignee: Valtimo's form submission checks nothing else.
echo "→ pushing permissions"
api -X PUT -H 'Content-Type: application/json' \
    --data-binary @permissions/role-external-partner.json \
    "$VALTIMO/api/management/v1/roles/ROLE_EXTERNAL_PARTNER/permissions" > /dev/null
api -X PUT -H 'Content-Type: application/json' \
    --data-binary @permissions/role-zin-coordinator.json \
    "$VALTIMO/api/management/v1/roles/ROLE_ZIN_COORDINATOR/permissions" > /dev/null

# 3b. The Keycloak side: the personas, their realm roles, and the claim that carries them.
#
#     imports/keycloak/realm.json already describes all of it, but --import-realm only imports
#     into an empty Keycloak database, so an existing stack would never pick any of it up.
#     Everything below is reconciled here instead, and every call is idempotent.
#
#     ROLE_USER is what gets a persona past Valtimo's s3-resource module, which gates its whole
#     REST surface — the pre-signed URL, the registration and the resource lookup — on
#     hasAuthority('ROLE_USER') at the HTTP layer, before PBAC is consulted at all. Without it a
#     token gets a bare 403 that no permission entry can lift. It carries no PBAC rows of its own
#     in this stack, so it grants route access and nothing else; every case-scoped decision stays
#     with the two roles above.
echo "→ ensuring the portal personas in Keycloak"
KC_ADMIN=$(curl -fsS -d client_id=admin-cli -d grant_type=password \
             -d "username=${KEYCLOAK_ADMIN:-admin}" -d "password=${KEYCLOAK_ADMIN_PASSWORD:-admin}" \
             "$KEYCLOAK/realms/master/protocol/openid-connect/token" \
           | python3 -c 'import sys,json;print(json.load(sys.stdin)["access_token"])')
kc() { curl -fsS -H "Authorization: Bearer $KC_ADMIN" "$@"; }

# kc_create <what> <url> <json>  — a POST that is allowed to find its object already there, and
# allowed nothing else: 409 is the ordinary answer on every run but the first, while a 401 or a
# 400 would otherwise sail past and leave a persona nobody can log in as.
kc_create() {
  local what=$1 url=$2 body=$3 code
  code=$(curl -sS -o /dev/null -w '%{http_code}' -X POST \
         -H "Authorization: Bearer $KC_ADMIN" -H 'Content-Type: application/json' \
         -d "$body" "$url")
  case "$code" in
    200|201|204|409) ;;
    *) echo "   could not create $what (HTTP $code)" >&2; exit 1 ;;
  esac
}

kc_create "ROLE_ZIN_COORDINATOR" "$KEYCLOAK/admin/realms/valtimo/roles" \
  '{"name":"ROLE_ZIN_COORDINATOR","description":"Zorginstituut coordinator in the Partner Portal"}'

kc_create "the coordinator persona" "$KEYCLOAK/admin/realms/valtimo/users" \
  '{"username":"r.dekker@zinl.nl","email":"r.dekker@zinl.nl","firstName":"Ruben",
    "lastName":"Dekker","enabled":true,"emailVerified":true,
    "attributes":{"organisatie":["Zorginstituut Nederland"]},
    "credentials":[{"type":"password","value":"demo","temporary":false}]}'

# The partners the TSG case adds to the first four. realm.json has them too, but an existing
# Keycloak never re-imports it.
kc_create "the ziekenhuizen persona" "$KEYCLOAK/admin/realms/valtimo/users" \
  '{"username":"h.mulder@ziekenhuizen.test","email":"h.mulder@ziekenhuizen.test","firstName":"Hans",
    "lastName":"Mulder","enabled":true,"emailVerified":true,
    "attributes":{"organisatie":["Inkooporganisaties (ziekenhuizen)"]},
    "credentials":[{"type":"password","value":"demo","temporary":false}]}'
kc_create "the war persona" "$KEYCLOAK/admin/realms/valtimo/users" \
  '{"username":"w.hendriks@war.test","email":"w.hendriks@war.test","firstName":"Wim",
    "lastName":"Hendriks","enabled":true,"emailVerified":true,
    "attributes":{"organisatie":["Wetenschappelijke Adviesraad (WAR)"]},
    "credentials":[{"type":"password","value":"demo","temporary":false}]}'
kc_create "the acp persona" "$KEYCLOAK/admin/realms/valtimo/users" \
  '{"username":"a.kok@acp.test","email":"a.kok@acp.test","firstName":"Anouk",
    "lastName":"Kok","enabled":true,"emailVerified":true,
    "attributes":{"organisatie":["Adviescommissie Pakket (ACP)"]},
    "credentials":[{"type":"password","value":"demo","temporary":false}]}'

# The portal reads a coordinator's role off the ID token, because that is the only token it holds
# as claims: it makes no userinfo call. Keycloak's stock `realm roles` mapper writes
# realm_access.roles into the *access* token alone, so the portal's own client needs a second
# mapper for the same claim. Without it `role:` matches nobody and the coordinator opens a form
# with no writable compartment in it.
PP_CLIENT=$(kc "$KEYCLOAK/admin/realms/valtimo/clients?clientId=partner-portal" \
          | python3 -c 'import sys,json;print(json.load(sys.stdin)[0]["id"])')
kc_create "the realm-roles id-token mapper" \
  "$KEYCLOAK/admin/realms/valtimo/clients/$PP_CLIENT/protocol-mappers/models" \
  '{"name":"realm roles (id token)","protocol":"openid-connect",
    "protocolMapper":"oidc-usermodel-realm-role-mapper",
    "config":{"claim.name":"realm_access.roles","jsonType.label":"String",
              "multivalued":"true","id.token.claim":"true","access.token.claim":"false"}}'

ROLE_USER_JSON=$(kc "$KEYCLOAK/admin/realms/valtimo/roles/ROLE_USER")
ROLE_EXTERNAL_PARTNER_JSON=$(kc "$KEYCLOAK/admin/realms/valtimo/roles/ROLE_EXTERNAL_PARTNER")
ROLE_ZIN_COORDINATOR_JSON=$(kc "$KEYCLOAK/admin/realms/valtimo/roles/ROLE_ZIN_COORDINATOR")
kc "$KEYCLOAK/admin/realms/valtimo/users?max=200" \
  | python3 -c 'import sys,json
for u in json.load(sys.stdin):
    print(u["id"], u["username"])' \
  | while read -r uid username; do
      case "$username" in
        *@farmabv.nl|*@neurologie.nl|*@zn.nl|*@hoofdpijnvereniging.nl|*@ziekenhuizen.test|*@war.test|*@acp.test)
          portal_role=$ROLE_EXTERNAL_PARTNER_JSON ;;
        *@zinl.nl)
          portal_role=$ROLE_ZIN_COORDINATOR_JSON ;;
        *) continue ;;
      esac
      # Idempotent: Keycloak answers 204 whether or not the mappings were already there.
      kc -X POST -H 'Content-Type: application/json' -d "[$ROLE_USER_JSON,$portal_role]" \
         "$KEYCLOAK/admin/realms/valtimo/users/$uid/role-mappings/realm" > /dev/null
      echo "   $username"
    done

# 3c. Team management and case widgets for the admin.
#
#     The image's default PBAC (config/pbac/all.permission.json) gives ROLE_ADMIN no rows on
#     Team at all, so even the admin gets 403 on POST /api/v1/team. Nor on CaseWidgetTabWidget:
#     the admin sees a case's widget tabs but every widget on them answers 403. ROLE_ADMIN's rows are a full
#     replace like any role's, so read them, append what is missing and write the whole set back
#     — and only when something was missing, so a re-run changes nothing. The shape is checked
#     before writing: a PUT of anything unexpected would strip the admin of its permissions.
echo "→ ensuring team management and case widgets for ROLE_ADMIN"
api "$VALTIMO/api/management/v1/roles/ROLE_ADMIN/permissions" > /tmp/$KEY.admin-permissions.json
python3 - /tmp/$KEY.admin-permissions.json <<'PY'
import json, sys
path = sys.argv[1]
rows = json.load(open(path))
if not isinstance(rows, list) or not rows or not all(
        isinstance(r, dict) and "resourceType" in r and r.get("actions") for r in rows):
    sys.exit("   unexpected ROLE_ADMIN permission format, not touching it: %s" % json.dumps(rows)[:200])
wanted = {"com.ritense.team.domain.Team": ("view", "view_list", "create", "modify", "delete", "assign"),
          "com.ritense.case_.domain.tab.CaseWidgetTabWidget": ("view",)}
added = []
for resource, actions in wanted.items():
    have = {a for r in rows if r["resourceType"] == resource and not r.get("conditions") for a in r["actions"]}
    missing = [a for a in actions if a not in have]
    if missing:
        rows.append({"resourceType": resource, "actions": missing, "conditions": []})
        added.append("%s %s" % (resource.rsplit(".", 1)[1], ", ".join(missing)))
json.dump(rows if added else None, open(path, "w"))
print("   adding %s" % "; ".join(added) if added else "   already in place")
PY
if [ "$(cat /tmp/$KEY.admin-permissions.json)" != "null" ]; then
  api -X PUT -H 'Content-Type: application/json' \
      --data-binary @/tmp/$KEY.admin-permissions.json \
      "$VALTIMO/api/management/v1/roles/ROLE_ADMIN/permissions" > /dev/null
fi

# 3d. One Valtimo team per partner organisation, from teams.json.
#
#     A task is offered to an organisation by naming its team key as the user task's candidate
#     group; with autoAssignTasks on the case definition Valtimo then sets the task's team when
#     the task is created. So the teams must exist before step 5 seeds, and tasks created before
#     a team existed never get one. Teams are importable but their members are not, so both go
#     through the REST API — create-or-update the team, then add whichever members are missing.
echo "→ ensuring the partner teams"
python3 - "$VALTIMO" "$ADMIN" teams.json <<'PY'
import json, sys, urllib.request, urllib.error
valtimo, token, teams_file = sys.argv[1:4]
def call(method, path, body=None):
    req = urllib.request.Request(valtimo + path, method=method,
                                 data=None if body is None else json.dumps(body).encode(),
                                 headers={"Authorization": "Bearer " + token,
                                          "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req) as r:
            raw = r.read()
            return r.status, json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        return e.code, None
for t in json.load(open(teams_file)):
    status, _ = call("GET", "/api/v1/team/%s" % t["key"])
    if status == 200:
        status, _ = call("PUT", "/api/v1/team/%s" % t["key"], {"key": t["key"], "title": t["title"]})
    else:
        status, _ = call("POST", "/api/v1/team", {"key": t["key"], "title": t["title"]})
    if status not in (200, 201):
        sys.exit("   could not create or update team %s (HTTP %s)" % (t["key"], status))
    status, page = call("GET", "/api/v1/team/%s/user?page=0&size=200" % t["key"])
    if status != 200:
        sys.exit("   could not list the members of team %s (HTTP %s)" % (t["key"], status))
    present = {u["username"] for u in page["content"]}
    for username in t["members"]:
        if username not in present:
            status, _ = call("POST", "/api/v1/team/%s/user" % t["key"], {"username": username})
            if status not in (200, 201):
                sys.exit("   could not add %s to team %s (HTTP %s)" % (username, t["key"], status))
    print("   %s (%s): %s" % (t["key"], t["title"], ", ".join(t["members"])))
PY

# 3e. Dashboards, from dashboard/*.dashboard.json (Valtimo's own dashboard deploy format). The
#     stock image reads no classpath of ours, so they go in through the management API instead:
#     a dashboard's key is derived from its title, and a re-run replaces it whole rather than
#     patching widget by widget.
echo "→ ensuring the dashboards"
for f in dashboard/*.dashboard.json; do
  [ -e "$f" ] || continue
  python3 - "$f" "$VALTIMO" "$ADMIN" <<'PY'
import json, sys, urllib.error, urllib.request
spec, valtimo, tok = json.load(open(sys.argv[1])), sys.argv[2], sys.argv[3]
def call(method, path, body=None):
    req = urllib.request.Request(valtimo + "/api/management/v1/dashboard" + path, method=method,
        data=None if body is None else json.dumps(body).encode(),
        headers={"Authorization": "Bearer " + tok, "Content-Type": "application/json"})
    try:
        raw = urllib.request.urlopen(req).read()
        return 200, json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode()[:300]
if call("GET", "/" + spec["key"])[0] == 200:
    call("DELETE", "/" + spec["key"])
code, made = call("POST", "", {"title": spec["title"], "description": spec.get("description", "")})
if code != 200 or made["key"] != spec["key"]:
    sys.exit("   could not create dashboard %s: %s %s" % (spec["key"], code, made))
for w in spec["widgetConfigurations"]:
    body = {k: w[k] for k in ("title", "dataSourceKey", "dataSourceProperties", "displayType", "displayTypeProperties", "url") if k in w}
    code, answer = call("POST", "/%s/widget-configuration" % spec["key"], body)
    if code != 200:
        sys.exit("   could not add widget %s to %s: %s %s" % (w["key"], spec["key"], code, answer))
print("   %s (%d widgets)" % (spec["title"], len(spec["widgetConfigurations"])))
PY
done

# 4. Reset: delete any documents already seeded for this case definition, so re-running this
#    script (the demo reset) always ends on the same four cases instead of accumulating more
#    each time. DocumentPreDeleteEvent lets the process-document module clean up the linked
#    process instance first, so this is safe even for documents with a running process.
#    Deleting a document drops its relatedFiles rows with it; the objects themselves stay in the
#    bucket, which is a demo-grade leak and deliberately not swept.
echo "→ clearing previously seeded cases"
api -X POST -H 'Content-Type: application/json' -d "{\"definitionName\":\"$KEY\"}" \
    "$VALTIMO/api/v1/document-search?page=0&size=200" \
  | python3 -c 'import sys,json
for d in json.load(sys.stdin)["content"]:
    print(d["id"])' \
  | while read -r id; do
      [ -z "$id" ] || api -X DELETE "$VALTIMO/api/v1/document/$id" > /dev/null
    done

# Puts one file on a case, the way Valtimo's s3-resource is designed to be used:
#
#   1. GET  /api/v1/resource/pre-signed-url/{name}   Valtimo mints the object key and signs a PUT
#   2. PUT  the bytes straight at the object store   (no bucket credentials needed here)
#   3. PUT  /api/v1/resource                         registers the now-existing object → a UUID
#   4. POST /api/v1/document/{id}/resource/{id}      attaches that UUID to the case
#
# The other candidate — POST /api/v1/resource/temp and register the temp id — cannot work:
# `register` derives `extension` from the key and rejects a blank one, and a temp id has none.
# Forcing an extension gets past validation and is worse, because register never checks the
# object exists: it would store a resource whose bytes live in Valtimo's container /tmp.
# scripts/check-files.sh asserts that, so a Valtimo upgrade changing it fails a check rather
# than producing a silent 404.
attach_file() {
  local doc=$1 path=$2 name signed key size rid
  name=$(basename "$path")
  size=$(wc -c < "$path" | tr -d ' ')

  signed=$(api "$VALTIMO/api/v1/resource/pre-signed-url/$(
      python3 -c 'import sys,urllib.parse;print(urllib.parse.quote(sys.argv[1]))' "$name")")
  # Verbatim — not one character of the URL may change, or the signature stops matching.
  "${store_curl[@]}" -fsS -X PUT --data-binary @"$path" "$signed" -o /dev/null

  # The key is everything after the bucket segment, URL-decoded — Valtimo stores it decoded.
  key=$(python3 -c 'import sys
from urllib.parse import urlsplit, unquote
print(unquote(urlsplit(sys.argv[1]).path.split("/", 2)[2]))' "$signed")

  rid=$(api -X PUT -H 'Content-Type: application/json' \
        -d "$(python3 -c 'import json,sys
print(json.dumps({"key": sys.argv[1], "name": sys.argv[2], "sizeInBytes": int(sys.argv[3])}))' \
          "$key" "$name" "$size")" \
        "$VALTIMO/api/v1/resource" \
      | python3 -c 'import sys,json;print(json.load(sys.stdin)["id"])')

  # A bodyless POST is a 415 here: the controller consumes JSON, so send an empty object.
  api -X POST -H 'Content-Type: application/json' -d '{}' \
      "$VALTIMO/api/v1/document/$doc/resource/$rid" > /dev/null
  echo "      $name"
}

# 5. Seed cases. Each starts the process, which sets the status and offers the case's tasks to
#    their teams. A seed's deadlines are day offsets, turned into dates here, so every reset has
#    the same mix of overdue and upcoming tasks whenever it runs.
# 6. …and then the files that belong on it, from seed/files/<key>/, where <key> is the seed
#    file's own name minus its ordering prefix. A case with no directory simply gets none.
echo "→ seeding cases"
seed_body=$(mktemp)
seed_done=$(mktemp)
completions=$(mktemp)
trap 'rm -f "$seed_body" "$seed_done" "$completions"' EXIT
for f in seed/*.json; do
  base=$(basename "$f" .json)       # 01-velatrimab-nsclc
  key=${base#*-}                    # velatrimab-nsclc
  echo "   $base"
  python3 - "$f" "$seed_done" > "$seed_body" <<'PY'
import datetime, json, re, sys
today = datetime.date.today()
# "{{vandaag+10}}" anywhere in a seed, a completed task's answers included, is a date that many
# days from today, so a deadline a seed sets through a task form does not go stale either.
def dated(node):
    if isinstance(node, dict):
        return {k: dated(v) for k, v in node.items()}
    if isinstance(node, list):
        return [dated(v) for v in node]
    m = re.fullmatch(r"\{\{vandaag([+-]\d+)?\}\}", node) if isinstance(node, str) else None
    return (today + datetime.timedelta(days=int(m.group(1) or 0))).isoformat() + "T00:00:00Z" if m else node
seed = dated(json.load(open(sys.argv[1])))
json.dump(seed.pop("afgerondeTaken", []), open(sys.argv[2], "w"))
deadlines = seed["request"]["content"].get("deadlines", {})
for task, value in deadlines.items():
    if isinstance(value, int):
        deadlines[task] = (today + datetime.timedelta(days=value)).isoformat()
json.dump(seed, sys.stdout, ensure_ascii=False)
PY
  doc=$(api -X POST -H 'Content-Type: application/json' --data-binary @"$seed_body" \
        "$VALTIMO/api/v1/process-document/operation/new-document-and-start-process" \
      | python3 -c 'import sys,json
r = json.load(sys.stdin)
e = r.get("errors") or []
sys.exit("FAILED: %s" % e) if e else print(r["document"]["id"])')
  python3 -c 'import json,sys
for t in json.load(open(sys.argv[1])): print(json.dumps({"doc": sys.argv[2], "case": sys.argv[3], **t}))' \
    "$seed_done" "$doc" "$base" >> "$completions"

  [ -d "seed/files/$key" ] || continue
  for file in "seed/files/$key"/*; do
    # An empty directory leaves the glob unexpanded, so test before using it.
    [ -e "$file" ] || continue
    attach_file "$doc" "$file"
  done
done

# 7. Tasks a seed lists under `afgerondeTaken`, completed by the persona named in `door`. It has to
#    be that persona's own claim and submit: the case audit credits whoever submitted, and that is
#    what the portal shows as "afgerond door".
echo "→ completing seeded tasks"
while IFS= read -r line; do
  user=$(python3 -c 'import json,sys;print(json.loads(sys.argv[1])["door"])' "$line")
  PERSONA_TOKEN=$(token "$user" "${PERSONA_PASSWORD:-demo}") \
  python3 - "$line" "$VALTIMO" <<'PY'
import base64, json, os, sys, urllib.request
entry, valtimo = json.loads(sys.argv[1]), sys.argv[2]
tok = os.environ["PERSONA_TOKEN"]
def call(method, path, body=None):
    req = urllib.request.Request(valtimo + path, method=method,
        data=None if body is None else json.dumps(body).encode(),
        headers={"Authorization": "Bearer " + tok, "Content-Type": "application/json"})
    raw = urllib.request.urlopen(req).read()
    return json.loads(raw) if raw else None
payload = tok.split(".")[1]
sub = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))["sub"]
# A partner's task is offered to their team; a coordinator's to their role, which only OPEN lists,
# or already to them (the case assigns its next tasks to whoever worked the last one), which MINE lists.
tasks = [t for f in ("TEAM", "OPEN", "MINE") for t in call("GET", f"/api/v2/task?filter={f}&size=200")["content"]]
task = next((t for t in tasks if t.get("taskDefinitionKey") == entry["taak"]
             and t.get("businessKey") == entry["doc"]), None)
if task is None:
    sys.exit(f"FAILED: no open task {entry['taak']} for {entry['door']} on {entry['case']}")
call("POST", f"/api/v1/task/{task['id']}/assign", {"assignee": sub})
link = call("GET", f"/api/v2/process-link/task/{task['id']}")
r = call("POST", f"/api/v1/process-link/{link['processLinkId']}/form/submission"
                 f"?documentId={entry['doc']}&taskInstanceId={task['id']}", entry["antwoorden"])
if r and r.get("errors"):
    sys.exit(f"FAILED: {r['errors']}")
print(f"   {entry['taak']} ({entry['case']}): {entry['door']}")
PY
done < "$completions"

echo "✓ bootstrap complete"
