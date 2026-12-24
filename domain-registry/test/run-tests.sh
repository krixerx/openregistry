#!/bin/sh
# Migrates a throwaway Postgres with the domain-registry image, applies the write fixture, runs
# registry_test.sql, then starts PostgREST as compose does and checks what it answers over HTTP:
# the anonymous role reads public lists only, and nothing else (no lookup, no write, no private
# schema, no OpenAPI document). Last, the frontend's nginx.conf in front of it: every refusal at
# /registry/ is the same fixed 404. Needs Docker and openssl; nothing is mounted.
#   domain-registry/test/run-tests.sh
set -eu

module=$(cd "$(dirname "$0")/.." && pwd)
repo=$(cd "$module/.." && pwd)
postgres_image=postgres:17.11-alpine3.24
postgrest_image=postgrest/postgrest:v16.8@sha256:ffef8afee67c1496cf617f21720073295ea5cf8809e8b9b9c1adbb58853f68fe
curl_image=curlimages/curl:8.24.0
name=domain-registry-test-$$
image=openregistry-domain-registry:test
secret=domain-registry-test-secret-0123456789abcdef

cleanup() {
  docker rm -f "$name-db" "$name-api" "$name-ingress" >/dev/null 2>&1 || true
  docker network rm "$name" >/dev/null 2>&1 || true
}
trap cleanup EXIT

docker network create "$name" >/dev/null
docker run -d --name "$name-db" --network "$name" -e POSTGRES_PASSWORD=test "$postgres_image" >/dev/null
docker build -q -t "$image" "$module" >/dev/null

i=0
until docker exec "$name-db" pg_isready -h 127.0.0.1 -U postgres >/dev/null 2>&1; do
  i=$((i + 1))
  [ "$i" -lt 60 ] || { echo "postgres did not start" >&2; exit 1; }
  sleep 1
done

docker exec -i \
  -e ENGINE_DB_PASSWORD=test -e BACKEND_DB_PASSWORD=test -e KEYCLOAK_DB_PASSWORD=test \
  -e PERSONS_DB_PASSWORD=test -e PERSONS_AUTHENTICATOR_PASSWORD=test \
  -e REGISTRY_DB_PASSWORD=test -e REGISTRY_AUTHENTICATOR_PASSWORD=test \
  "$name-db" sh -s < "$repo/deploy/postgres/init/01-databases.sh" >/dev/null

docker run --rm --network "$name" \
  -e FLYWAY_URL="jdbc:postgresql://$name-db:5432/openregistry_registry" \
  -e FLYWAY_USER=registry -e FLYWAY_PASSWORD=test \
  "$image" >/dev/null

{ echo 'SET ROLE registry;'; cat "$module/test/fixtures/test-books.sql" "$module/test/fixtures/test-cases.sql"; } \
  | docker exec -i "$name-db" psql -q -v ON_ERROR_STOP=1 -U postgres -d openregistry_registry >/dev/null
docker exec -i "$name-db" psql -q -U postgres -d openregistry_registry < "$module/test/registry_test.sql"

docker run -d --name "$name-api" --network "$name" --network-alias domain-registry \
  -e PGRST_DB_URI="postgres://registry_authenticator:test@$name-db:5432/openregistry_registry" \
  -e PGRST_DB_SCHEMAS=api -e PGRST_DB_ANON_ROLE=registry_anon -e PGRST_OPENAPI_MODE=disabled \
  -e PGRST_JWT_SECRET="$secret" -e PGRST_SERVER_PORT=3000 \
  "$postgrest_image" >/dev/null

b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
# A token for any role, signed with the given secret: the test's own forgeries.
mint() {
  header=$(printf '%s' '{"alg":"HS256","typ":"JWT"}' | b64url)
  payload=$(printf '{"role":"%s"}' "$1" | b64url)
  signature=$(printf '%s' "$header.$payload" | openssl dgst -sha256 -hmac "$2" -binary | b64url)
  printf '%s.%s.%s' "$header" "$payload" "$signature"
}
engine=$(REGISTRY_JWT_SECRET="$secret" sh "$repo/deploy/domain-registry-token.sh" --no-expiry)
backend=$(REGISTRY_JWT_SECRET="$secret" sh "$repo/deploy/domain-registry-token.sh" --role backend --no-expiry)
owner=$(mint registry "$secret")
forged=$(mint registry_engine wrong-secret-0123456789abcdef0123456789)
forged_backend=$(mint registry_backend wrong-secret-0123456789abcdef0123456789)

api="http://$name-api:3000"
# Prints the status, a space and the body of one request: METHOD PATH [TOKEN] [BODY] [HEADER].
# The body goes to curl's stdout: an argument such as -o /dev/stdout would be rewritten by Git Bash.
http() {
  token=${3:-} data=${4:-} extra=${5:-}
  set -- -s -w ' %{http_code}' -X "$1" "$api$2" -H 'Content-Type: application/json'
  [ -z "$token" ] || set -- "$@" -H "Authorization: Bearer $token"
  [ -z "$data" ] || set -- "$@" --data "$data"
  [ -z "$extra" ] || set -- "$@" -H "$extra"
  out=$(docker run --rm --network "$name" "$curl_image" "$@" || true)
  printf '%s %s' "${out##* }" "${out% *}"
}

i=0
until [ "$(http GET /rpc/list_vehicles | cut -c1-3)" = 200 ]; do
  i=$((i + 1))
  [ "$i" -lt 30 ] || { echo "PostgREST did not start" >&2; docker logs "$name-api" >&2; exit 1; }
  sleep 1
done

failed=0
# expect "<what>" <status> [<text the body must hold>] -- METHOD PATH [TOKEN] [BODY] [HEADER]
expect() {
  what=$1 status=$2 text=$3
  shift 4
  answer=$(http "$@")
  code=${answer%% *}
  body=${answer#* }
  if [ "$code" = "$status" ] && { [ -z "$text" ] || printf '%s' "$body" | grep -q -- "$text"; }; then
    echo "ok    $what"
  else
    echo "FAIL  $what: expected $status${text:+ with $text}, got $code $body"
    failed=1
  fi
}

lookup='{"vin": "WP0AB2A91KS123456"}'
expect "anonymous list of a public registry"  200 '"fuelType"'   -- GET  /rpc/list_vehicles
expect "anonymous list of an internal one"    401 ''             -- GET  /rpc/list_test_books
expect "anonymous lookup (POST)"              401 ''             -- POST /rpc/lookup_vehicles "" "$lookup"
expect "anonymous lookup (GET)"               401 ''             -- GET  "/rpc/lookup_vehicles?vin=WP0AB2A91KS123456"
expect "anonymous upsert"                     401 ''             -- POST /rpc/upsert_test_books "" '{"code": "BOOK-X", "row": {"title": "X"}}'
expect "anonymous increment"                  401 ''             -- POST /rpc/increment_test_books "" '{"code": "BOOK-A", "by": 1}'
expect "anonymous OpenAPI document"           404 ''             -- GET  /
expect "anonymous table read"                 404 ''             -- GET  /vehicles
expect "anonymous private schema"             406 ''             -- GET  /vehicles "" "" 'Accept-Profile: data'
expect "anonymous helper call"                404 ''             -- POST /rpc/check_increment "" '{"p_by": 1}'
expect "engine OpenAPI document"              404 ''             -- GET  / "$engine"
expect "engine lookup"                        200 '"ageYears"'   -- POST /rpc/lookup_vehicles "$engine" "$lookup"
expect "engine lookup of a missing vin"       404 '"not_found"'  -- POST /rpc/lookup_vehicles "$engine" '{"vin": "AAAAAAAAAAAAAAAAA"}'
expect "engine upsert"                        200 '"BOOK-X"'     -- POST /rpc/upsert_test_books "$engine" '{"code": "BOOK-X", "row": {"title": "X"}}'
expect "engine upsert of an unknown field"    400 '"invalid_row"' -- POST /rpc/upsert_test_books "$engine" '{"code": "BOOK-X", "row": {"owner": "x"}}'
expect "engine increment"                     200 '"lastNumber"' -- POST /rpc/increment_test_books "$engine" '{"code": "BOOK-A", "by": 1}'
expect "a token with the wrong signature"     401 ''             -- GET  /rpc/list_vehicles "$forged"
meta='"meta": {"processDefinitionKey": "testCases", "processDefinitionVersion": 1, "formId": "case-form", "submittedBy": "bart"}'
submit="{\"case_id\": \"pi-http\", \"operation_id\": \"t1\", $meta, \"row\": {\"title\": \"T\", \"amount\": 1, \"members\": [], \"age\": 40}}"
expect "backend submit"                       200 '"submitted"'  -- POST /rpc/submit_test_cases "$backend" "$submit"
expect "backend get"                          200 '"pi-http"'    -- POST /rpc/get_test_cases "$backend" '{"case_id": "pi-http"}'
expect "backend facts"                        403 ''             -- POST /rpc/facts_test_cases "$backend" '{"case_id": "pi-http"}'
expect "backend update"                       403 ''             -- POST /rpc/update_test_cases "$backend" '{"case_id": "pi-http", "row": {"outcome": "approved"}}'
expect "backend lookup"                       403 ''             -- POST /rpc/lookup_vehicles "$backend" "$lookup"
expect "engine facts"                         200 '"adult"'      -- POST /rpc/facts_test_cases "$engine" '{"case_id": "pi-http"}'
expect "engine submit"                        403 ''             -- POST /rpc/submit_test_cases "$engine" "$submit"
expect "anonymous submit"                     401 ''             -- POST /rpc/submit_test_cases "" "$submit"
expect "anonymous facts"                      401 ''             -- POST /rpc/facts_test_cases "" '{"case_id": "pi-http"}'
expect "forged backend token submit"          401 ''             -- POST /rpc/submit_test_cases "$forged_backend" "$submit"
expect "forged engine token facts"            401 ''             -- POST /rpc/facts_test_cases "$forged" '{"case_id": "pi-http"}'
expect "a token naming the owner role"        403 ''             -- GET  /rpc/list_vehicles "$owner"

issue='{"case_id": "cert-http", "row": {"serviceKey": "testCases", "number": "EE1", "subject": "Skoda", "rosetteSeed": "cert-http"}}'
withdraw='{"case_id": "cert-http", "by": "homer", "reason": "Issued in error"}'
expect "engine issues a certificate"          200 '"token"'      -- POST /rpc/issue_certificate "$engine" "$issue"
token=$(http POST /rpc/issue_certificate "$engine" "$issue" | sed -n 's/.*"token": *"\([A-Za-z0-9_-]*\)".*/\1/p')
verify="{\"token\": \"$token\"}"
for role in anonymous engine; do
  case "$role" in anonymous) bearer='' refused=401 ;; *) bearer=$engine refused=403 ;; esac
  expect "$role verify of a certificate"      "$refused" ''      -- POST /rpc/verify_certificate "$bearer" "$verify"
  expect "$role get of a certificate"         "$refused" ''      -- POST /rpc/get_certificate "$bearer" '{"case_id": "cert-http"}'
  expect "$role withdrawal"                   "$refused" ''      -- POST /rpc/withdraw_certificate "$bearer" "$withdraw"
done
expect "anonymous issue"                      401 ''             -- POST /rpc/issue_certificate "" "$issue"
expect "backend issue"                        403 ''             -- POST /rpc/issue_certificate "$backend" "$issue"
expect "backend verify"                       200 '"valid"'      -- POST /rpc/verify_certificate "$backend" "$verify"
expect "backend verify of an unknown token"   404 '"not_found"'  -- POST /rpc/verify_certificate "$backend" '{"token": "AAAAAAAAAAAAAAAAAAAAAA"}'
expect "backend get of no certificate"        404 '"not_found"'  -- POST /rpc/get_certificate "$backend" '{"case_id": "none"}'
expect "backend withdrawal without a reason"  400 '"invalid_reason"' -- POST /rpc/withdraw_certificate "$backend" '{"case_id": "cert-http", "by": "homer", "reason": ""}'

# The first of two overlapping withdrawals holds the row; the second must wait and be refused.
sql() { docker exec -i "$name-db" psql -q -t -A -v ON_ERROR_STOP=1 -U postgres -d openregistry_registry 2>&1; }
echo "BEGIN; SELECT api.withdraw_certificate('cert-http', 'first', 'First'); SELECT pg_sleep(3); COMMIT;" | sql >/dev/null &
first=$!
i=0
until [ "$(echo "SELECT count(*) FROM pg_stat_activity WHERE query LIKE '%pg_sleep(3)%' AND pid <> pg_backend_pid();" | sql)" = 1 ]; do
  i=$((i + 1))
  [ "$i" -lt 20 ] || { echo "the first withdrawal did not start" >&2; exit 1; }
done
expect "a parallel withdrawal"                409 '"withdrawn"'  -- POST /rpc/withdraw_certificate "$backend" "$withdraw"
wait "$first"
expect "the first withdrawal stays"           200 '"withdrawnBy": *"first"' -- POST /rpc/get_certificate "$backend" '{"case_id": "cert-http"}'
expect "backend verify after a withdrawal"    200 '"status": *"withdrawn"' -- POST /rpc/verify_certificate "$backend" "$verify"
fields=$(http POST /rpc/verify_certificate "$backend" "$verify" | grep -o '"[A-Za-z]*" *:' | tr -d '": ' | LC_ALL=C sort | tr '\n' ' ')
if [ "$fields" = 'issuedOn number rosetteSeed serviceKey status subject withdrawnOn ' ]; then
  echo "ok    verify answers exactly the seven public fields"
else
  echo "FAIL  verify answers the fields: $fields"
  failed=1
fi

[ "$failed" = 0 ] || exit 1
echo 'domain registry HTTP checks passed'

# The frontend image's nginx, with only the files the /registry/ locations need.
ingress_image=openregistry-registry-ingress:test
docker build -q -t "$ingress_image" -f - "$repo/frontend" >/dev/null <<'DOCKERFILE'
FROM nginx/nginx-unprivileged:1.31.10-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY docker/snippets/ /etc/nginx/snippets/
USER root
RUN touch /etc/nginx/snippets/headers-spa.conf /etc/nginx/snippets/headers-docs.conf
USER 101
DOCKERFILE
docker run -d --name "$name-ingress" --network "$name" "$ingress_image" >/dev/null
api="http://$name-ingress:8080"
i=0
until [ "$(http GET /registry/vehicles | cut -c1-3)" = 200 ]; do
  i=$((i + 1))
  [ "$i" -lt 30 ] || { echo "the ingress did not start" >&2; docker logs "$name-ingress" >&2; exit 1; }
  sleep 1
done

expect "ingress: public list"                 200 '"fuelType"'   -- GET  /registry/vehicles
expect "ingress: public list, token dropped"  200 '"fuelType"'   -- GET  /registry/vehicles "$forged"
refusal=$(http GET /registry/nothing_here)
case "$refusal" in
  "404 "*api.*|"404 "*PGRST*) echo "FAIL  ingress: the refusal names internals: $refusal"; failed=1 ;;
  "404 "*) echo "ok    ingress: an unknown list is a fixed 404" ;;
  *) echo "FAIL  ingress: an unknown list answered $refusal"; failed=1 ;;
esac
# Each must be byte-identical to the unknown list's answer, so none tells what exists.
same() {
  what=$1
  shift
  answer=$(http "$@")
  if [ "$answer" = "$refusal" ]; then echo "ok    ingress: $what"; else echo "FAIL  ingress: $what: $answer"; failed=1; fi
}
same "an internal list"                  GET  /registry/test_books
same "an internal list with a token"     GET  /registry/test_books "$engine"
same "a lookup's name"                   GET  /registry/lookup_vehicles
same "a write's name"                    GET  /registry/upsert_test_books
same "a case record's facts"             GET  /registry/facts_test_cases
same "a case record"                     GET  /registry/get_test_cases "$backend"
same "a certificate"                     GET  "/registry/verify_certificate?token=$token" "$backend"
same "a POST"                            POST /registry/vehicles "" '{}'
same "the bare prefix"                   GET  /registry/
same "a nested path"                     GET  /registry/rpc/lookup_vehicles
same "a malformed name"                  GET  /registry/Vehicles

[ "$failed" = 0 ] || exit 1
echo 'domain registry ingress checks passed'
