#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

KEYCLOAK="${KEYCLOAK_URL:-http://localhost:8081/auth}"   # runs from the host
VALTIMO="${VALTIMO_URL:-http://localhost:8080}"
KEY=tsg-instroom

token() {  # direct access grant on the public console client; valtimo-console has it enabled
  curl -fsS -d client_id=valtimo-console -d grant_type=password \
       -d "username=$1" -d "password=$2" \
       "$KEYCLOAK/realms/valtimo/protocol/openid-connect/token" \
    | python3 -c 'import sys,json;print(json.load(sys.stdin)["access_token"])'
}
ADMIN=$(token admin admin)
api() { curl -sS -H "Authorization: Bearer $ADMIN" "$@"; }

# 1. Case definition, document definition, statuses, BPMN, links — one multipart upload.
#    The zip is the classpath layout, zipped; ValtimoImportService reads its entries directly
#    and needs no manifest.
echo "→ importing case definition"
rm -f /tmp/$KEY.case.zip
( cd case && zip -qr /tmp/$KEY.case.zip config )
api -X POST -F "file=@/tmp/$KEY.case.zip" "$VALTIMO/api/management/v1/case/import"
echo

# 2. The role. 409 when it already exists, which is fine.
echo "→ creating ROLE_EXTERNAL_PARTNER"
api -X POST -H 'Content-Type: application/json' \
    -d '{"roleKey":"ROLE_EXTERNAL_PARTNER"}' \
    "$VALTIMO/api/management/v1/roles" || true
echo

# 3. Its permissions. Full replace of this role's rows only, in one transaction.
echo "→ pushing permissions"
api -X PUT -H 'Content-Type: application/json' \
    --data-binary @permissions/role-external-partner.json \
    "$VALTIMO/api/management/v1/roles/ROLE_EXTERNAL_PARTNER/permissions" > /dev/null

# 4. Reset: delete any documents already seeded for this case definition, so re-running this
#    script (the demo reset) always ends on the same four cases instead of accumulating more
#    each time. DocumentPreDeleteEvent lets the process-document module clean up the linked
#    process instance first, so this is safe even for documents with a running process.
echo "→ clearing previously seeded cases"
api -X POST -H 'Content-Type: application/json' -d "{\"definitionName\":\"$KEY\"}" \
    "$VALTIMO/api/v1/document-search?page=0&size=200" \
  | python3 -c 'import sys,json
for d in json.load(sys.stdin)["content"]:
    print(d["id"])' \
  | while read -r id; do
      [ -z "$id" ] || api -X DELETE "$VALTIMO/api/v1/document/$id" > /dev/null
    done

# 5. Seed cases. Each starts the process, which sets the status and creates the section tasks.
echo "→ seeding cases"
for f in seed/*.json; do
  echo "   $(basename "$f")"
  api -X POST -H 'Content-Type: application/json' --data-binary @"$f" \
      "$VALTIMO/api/v1/process-document/operation/new-document-and-start-process" \
    | python3 -c 'import sys,json;r=json.load(sys.stdin);e=r.get("errors") or [];sys.exit("FAILED: %s"%e) if e else None'
done

echo "✓ bootstrap complete"
