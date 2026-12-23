#!/usr/bin/env bash
# Compose-level proof that Keycloak accounts and the realm sync survive what a
# deploy does (openspec change persist-keycloak-users, task 6.2).
#
#   e2e/persistence/check.sh [docker-compose.yml | deploy/docker-compose.yml] [--without-db]
#
# Starts only postgres, postgres-setup, keycloak and keycloak-config in a
# throwaway compose project (never the developer's stack) and drives Keycloak's
# own login pages with curl, because no realm client allows direct access
# grants. Exits 0 when every scenario holds; any failure prints a line starting
# PERSISTENCE-FAIL and exits 1. With --without-db the KC_DB settings are removed
# and the check is expected to fail with a lost account (the negative run).
#
# Needs docker compose >= 2.24 (override files use !reset and !override), curl,
# openssl and node. Env: KC_CHECK_PORT (default 18180), KEEP=1 to leave the
# project running.
set -uo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
root=$(cd "$here/../.." && pwd)
compose=${1:-docker-compose.yml}
without_db=0
[ "${2:-}" = "--without-db" ] && without_db=1
compose_dir=$(dirname "$root/$compose")

PORT=${KC_CHECK_PORT:-18180}
KC=http://localhost:$PORT
REALM=openregistry
PROJECT=kcpersist
FRONTEND=http://localhost:3000
export KC_CHECK_PORT=$PORT PUBLIC_KEYCLOAK_URL=$KC PUBLIC_FRONTEND_URL=$FRONTEND
unset REALM_FILE KEYCLOAK_BUSINESS_CLIENT_SECRET

files=(-f "$root/$compose" -f "$here/compose.check.yml")
[ $without_db = 1 ] && files+=(-f "$here/compose.no-db.yml")
dc() { docker compose -p "$PROJECT" "${files[@]}" "$@"; }

tmp=$(mktemp -d)
realm_copy=$compose_dir/keycloak/openregistry-realm.check.json
made_branding=0
cleanup() {
  rm -f "$realm_copy"
  rm -rf "$tmp"
  [ $made_branding = 1 ] && rm -rf "$compose_dir/branding"
  [ "${KEEP:-0}" = 1 ] || dc down -v --remove-orphans >/dev/null 2>&1
}
trap cleanup EXIT

fail() {
  echo "PERSISTENCE-FAIL: $*"
  dc logs --no-color --tail 40 keycloak keycloak-config 2>&1 | sed 's/^/    | /'
  exit 1
}
step() { echo "== $*"; }

js() {
  node -e "let s='';process.stdin.on('data',d=>s+=d).on('end',()=>{const j=JSON.parse(s||'null');const v=($1);process.stdout.write(v===undefined||v===null?'':typeof v==='object'?JSON.stringify(v):String(v))})"
}

wait_keycloak() {
  for _ in $(seq 1 90); do
    curl -sf "$KC/realms/$REALM/.well-known/openid-configuration" >/dev/null 2>&1 && return 0
    sleep 2
  done
  fail "Keycloak does not answer at $KC"
}

sync_started() { docker inspect -f '{{.State.StartedAt}}' "$(dc ps -a -q keycloak-config)" 2>/dev/null; }
keycloak_id() { docker inspect -f '{{.Id}}' "$(dc ps -a -q keycloak)" 2>/dev/null; }
keycloak_image() { docker inspect -f '{{.Config.Image}}' "$(dc ps -a -q keycloak)" 2>/dev/null; }

# Waits for the one-shot to finish and prints its exit code.
sync_exit() {
  local id state
  for _ in $(seq 1 120); do
    id=$(dc ps -a -q keycloak-config)
    state=$(docker inspect -f '{{.State.Status}} {{.State.ExitCode}}' "$id" 2>/dev/null)
    case "$state" in exited*) echo "${state#exited }"; return 0 ;; esac
    sleep 2
  done
  fail "keycloak-config did not finish"
}

up_and_sync() {
  dc up -d keycloak-config >"$tmp/up.log" 2>&1
  local code
  code=$(sync_exit)
  if [ "$code" != 0 ]; then
    cat "$tmp/up.log"
    fail "keycloak-config exited $code"
  fi
  wait_keycloak
}

admin_token() {
  curl -s "$KC/realms/master/protocol/openid-connect/token" -d grant_type=password \
    -d client_id=admin-cli -d username=admin -d password=admin | js 'j.access_token'
}
adm() {
  local method=$1 path=$2
  shift 2
  curl -s -X "$method" -H "Authorization: Bearer $(admin_token)" -H 'Content-Type: application/json' \
    "$KC/admin/realms/$REALM$path" "$@"
}

user_id() { adm GET "/users?username=$1&exact=true" | js 'j[0] && j[0].id'; }
user_groups() { adm GET "/users/$1/groups" | js 'j.map(g=>g.name).sort().join(",")'; }
user_credential() { adm GET "/users/$1/credentials" | js 'j.map(c=>c.id+"@"+c.createdDate).join(",")'; }
user_count() { adm GET /users/count; }

verifier=abcdefghijklmnopqrstuvwxyz0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ
challenge=$(printf '%s' "$verifier" | openssl dgst -sha256 -binary | openssl base64 -A | tr '+/' '-_' | tr -d '=')
urlenc() { node -e 'process.stdout.write(encodeURIComponent(process.argv[1]))' "$1"; }
auth_url() {
  echo "$KC/realms/$REALM/protocol/openid-connect/auth?client_id=openregistry-frontend&response_type=code&scope=openid&redirect_uri=$(urlenc "${1:-$FRONTEND/}")&code_challenge=$challenge&code_challenge_method=S256"
}
attr() { printf '%s' "$1" | grep -oE "$2" | head -1 | sed -E 's/.*="([^"]*)"/\1/; s/&amp;/\&/g'; }

# register|login <user> <password>: prints PASS or FAIL <reason>; the form flow
# of a browser. A wrong password and a taken username answer 200 with the form.
kc_flow() {
  local mode=$1 user=$2 pw=$3 jar page act reg hdr loc code tok
  jar=$(mktemp -p "$tmp")
  page=$(curl -s -c "$jar" -b "$jar" "$(auth_url)")
  if [ "$mode" = register ]; then
    reg=$(attr "$page" 'href="[^"]*login-actions/registration[^"]*"')
    [ -n "$reg" ] || { echo "FAIL no registration link"; return; }
    case "$reg" in /*) reg="$KC$reg" ;; esac
    page=$(curl -s -c "$jar" -b "$jar" "$reg")
    act=$(attr "$page" 'action="[^"]*registration[^"]*"')
    hdr=$(curl -s -o /dev/null -D - -c "$jar" -b "$jar" "$act" \
      --data-urlencode "username=$user" --data-urlencode "email=$user@example.org" \
      --data-urlencode "firstName=Check" --data-urlencode "lastName=$user" \
      --data-urlencode "password=$pw" --data-urlencode "password-confirm=$pw")
  else
    act=$(attr "$page" 'action="[^"]*login-actions/authenticate[^"]*"')
    [ -n "$act" ] || { echo "FAIL no login form"; return; }
    hdr=$(curl -s -o /dev/null -D - -c "$jar" -b "$jar" "$act" \
      --data-urlencode "username=$user" --data-urlencode "password=$pw")
  fi
  loc=$(printf '%s' "$hdr" | tr -d '\r' | grep -i '^location:' | head -1)
  case "$loc" in
    *"code="*)
      code=$(printf '%s' "$loc" | sed -E 's/.*[?&]code=([^&]*).*/\1/')
      tok=$(curl -s "$KC/realms/$REALM/protocol/openid-connect/token" -d grant_type=authorization_code \
        -d client_id=openregistry-frontend -d "code=$code" -d "code_verifier=$verifier" \
        --data-urlencode "redirect_uri=$FRONTEND/")
      case "$tok" in *access_token*) echo PASS ;; *) echo "FAIL no token" ;; esac
      ;;
    *) echo "FAIL no code (${loc:-no redirect})" ;;
  esac
}
login_ok() { [ "$(kc_flow login "$1" "$2")" = PASS ]; }
login_refused() { [ "$(kc_flow login "$1" "$2")" != PASS ]; }

# Status of an authorization request for a redirect URI: 200 means accepted.
redirect_status() { curl -s -o /dev/null -w '%{http_code}' "$(auth_url "$1")"; }

client_secret_works() {
  local reply
  reply=$(curl -s "$KC/realms/$REALM/protocol/openid-connect/token" -d grant_type=client_credentials \
    -d client_id=openregistry-business --data-urlencode "client_secret=$1")
  grep -q access_token <<<"$reply"
}

exists() { [ "$(adm GET "$1" | js 'j.length')" -ge 1 ] 2>/dev/null; }

# What must hold after every operation that is not an admin deleting an account.
USER_NAME=check$(date +%s)$$
USER_PW='Persist-1-pass'
HOMER_PW='homer-changed-1'
assert_accounts() {
  local when=$1 id
  id=$(user_id "$USER_NAME")
  [ -n "$id" ] || fail "$when: registered user $USER_NAME is gone"
  [ "$id" = "$USER_ID" ] || fail "$when: $USER_NAME has id $id, was $USER_ID"
  [ "$(user_groups "$id")" = "$USER_GROUPS" ] || fail "$when: groups of $USER_NAME changed"
  [ "$(user_credential "$id")" = "$USER_CRED" ] || fail "$when: credential of $USER_NAME changed"
  login_ok "$USER_NAME" "$USER_PW" || fail "$when: $USER_NAME cannot sign in with the same password"
  login_refused "$USER_NAME" "wrong-$USER_PW" || fail "$when: wrong password accepted for $USER_NAME"
  [ "$(user_id homer)" = "$HOMER_ID" ] || fail "$when: homer changed id"
  login_ok homer "$HOMER_PW" || fail "$when: homer cannot sign in with the password set at runtime"
  login_refused homer homer || fail "$when: homer accepts the seeded password again"
  login_ok bart bart || fail "$when: seeded bart cannot sign in"
  [ "$(user_count)" -ge "$USERS_BEFORE" ] || fail "$when: user count dropped below $USERS_BEFORE"
  [ "$(adm GET "/clients?clientId=handmade-client" | js 'j.length')" = 1 ] || fail "$when: hand-made client is gone"
  [ "$(adm GET "/client-scopes" | js 'j.filter(s=>s.name==="handmade-scope").length')" = 1 ] || fail "$when: hand-made client scope is gone"
  echo "   ok: $when"
}

# --- setup -----------------------------------------------------------------

if [ ! -d "$compose_dir/branding" ] && grep -q '\./branding' "$root/$compose"; then
  mkdir -p "$compose_dir/branding" && made_branding=1
fi

step "compose config: dependent services wait for the sync"
dc config --format json >"$tmp/config.json" 2>"$tmp/config.err" || { cat "$tmp/config.err"; fail "docker compose config failed"; }
for svc in cib7 backend mcp; do
  cond=$(js "j.services['$svc'].depends_on['keycloak-config'].condition" <"$tmp/config.json")
  [ "$cond" = service_completed_successfully ] || fail "$svc does not wait for keycloak-config (condition '$cond')"
done
current_image=$(js "j.services.keycloak.image" <"$tmp/config.json")
[ "$current_image" != "quay.io/keycloak/keycloak:26.8.2-3" ] || fail "pinned Keycloak equals the old image of the check; update compose.old-image.yml"

# --- 1. first start on the previous Keycloak image -------------------------

step "fresh start on the previous Keycloak image"
files+=(-f "$here/compose.old-image.yml")
up_and_sync
SYNC1=$(sync_started)

[ "$(kc_flow register "$USER_NAME" "$USER_PW")" = PASS ] || fail "registration through the login page failed"
[ "$(kc_flow register "$USER_NAME" "other-$USER_PW")" != PASS ] || fail "a taken username was accepted"
USER_ID=$(user_id "$USER_NAME")
[ -n "$USER_ID" ] || fail "registered user not found by the admin API"
USER_GROUPS=$(user_groups "$USER_ID")
[ "$USER_GROUPS" = applicant ] || fail "registered user is in '$USER_GROUPS', not applicant"
USER_CRED=$(user_credential "$USER_ID")
login_ok "$USER_NAME" "$USER_PW" || fail "registered user cannot sign in"
login_refused "$USER_NAME" "other-$USER_PW" || fail "the refused registration changed the existing password"

HOMER_ID=$(user_id homer)
adm PUT "/users/$HOMER_ID/reset-password" -d "{\"type\":\"password\",\"value\":\"$HOMER_PW\",\"temporary\":false}" >/dev/null
login_ok homer "$HOMER_PW" || fail "homer's runtime password does not work on the first start"
adm POST /clients -d '{"clientId":"handmade-client","publicClient":true,"redirectUris":["http://localhost:1/*"]}' >/dev/null
adm POST /client-scopes -d '{"name":"handmade-scope","protocol":"openid-connect"}' >/dev/null
USERS_BEFORE=$(user_count)
echo "   $USER_NAME $USER_ID, $USERS_BEFORE users"

# --- 2. image-changing up -d -----------------------------------------------

step "up -d with the pinned image (upgrade, container recreated)"
OLD_KC=$(keycloak_id)
files=("${files[@]:0:${#files[@]}-2}")
up_and_sync
[ "$(keycloak_id)" != "$OLD_KC" ] || fail "the container was not recreated by the image change"
[ "$(keycloak_image)" = "$current_image" ] || fail "Keycloak runs $(keycloak_image), not $current_image"
[ "$(sync_started)" != "$SYNC1" ] || fail "keycloak-config did not run again on up -d"
assert_accounts "after the image-changing up -d"

# --- 3. restart does not re-sync; recreate keeps accounts ------------------

step "docker compose restart keycloak"
SYNC2=$(sync_started)
dc restart keycloak >/dev/null 2>&1
wait_keycloak
[ "$(sync_started)" = "$SYNC2" ] || fail "a plain restart re-ran keycloak-config"
assert_accounts "after a restart"

step "Keycloak container removed and created again"
OLD_KC=$(keycloak_id)
dc rm -sf keycloak >/dev/null 2>&1
up_and_sync
[ "$(keycloak_id)" != "$OLD_KC" ] || fail "the container was not recreated"
assert_accounts "after the container was recreated"

# --- 4. realm update: redirect URI, role, setting; changed secret ----------

step "realm file changed in git and a client secret changed in the environment"
NEW_URI=http://localhost:3999/persistence-check/
[ "$(redirect_status "$NEW_URI")" != 200 ] || fail "the redirect URI is accepted before it is added"
node -e '
const fs = require("fs");
const [src, dst, uri] = process.argv.slice(1);
const realm = JSON.parse(fs.readFileSync(src, "utf8"));
realm.clients.find((c) => c.clientId === "openregistry-frontend").redirectUris.push(uri);
realm.roles.realm.push({ name: "persistence-check-role" });
realm.accessTokenLifespan = 777;
fs.writeFileSync(dst, JSON.stringify(realm, null, 2));
' "$compose_dir/keycloak/openregistry-realm.json" "$realm_copy" "$NEW_URI"
export REALM_FILE=./keycloak/openregistry-realm.check.json
OLD_SECRET=${KEYCLOAK_BUSINESS_CLIENT_SECRET_OLD:-openregistry-business-secret}
NEW_SECRET=check-rotated-$(date +%s)
client_secret_works "$OLD_SECRET" || fail "precondition: the business client does not accept its secret $OLD_SECRET"
export KEYCLOAK_BUSINESS_CLIENT_SECRET=$NEW_SECRET
up_and_sync
[ "$(redirect_status "$NEW_URI")" = 200 ] || fail "the added redirect URI is not accepted after the sync"
[ "$(redirect_status "http://localhost:3999/not-listed/")" != 200 ] || fail "an unlisted redirect URI is accepted"
[ "$(redirect_status "$FRONTEND/")" = 200 ] || fail "the original redirect URI stopped working"
exists "/roles?search=persistence-check-role" || fail "the role added in the realm file is missing"
[ "$(curl -s "$KC/admin/realms/$REALM" -H "Authorization: Bearer $(admin_token)" | js 'j.accessTokenLifespan')" = 777 ] || fail "the changed realm setting was not applied"
client_secret_works "$NEW_SECRET" || fail "the new client secret is not in effect"
client_secret_works "$OLD_SECRET" && fail "the old client secret still works"
assert_accounts "after the realm update and the secret change"

# --- 5. a realm that cannot be applied fails loudly and changes nothing ----

step "realm file with an unresolved placeholder"
node -e '
const fs = require("fs");
const [src, dst] = process.argv.slice(1);
const realm = JSON.parse(fs.readFileSync(src, "utf8"));
realm.displayName = "${PERSISTENCE_CHECK_UNDEFINED}";
fs.writeFileSync(dst, JSON.stringify(realm, null, 2));
' "$compose_dir/keycloak/openregistry-realm.json" "$realm_copy"
dc up -d keycloak-config >"$tmp/up.log" 2>&1
code=$(sync_exit)
[ "$code" != 0 ] || fail "keycloak-config succeeded with an unresolved placeholder"
# Into a file first: under pipefail, grep -q closing the pipe while docker
# compose logs still writes fails the pipeline although the line was found.
dc logs --no-color keycloak-config >"$tmp/sync.log" 2>&1
grep -q "Cannot resolve variable 'PERSISTENCE_CHECK_UNDEFINED'" "$tmp/sync.log" \
  || fail "the sync log does not name the unresolved variable"
assert_accounts "after a failed sync"

echo "PERSISTENCE-OK: $compose"
