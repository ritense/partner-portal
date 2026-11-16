#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

# Default is the host's view; the demo reset runs this same script inside pp-backend and passes
# KEYCLOAK_URL=http://keycloak:8081/auth instead. Either is fine, because nothing below presents
# a token anywhere but back to the host it asked for it — which is the whole of the two-hostname
# problem the portal's own OIDC client has to work much harder to avoid (see docker-compose.yaml).
KEYCLOAK="${KEYCLOAK_URL:-http://localhost:8081/auth}"
VALTIMO="${VALTIMO_URL:-http://localhost:8080}"
KEY=tsg-instroom

# The object store, addressed exactly as Valtimo addresses it. Every pre-signed URL Valtimo mints
# names this authority, and the store checks the SigV4 signature — which covers the Host header —
# so the URL cannot be re-pointed at localhost the way it could against a store that ignored
# signatures. It is used verbatim instead, and only the TCP connection is redirected; see
# store_curl below.
OBJECT_STORE="${OBJECT_STORE_URL:-http://object-store:9000}"
# Needed for exactly one call, the CreateBucket in step 0. Defaults match docker-compose.yaml.
OBJECT_STORE_REGION="${OBJECT_STORE_REGION:-eu-west-1}"
OBJECT_STORE_ACCESS_KEY="${OBJECT_STORE_ACCESS_KEY:-valtimo}"
OBJECT_STORE_SECRET_KEY="${OBJECT_STORE_SECRET_KEY:-valtimo-local-dev}"

read -r store_host store_port <<<"$(python3 -c 'import sys
from urllib.parse import urlsplit
u = urlsplit(sys.argv[1]); print(u.hostname, u.port or 80)' "$OBJECT_STORE")"

# Inside the compose network `object-store` resolves and plain curl is enough. From a laptop it
# does not, and rewriting the URL would invalidate the signature — so keep the URL, the Host
# header and therefore the signature exactly as minted, and point the connection at the
# published port instead. This is why docker-compose.yaml publishes 9000 at all.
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

# 0. The bucket Valtimo writes into. In a real deployment it is provisioned alongside the cluster
#    (exchange-rebuild's terraform does exactly this for its OVH buckets); locally nothing else
#    creates it, and Valtimo never will — the AWS SDK does not create buckets on write, and the
#    store does not auto-create one on PutObject either; that is a 404 NoSuchBucket. So this is
#    the one call in the whole repo that needs the store's own credentials, and the only reason
#    the script has them. The name has to match AWS_S3_BUCKETNAME on valtimo-backend.
#
#    `curl --aws-sigv4` signs it, which is also why nothing here names the store's vendor: this
#    is plain S3 and would work unchanged against MinIO or a real bucket.
#
#    409 BucketAlreadyOwnedByYou is the ordinary answer on every run but the first — it is what
#    S3 itself returns outside us-east-1 — so both success codes are spelled out rather than
#    swallowing every failure with `|| true`, which would hide a store that is not reachable or
#    a credential that does not authenticate.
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
#
#    `modify` on JsonSchemaDocument is what lets a partner put a file on a case:
#    POST /api/v1/document/{id}/resource/{id} authorizes MODIFY on the *document*, not on any
#    file-shaped resource type. Valtimo does register a resource type for files
#    (com.ritense.resource.authorization.ResourcePermission, field `caseDocumentId`), but it is
#    deprecated and the management API silently rewrites it to
#    com.ritense.documentenapi.authorization.ZgwDocument on save — which governs the Documenten
#    API path this stack does not run. Granting it would store a row that authorizes nothing.
#
#    The cost, stated rather than discovered: `modify` also admits PUT /api/v1/document, so a
#    partner holding a Valtimo token could rewrite the content of a case they already
#    participate in — including its `participants` array. Visibility is unchanged (the
#    $.participants rule still decides which cases exist for them), the portal exposes no
#    content-modify endpoint, and the browser never holds a Valtimo token. Narrowing this needs
#    a Valtimo-side action distinct from MODIFY, which does not exist in 13.53.0.
echo "→ pushing permissions"
api -X PUT -H 'Content-Type: application/json' \
    --data-binary @permissions/role-external-partner.json \
    "$VALTIMO/api/management/v1/roles/ROLE_EXTERNAL_PARTNER/permissions" > /dev/null

# 3b. ROLE_USER on each partner persona.
#
#     Valtimo's s3-resource module gates its whole REST surface — the pre-signed URL, the
#     registration and the resource lookup — on hasAuthority('ROLE_USER') at the HTTP layer,
#     before PBAC is consulted at all. Without it a partner's token gets a bare 403 that no
#     permission entry can lift. ROLE_USER carries no PBAC rows of its own in this stack, so it
#     grants route access and nothing else; every case-scoped decision stays with
#     ROLE_EXTERNAL_PARTNER.
#
#     imports/keycloak/realm.json already lists the role on all four personas, but --import-realm
#     only imports into an empty Keycloak database, so a stack that predates this change would
#     never pick it up. Reconciling here keeps one command enough.
echo "→ ensuring ROLE_USER on the partner personas"
KC_ADMIN=$(curl -fsS -d client_id=admin-cli -d grant_type=password \
             -d "username=${KEYCLOAK_ADMIN:-admin}" -d "password=${KEYCLOAK_ADMIN_PASSWORD:-admin}" \
             "$KEYCLOAK/realms/master/protocol/openid-connect/token" \
           | python3 -c 'import sys,json;print(json.load(sys.stdin)["access_token"])')
kc() { curl -fsS -H "Authorization: Bearer $KC_ADMIN" "$@"; }
ROLE_USER_JSON=$(kc "$KEYCLOAK/admin/realms/valtimo/roles/ROLE_USER")
kc "$KEYCLOAK/admin/realms/valtimo/users?max=200" \
  | python3 -c 'import sys,json
for u in json.load(sys.stdin):
    print(u["id"], u["username"])' \
  | while read -r uid username; do
      case "$username" in
        *@farmabv.nl|*@neurologie.nl|*@zn.nl|*@hoofdpijnvereniging.nl) ;;
        *) continue ;;
      esac
      # Idempotent: Keycloak answers 204 whether or not the mapping was already there.
      kc -X POST -H 'Content-Type: application/json' -d "[$ROLE_USER_JSON]" \
         "$KEYCLOAK/admin/realms/valtimo/users/$uid/role-mappings/realm" > /dev/null
      echo "   $username"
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
# The other candidate — POST /api/v1/resource/temp and register the temp id — does not work and
# cannot be made to: `register` derives `extension` from the key and rejects a blank one, and a
# temp id has no extension. Appending one gets past validation and is worse, because register
# never checks that the object exists: it would store a resource whose bytes live in Valtimo's
# container /tmp and never in the bucket. scripts/check-files.sh asserts both halves of that, so
# a Valtimo upgrade that changes it shows up as a failing check rather than as a silent 404.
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

# 5. Seed cases. Each starts the process, which sets the status and creates the section tasks.
# 6. …and then the files that belong on it, from seed/files/<key>/, where <key> is the seed
#    file's own name minus its ordering prefix. A case with no directory simply gets none.
echo "→ seeding cases"
for f in seed/*.json; do
  base=$(basename "$f" .json)       # 01-velatrimab-nsclc
  key=${base#*-}                    # velatrimab-nsclc
  echo "   $base"
  doc=$(api -X POST -H 'Content-Type: application/json' --data-binary @"$f" \
        "$VALTIMO/api/v1/process-document/operation/new-document-and-start-process" \
      | python3 -c 'import sys,json
r = json.load(sys.stdin)
e = r.get("errors") or []
sys.exit("FAILED: %s" % e) if e else print(r["document"]["id"])')

  [ -d "seed/files/$key" ] || continue
  for file in "seed/files/$key"/*; do
    # An empty directory leaves the glob unexpanded, so test before using it.
    [ -e "$file" ] || continue
    attach_file "$doc" "$file"
  done
done

echo "✓ bootstrap complete"
