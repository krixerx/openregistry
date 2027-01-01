#!/usr/bin/env bash
# Checks the host, backs up, pulls the images, starts them and runs smoke tests (README.md,
# docs/ci-cd.md). --check only checks; with --host-dir it reads .env and routes.yml from
# there, so the workflow can check a host before it ships anything.
set -euo pipefail
cd "$(dirname "$0")"

PROFILES=()
DO_GIT=1
ASSUME_YES=0
DO_BACKUP=1
CHECK_ONLY=0
HOST_DIR=$PWD
while [ $# -gt 0 ]; do
  case "$1" in
    --profile)   PROFILES+=(--profile "$2"); shift 2 ;;
    --yes|-y)    ASSUME_YES=1; shift ;;
    --no-backup) DO_BACKUP=0; shift ;;
    --no-git)    DO_GIT=0; shift ;;
    --check)     CHECK_ONLY=1; shift ;;
    --host-dir)  HOST_DIR=$(cd "$2" && pwd); shift 2 ;;
    *) echo "usage: deploy.sh [--yes] [--no-backup] [--no-git] [--profile <p>]" >&2
       echo "       deploy.sh --check [--host-dir <dir>]" >&2; exit 2 ;;
  esac
done
if [ "$HOST_DIR" != "$PWD" ] && [ "$CHECK_ONLY" != 1 ]; then
  echo "--host-dir is only for --check: a deploy always runs on the bundle it sits in" >&2
  exit 2
fi

say() { printf '\n==> %s\n' "$*"; }

# env_get <VAR>: what compose would substitute: the environment first, then the last
# assignment in .env.
env_get() {
  if [ -n "${!1:-}" ]; then printf '%s' "${!1}"; return; fi
  local line
  line=$(grep -E "^[[:space:]]*(export[[:space:]]+)?$1=" "$HOST_DIR/.env" 2>/dev/null | tail -1) || true
  line=${line#*=}
  line=${line%$'\r'}
  case "$line" in
    \"*\") line=${line#\"}; line=${line%\"} ;;
    \'*\') line=${line#\'}; line=${line%\'} ;;
  esac
  printf '%s' "$line"
}

# core_hosts: every service and container name of docker-compose.yml, lower-case.
core_hosts() {
  awk '/^services:/{s=1;next} /^[^ #]/{s=0}
       s && /^  [a-z0-9][a-z0-9_.-]*:[[:space:]]*$/{sub(/^  /,"");sub(/:.*/,"");print}
       /^[[:space:]]+container_name:/{sub(/^[^:]*:[[:space:]]*/,"");gsub(/["\047]/,"");print}' \
    docker-compose.yml | tr 'A-Z' 'a-z' | sort -u
}

# url_hosts <value>: the host of every URL in it: http://u:p@Backend.:8085/x gives backend.
url_hosts() {
  printf '%s\n' "$1" | grep -oE '[A-Za-z][A-Za-z0-9+.-]*://[^/?#[:space:]]*' | while IFS= read -r a; do
    a=${a#*://}; a=${a##*@}
    case "$a" in
      \[*) a=${a%%]*}; a=${a#[} ;;
      *)   a=${a%%:*} ;;
    esac
    a=${a%.}
    printf '%s\n' "$a" | tr 'A-Z' 'a-z'
  done
}

# pack_env_checks: patchbay-pack.env may set no core Patchbay variable and lead to no core
# service, or Patchbay would call it for the pack. Prints names and hosts, never values.
pack_env_checks() {
  local file="$HOST_DIR/patchbay-pack.env" bad=0 n=0 ln=0 line key value h hosts
  if [ ! -f "$file" ]; then
    echo "ok    no patchbay-pack.env (the pack has no Patchbay connections of its own)"
    return 0
  fi
  hosts=$(core_hosts | tr '\n' ' ')
  if [ -z "$hosts" ]; then
    echo "FAIL  patchbay-pack.env: no service names read from docker-compose.yml, so its URLs cannot be checked"
    return 1
  fi
  hosts=" ${hosts}localhost "
  while IFS= read -r line || [ -n "$line" ]; do
    ln=$((ln + 1))
    line=${line%$'\r'}
    case "$line" in ""|\#*) continue ;; esac
    n=$((n + 1))
    key=${line%%=*}
    if [ "$key" = "$line" ]; then
      echo "FAIL  patchbay-pack.env line $ln is not KEY=VALUE"
      bad=1; continue
    fi
    if ! printf '%s' "$key" | grep -qE '^MAPPER_(URL|HEADER|SECRET)_PACK_[A-Z0-9_]+$'; then
      echo "FAIL  patchbay-pack.env line $ln: key '$key' is not MAPPER_URL_PACK_*, MAPPER_HEADER_PACK_* or MAPPER_SECRET_PACK_*"
      bad=1; continue
    fi
    value=${line#*=}
    case "$value" in \"*\") value=${value#\"}; value=${value%\"} ;; \'*\') value=${value#\'}; value=${value%\'} ;; esac
    case "$key" in
      MAPPER_URL_PACK_*)
        case "$value" in http://*|https://*) ;; *)
          echo "FAIL  patchbay-pack.env: $key is not an http(s) URL"; bad=1 ;;
        esac ;;
    esac
    for h in $(url_hosts "$value"); do
      case "$hosts" in
        *" $h "*) echo "FAIL  patchbay-pack.env: $key points at core host '$h'"; bad=1 ;;
        *) case "$h" in
             127.*|0.0.0.0|::1|openregistry-*) echo "FAIL  patchbay-pack.env: $key points at core host '$h'"; bad=1 ;;
             # A container's address would slip past the name check.
             10.*|192.168.*|169.254.*|172.1[6-9].*|172.2[0-9].*|172.3[01].*|[Ff][CcDd]*:*|[Ff][Ee]80:*)
               echo "FAIL  patchbay-pack.env: $key points at private address '$h'; use the outside system's host name"; bad=1 ;;
           esac ;;
      esac
    done
  done < "$file"
  [ "$bad" = 0 ] && echo "ok    patchbay-pack.env ($n pack variable(s), no core host)"
  return "$bad"
}

# patchbay_integrations_ok: reads GET /admin/integrations on stdin.
patchbay_integrations_ok() {
  local body ok=0
  body=$(tr -d ' \t\r\n')
  case "$body" in *'"broken":{}'*) ;; *)
    echo "FAIL  patchbay integrations: broken is not empty: $(printf '%s' "$body" | grep -oE '"broken":\{[^}]*\}')"; ok=1 ;;
  esac
  printf '%s' "$body" | grep -qE '"active":\{[^}]*"mail-send":"' \
    || { echo "FAIL  patchbay integrations: mail-send is not active"; ok=1; }
  [ "$ok" = 0 ] && echo "PASS  patchbay integrations (mail-send active; none broken)"
  return "$ok"
}

host_checks() {
  local bad=0 routes="$HOST_DIR/traefik/dynamic/routes.yml"
  local example="traefik/dynamic/routes.yml.example"

  pack_env_checks || bad=1

  # --- routes.yml ---
  local profiles
  profiles="$(env_get COMPOSE_PROFILES) ${PROFILES[*]:-}"
  if [ ! -f "$routes" ]; then
    case ",$profiles," in
      *tls*) echo "FAIL  routes.yml missing while the tls profile is on: Traefik would route nothing."
             echo "      cp $example $routes and add your Host() rules"; bad=1 ;;
      *)     echo "ok    no routes.yml (tls profile off)" ;;
    esac
  else
    # On port 80 every TLS route would answer 502 while the localhost smoke tests pass.
    if grep -qE 'https?://(frontend|mobile):80"' "$routes"; then
      echo "FAIL  routes.yml still points at frontend:80 / mobile:80; both listen on 8080 now"
      bad=1
    else
      echo "ok    routes.yml backend ports"
    fi
    local mw missing=""
    for mw in $(awk '/^  middlewares:/{m=1;next} /^  [^ ]/{m=0}
                     m && /^    [A-Za-z0-9_-]+:[[:space:]]*$/{sub(/^ +/,"");sub(/:.*/,"");print}' "$example"); do
      grep -qE "^[[:space:]]+$mw:[[:space:]]*$" "$routes" || missing="$missing $mw"
    done
    if [ -n "$missing" ]; then
      echo "FAIL  routes.yml lacks middleware(s) from routes.yml.example:$missing"
      echo "      merge the example's middlewares section and add them to each router"
      bad=1
    else
      echo "ok    routes.yml middlewares"
    fi
  fi

  # --- secrets ---
  local public
  public=$(env_get PUBLIC_FRONTEND_URL)
  case "$public" in
    ""|*://localhost*|*://127.0.0.1*)
      echo "ok    secrets not enforced: PUBLIC_FRONTEND_URL is '${public:-unset}', a local run"
      # The services themselves still refuse dev defaults, and would restart forever.
      case "$(env_get APP_REQUIRE_REAL_SECRETS)" in
        [Ff][Aa][Ll][Ss][Ee]) ;;
        *) local v
           # The registry tokens' dev defaults have no change-me in them.
           for v in PATCHBAY_API_KEY INTERNAL_TASK_TOKEN BACKOFFICE_INGRESS_TOKEN REGISTRY_TOKEN REGISTRY_BACKEND_TOKEN \
                    LINK_SIGNING_SECRET ENGINE_DB_PASSWORD WEBCLIENT_JWT_SECRET \
                    KEYCLOAK_BACKEND_CLIENT_SECRET KEYCLOAK_WEBAPPS_CLIENT_SECRET \
                    KEYCLOAK_BUSINESS_CLIENT_SECRET BACKEND_DB_PASSWORD RUSTFS_SECRET_KEY PAYMENT_PROVIDER_SECRET \
                    DOCUMENTS_ENGINE_TOKEN DOCUMENTS_BACKEND_TOKEN DOCUMENTS_DB_PASSWORD; do
             case "$(env_get "$v")" in
               ""|*change-me*|"$(grep -oE "\\\$\\{$v:-[^}]*\\}" docker-compose.yml | head -n 1 | sed 's/^[^-]*-//; s/}$//')")
                 echo "FAIL  $v is unset or its dev default, and the engine, backend or document service refuses that; set it in .env,"
                 echo "      or put APP_REQUIRE_REAL_SECRETS=false there for a local evaluation"
                 bad=1 ;;
             esac
           done ;;
      esac
      return "$bad" ;;
  esac
  # From the compose file, so a new secret is covered: a default with change-me, or a name
  # that says secret, token or password. One with an empty default is optional.
  local m var def seen=" " value unset="" defaulted="" placeholder=""
  while IFS= read -r m; do
    var=${m#\$\{}; var=${var%%:-*}
    def=${m#*:-}; def=${def%\}}
    case "$def" in
      *change-me*) ;;
      *) case "$var" in *_SECRET|*_TOKEN|*_PASSWORD|*_PASSWORD_SHA2) ;; *) continue ;; esac ;;
    esac
    case "$seen" in *" $var "*) continue ;; esac
    seen="$seen$var "
    value=$(env_get "$var")
    case "$value" in
      [Cc][Hh][Aa][Nn][Gg][Ee][_-][Mm][Ee]*) placeholder="$placeholder $var"; continue ;;
    esac
    if [ -z "$value" ]; then [ -z "$def" ] || unset="$unset $var"
    elif [ "$value" = "$def" ]; then defaulted="$defaulted $var"
    fi
  done < <(grep -oE '\$\{[A-Z0-9_]+:-[^}]*\}' docker-compose.yml)
  if [ -n "$unset$defaulted$placeholder" ]; then
    [ -n "$unset" ] && echo "FAIL  not set in .env:$unset"
    [ -n "$defaulted" ] && echo "FAIL  still the committed dev default:$defaulted"
    [ -n "$placeholder" ] && echo "FAIL  still the placeholder of .env.example:$placeholder"
    echo "      compose would run $public on secrets published in the repo; set each"
    echo "      to a fresh value, e.g. openssl rand -hex 32"
    bad=1
  else
    echo "ok    secrets ($(echo $seen | wc -w) checked, none default)"
  fi
  # OpenObserve does not start with a weaker one.
  local oo
  oo=$(env_get OPENOBSERVE_PASSWORD)
  if [ -n "$oo" ]; then
    # Compose would change a $ or a # in .env, and a quote would end the smoke test's login.
    if printf '%s' "$oo" | LC_ALL=C grep -q '[^A-Za-z0-9._-]'; then
      echo "FAIL  OPENOBSERVE_PASSWORD may hold only letters, digits and - _ ."
      bad=1
    elif [ "${#oo}" -lt 20 ] || ! printf '%s' "$oo" | LC_ALL=C grep -q '[a-z]' || ! printf '%s' "$oo" | LC_ALL=C grep -q '[A-Z]' \
         || ! printf '%s' "$oo" | grep -q '[0-9]' || ! printf '%s' "$oo" | LC_ALL=C grep -q '[^A-Za-z0-9]'; then
      echo "FAIL  OPENOBSERVE_PASSWORD needs 20 characters with a lower-case and an upper-case letter,"
      echo "      a digit and one of - _ . ; e.g. echo \"Aa1-\$(openssl rand -hex 16)\""
      bad=1
    else
      echo "ok    OPENOBSERVE_PASSWORD"
    fi
  fi
  # The console has no lockout, so the length is what stands against guessing.
  local pw
  pw=$(env_get PATCHBAY_ADMIN_PASSWORD)
  if [ -n "$pw" ] && [ "${#pw}" -lt 20 ]; then
    echo "FAIL  PATCHBAY_ADMIN_PASSWORD is shorter than 20 characters; e.g. openssl rand -hex 16"
    bad=1
  elif [ -n "$pw" ]; then
    echo "ok    PATCHBAY_ADMIN_PASSWORD length"
  fi
  # A bare port would publish the console on every address.
  local console bind default
  for console in PATCHBAY_HTTP_PORT=127.0.0.1:8103 OPENOBSERVE_HTTP_PORT=127.0.0.1:9900; do
    default=${console#*=}; console=${console%%=*}
    bind=$(env_get "$console")
    case "$bind" in
      "" | 127.*:[0-9]* | "[::1]":[0-9]*)
        echo "ok    $console on loopback (${bind:-default $default})" ;;
      *)
        echo "FAIL  $console=$bind must be ip:port on loopback, e.g. $default"
        bad=1 ;;
    esac
  done
  case "$(env_get APP_REQUIRE_REAL_SECRETS)" in
    [Ff][Aa][Ll][Ss][Ee])
      echo "FAIL  APP_REQUIRE_REAL_SECRETS=false is for a local evaluation only; remove it from .env"
      bad=1 ;;
  esac
  # Only a warning: a demo may do without, and a deploy must not wait for a backup server.
  local last
  if [ ! -f "$HOST_DIR/backup.env" ]; then
    echo "WARN  no backup.env: backups stay on this host only (docs/deployment.md)"
  else
    last=$(cat "$HOST_DIR/.last-backup" 2>/dev/null || echo 0)
    if [ $(($(date +%s) - last)) -gt 93600 ]; then
      echo "WARN  no off-host backup in the last 26 hours; run ./backup.sh run and check its schedule"
    else
      echo "ok    off-host backup"
    fi
  fi
  return "$bad"
}

if [ "$CHECK_ONLY" = 1 ]; then
  say "host checks against $HOST_DIR"
  if host_checks; then say "ready to deploy"; exit 0; fi
  echo >&2
  echo "NOT ready: fix the FAIL lines above on the host, then re-run." >&2
  exit 1
fi

# --- 1. refresh the bundle from git (when it is a clone, not a tarball) ----
if [ "$DO_GIT" = 1 ] && git -C .. rev-parse --git-dir >/dev/null 2>&1; then
  say "git fetch"
  git -C .. fetch
  upstream=$(git -C .. rev-parse --abbrev-ref '@{upstream}' 2>/dev/null || echo "")
  if [ -z "$upstream" ]; then
    echo "current branch has no upstream — skipping git pull" >&2
  else
    # Git will not merge per-host edits in skip-worktree'd files.
    mapfile -t skipped < <(git -C .. ls-files -v | awk '$1=="S"{$1="";sub(/^ /,"");print}')
    if [ "${#skipped[@]}" -gt 0 ]; then
      clash=$(git -C .. diff --name-only "HEAD..$upstream" -- "${skipped[@]}")
      if [ -n "$clash" ]; then
        echo "REFUSING to pull: upstream changed file(s) you hold per-host edits on:" >&2
        echo "$clash" >&2
        echo "Hand-merge (git update-index --no-skip-worktree <file>, merge, re-mark), then re-run." >&2
        exit 1
      fi
    fi
    say "git merge --ff-only $upstream"
    git -C .. merge --ff-only "$upstream"
  fi
fi

# After the pull, so the checks read the files being deployed.
say "host checks"
if ! host_checks; then
  echo >&2
  echo "REFUSING to deploy: fix the FAIL lines above on the host, then re-run." >&2
  exit 1
fi

# --- 2. count the accounts, back up the persistent data -------------------
REALM=openregistry

# kc_admin <kcadm args...>: kcadm.sh in the running Keycloak. The first line of stdin is the
# password (kc_password), so it is on no command line; the rest is for the command.
kc_password() {
  local pw
  pw=$(env_get KEYCLOAK_ADMIN_PASSWORD)
  printf '%s\n' "${pw:-admin}"
}
kc_admin() {
  local user
  user=$(env_get KEYCLOAK_ADMIN)
  docker compose "${PROFILES[@]}" exec -T keycloak sh -c '
    IFS= read -r pw
    k=/opt/keycloak/bin/kcadm.sh; c=/tmp/kcadm-deploy.$$.config
    trap "rm -f \"$c\"" EXIT
    KC_CLI_PASSWORD=$pw "$k" config credentials --config "$c" --server http://localhost:8080 \
      --realm master --user "$1" >/dev/null 2>&1 || exit 3
    shift; "$k" "$@" --config "$c"' sh "${user:-admin}" "$@"
}
kc_user_count() {
  kc_password | kc_admin get users/count -r "$REALM" | tr -d '[:space:]'
}

# exported_users count|payload|verify [<seeded username>...]: counts the accounts of a realm
# export on stdin, prints their partial import, or lists the ones whose id differs in the
# live realm (exit 4). Runs in the mcp image, so the host needs no JSON tool.
exported_users() {
  local image
  image=$(docker compose "${PROFILES[@]}" config --images | grep -E -- '-mcp:' | head -1)
  docker run --rm -i --network none --entrypoint node "$image" -e '
    const [mode, ...seeded] = process.argv.slice(1);
    const input = JSON.parse(require("fs").readFileSync(0, "utf8"));
    const realm = mode === "verify" ? input.export : input;
    const users = (realm.users || []).filter((u) => !u.serviceAccountClientId);
    if (mode === "count") console.log(users.length);
    else if (mode === "payload") process.stdout.write(JSON.stringify({ ifResourceExists: "SKIP", users }));
    else {
      const live = new Map(input.live.map((u) => [u.username, u.id]));
      const bad = users.filter((u) => !seeded.includes(u.username) && live.get(u.username) !== u.id);
      for (const u of bad) console.log(`${u.username} (${live.has(u.username) ? "held by another account" : "missing"})`);
      process.exit(bad.length ? 4 : 0);
    }' "$@"
}

# seeded_usernames: a new realm creates these with ids of its own.
seeded_usernames() {
  grep -oE '"username"[[:space:]]*:[[:space:]]*"[^"]*"' keycloak/openregistry-users-0.json \
    | sed -E 's/.*"([^"]*)"$/\1/' || true
}

# pending_exports: every cut-over export not imported yet.
pending_exports() {
  local f
  for f in keycloak-devfile-*/export.json; do
    if [ -f "$f" ] && [ ! -f "${f%/export.json}/imported" ]; then printf '%s\n' "$f"; fi
  done
}

# Without KC_DB the accounts are in a file inside the container, which `up -d` replaces, so
# the cut-over moves them to Postgres (docs/deployment.md).
old_kc=""
kc_any=$(docker compose "${PROFILES[@]}" ps -a -q keycloak 2>/dev/null || true)
if [ -n "$kc_any" ]; then
  # Read whole first: grep -q exiting early would SIGPIPE docker under pipefail.
  kc_env=$(docker inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$kc_any")
  if ! grep -q '^KC_DB=' <<<"$kc_env"; then old_kc=$kc_any; fi
fi

# An export a failed run left may hold accounts the running Keycloak does not have yet.
mapfile -t pending < <(pending_exports)
pending_most=0
for export in "${pending[@]}"; do
  n=$(exported_users count <"$export") || n=""
  case "$n" in ""|*[!0-9]*)
    echo "REFUSING to deploy: cannot count the accounts in $export, an export not imported yet." >&2
    exit 1 ;;
  esac
  if [ "$n" -gt "$pending_most" ]; then pending_most=$n; fi
done
if [ "${#pending[@]}" -gt 0 ]; then
  echo "not imported yet: ${pending[*]} (at most $pending_most accounts)"
fi

users_before=""
if [ -n "$(docker compose "${PROFILES[@]}" ps -q keycloak 2>/dev/null || true)" ]; then
  say "counting accounts in realm $REALM"
  users_before=$(kc_user_count) || users_before=""
  case "$users_before" in
    ""|*[!0-9]*)
      echo "REFUSING to deploy: cannot log in to Keycloak as the bootstrap admin with" >&2
      echo "KEYCLOAK_ADMIN / KEYCLOAK_ADMIN_PASSWORD from .env. The realm sync uses the same" >&2
      echo "login and would fail after the images changed. If the password was changed in" >&2
      echo "Keycloak, put the same value in .env (Keycloak keeps its admin across restarts)." >&2
      exit 1 ;;
  esac
  echo "$users_before accounts"
  if [ "$pending_most" -gt "$users_before" ]; then
    users_before=$pending_most
    echo "counting $users_before, the accounts of the export not imported yet"
  fi
elif [ "${#pending[@]}" -gt 0 ]; then
  # A cut-over that failed after the export leaves this.
  users_before=$pending_most
  old_kc=""
  echo "Keycloak is not running; counting $users_before, the accounts of the export not imported yet"
elif [ -n "$old_kc" ]; then
  echo "REFUSING to deploy: the Keycloak container exists but is not running, so its" >&2
  echo "accounts cannot be counted. Start it (docker start $kc_any) and re-run." >&2
  exit 1
elif [ -n "$kc_any" ]; then
  echo "REFUSING to deploy: the Keycloak container exists but is not running, so its" >&2
  echo "accounts cannot be counted. Start it with its dependencies and re-run:" >&2
  echo "    docker compose up -d keycloak" >&2
  echo "If it does not come up: docker compose logs postgres-setup keycloak" >&2
  exit 1
else
  echo "no Keycloak yet (first deploy): nothing to count"
fi

project=$(docker compose "${PROFILES[@]}" config 2>/dev/null | awk '/^name:/{print $2; exit}')
kc_dump=""
if [ "$DO_BACKUP" = 1 ]; then
  stamp=$(date +%Y%m%d-%H%M%S)
  if [ -n "$(docker compose "${PROFILES[@]}" ps -q postgres 2>/dev/null || true)" ]; then
    for db in openregistry_cib7 openregistry_backend openregistry_documents openregistry_keycloak openregistry_persons openregistry_registry; do
      if [ "$(docker compose "${PROFILES[@]}" exec -T postgres psql -U postgres -d postgres -tAc \
            "SELECT 1 FROM pg_database WHERE datname = '$db'")" != 1 ]; then
        echo "no $db database yet: nothing to dump"; continue
      fi
      say "dumping database $db -> pg-$db-$stamp.dump"
      # Holds password hashes and personal data: readable by this user only.
      (umask 077 && docker compose "${PROFILES[@]}" exec -T postgres pg_dump -U postgres -Fc "$db" > "pg-$db-$stamp.dump.part")
      mv "pg-$db-$stamp.dump.part" "pg-$db-$stamp.dump"
      if [ "$db" = openregistry_keycloak ]; then kc_dump="$PWD/pg-$db-$stamp.dump"; fi
    done
  else
    echo "postgres is not running: no database to dump"
  fi
  vol="${project}_rustfs-data"
  if [ -n "$project" ] && docker volume inspect "$vol" >/dev/null 2>&1; then
    say "backing up $vol -> rustfs-backup-$stamp.tgz"
    (umask 077 && docker run --rm -v "$vol":/data:ro alpine:3.24 tar czf - -C / data \
      > "rustfs-backup-$stamp.tgz.part")
    mv "rustfs-backup-$stamp.tgz.part" "rustfs-backup-$stamp.tgz"
  else
    echo "no ${vol} volume yet: no documents to back up"
  fi
fi

# --- 3. confirm, pull, up ---------------------------------------------------
if [ "$ASSUME_YES" != 1 ]; then
  echo
  echo "Pulling images recreates every container whose image or settings changed."
  echo "Cases, documents and accounts stay in Postgres and RustFS${kc_dump:+ (backed up above)}."
  [ -n "$old_kc" ] && echo "Keycloak moves to Postgres: its accounts are exported first (cut-over)."
  printf 'Continue? [y/N] '
  read -r answer
  case "$answer" in y|Y|yes|YES) ;; *) echo "aborted"; exit 1 ;; esac
fi

say "docker compose pull"
docker compose "${PROFILES[@]}" pull

# Cut-over, first half: before any `up` that replaces the old container.
if [ -n "$old_kc" ]; then
  # Checked while the old Keycloak still serves, or a failure would leave no login.
  say "cut-over: preparing the keycloak database (postgres-setup)"
  setup_code=""
  if docker compose "${PROFILES[@]}" up -d postgres postgres-setup; then
    setup_id=$(docker compose "${PROFILES[@]}" ps -a -q postgres-setup)
    if [ -n "$setup_id" ] && timeout 300 docker wait "$setup_id" >/dev/null; then
      setup_code=$(docker inspect -f '{{.State.ExitCode}}' "$setup_id")
    fi
  fi
  if [ "$setup_code" != 0 ]; then
    echo "REFUSING to deploy: postgres-setup did not complete (exit code ${setup_code:-none})," >&2
    echo "so the new Keycloak could not start. Keycloak was not touched and still serves" >&2
    echo "its accounts. The cause is in: docker compose logs postgres-setup" >&2
    echo "(often a POSTGRES_PASSWORD in .env that does not open the existing volume)." >&2
    echo "Postgres itself may have been recreated with the new settings; the services" >&2
    echo "still running reconnect to it." >&2
    exit 1
  fi

  cut_dir="$PWD/keycloak-devfile-$(date +%Y%m%d-%H%M%S)"
  cut_box="${project:-deploy}-keycloak-cutover"
  cut_image_id=""
  cut_refuse() {
    # A hang-up leaves stderr dead: a failed echo must not stop the rollback.
    trap '' INT TERM HUP PIPE
    set +e
    echo "REFUSING to deploy: cut-over failed: $1" >&2
    docker rm -f "$cut_box" >/dev/null 2>&1 || true
    if [ -n "$cut_image_id" ]; then docker rmi "$cut_image_id" >/dev/null 2>&1 || true; fi
    # Kept as evidence, but never imported: it may be stale or incomplete.
    if [ -f "$cut_dir/export.json" ]; then
      mv -f "$cut_dir/export.json" "$cut_dir/export.json.refused" \
        && chmod 600 "$cut_dir/export.json.refused" \
        && echo "The export is kept as $cut_dir/export.json.refused and will not be imported." >&2
    fi
    if docker start "$old_kc" >/dev/null; then
      echo "The old Keycloak runs again with its accounts; nothing else was changed." >&2
    else
      echo "The old Keycloak did not start again: docker start $old_kc" >&2
    fi
    exit 1
  }
  say "cut-over: exporting the $users_before accounts of the old Keycloak into $cut_dir"
  # Holds password hashes: readable by this user only.
  (umask 077 && mkdir "$cut_dir")
  trap 'cut_refuse "interrupted"' INT TERM HUP PIPE
  docker stop "$old_kc" >/dev/null || cut_refuse "docker stop $old_kc"
  # The rollback copy. docker cp refuses a stopped container with nested bind mounts.
  docker export "$old_kc" | tar -x -C "$cut_dir" opt/keycloak/data/h2 \
    && [ -s "$cut_dir/opt/keycloak/data/h2/keycloakdb.mv.db" ] \
    || cut_refuse "copying /opt/keycloak/data/h2 out of $old_kc"
  # kc.sh export needs a stopped server; a committed copy leaves the old container alone.
  docker rm -f "$cut_box" >/dev/null 2>&1 || true
  cut_image_id=$(docker commit "$old_kc") || cut_refuse "docker commit $old_kc"
  docker run --name "$cut_box" --network none --entrypoint /opt/keycloak/bin/kc.sh "$cut_image_id" \
      export --dir /tmp/kc-export --realm "$REALM" --users realm_file >"$cut_dir/export.log" 2>&1 \
    || cut_refuse "kc.sh export (log: $cut_dir/export.log)"
  docker cp "$cut_box:/tmp/kc-export/$REALM-realm.json" "$cut_dir/export.json" >/dev/null \
    || cut_refuse "reading the export out of $cut_box"
  chmod 600 "$cut_dir/export.json" || cut_refuse "chmod 600 $cut_dir/export.json"
  # The container and the committed image hold the password hashes too.
  docker rm -f "$cut_box" >/dev/null || cut_refuse "removing $cut_box"
  docker rmi "$cut_image_id" >/dev/null || cut_refuse "removing the image $cut_image_id"
  cut_image_id=""
  exported=$(exported_users count <"$cut_dir/export.json") || exported=""
  case "$exported" in ""|*[!0-9]*) cut_refuse "counting the accounts in $cut_dir/export.json" ;; esac
  if [ "$exported" -lt "$users_before" ]; then
    cut_refuse "the export holds $exported accounts, the old Keycloak counted $users_before"
  fi
  trap - INT TERM HUP PIPE
  # This export holds everything an earlier one did; importing the earlier one first would
  # bring back old passwords and deleted accounts.
  for earlier in $(pending_exports); do
    if [ "$earlier" != "${cut_dir##*/}/export.json" ]; then
      if ! mv -f "$earlier" "$earlier.superseded"; then
        echo "FAIL: could not set aside $earlier; move it away by hand and re-run deploy.sh" >&2
        exit 1
      fi
      echo "superseded by this export: $earlier"
    fi
  done
  echo "exported $exported accounts (rollback copy of the data: $cut_dir/opt/keycloak/data/h2)"
fi

# Cut-over, second half: the import follows the realm sync at once, because registration is
# open. The ids are checked, because an account registered meanwhile under an exported
# username would own its cases.
cut_failed() {
  echo "FAIL: $1" >&2
  echo "The accounts of the old Keycloak are in $2 (not imported yet). Fix the cause and" >&2
  echo "re-run deploy.sh: it imports every keycloak-devfile-*/export.json not marked imported." >&2
  if [ -n "$old_kc" ] && docker inspect "$old_kc" >/dev/null 2>&1; then
    echo "To go back for now, start the old Keycloak, which still exists: docker start $old_kc" >&2
  else
    echo "To go back instead, see docs/deployment.md, Rolling back the cut-over." >&2
  fi
  exit 1
}
mapfile -t pending < <(pending_exports)
if [ "${#pending[@]}" -gt 0 ]; then
  say "cut-over: starting Keycloak on Postgres and the realm sync"
  docker compose "${PROFILES[@]}" up -d keycloak-config \
    || cut_failed "docker compose up -d keycloak-config failed" "${pending[*]}"
  sync_id=$(docker compose "${PROFILES[@]}" ps -a -q keycloak-config)
  sync_code=""
  if [ -n "$sync_id" ] && timeout 600 docker wait "$sync_id" >/dev/null; then
    sync_code=$(docker inspect -f '{{.State.ExitCode}}' "$sync_id")
  fi
  [ "$sync_code" = 0 ] \
    || cut_failed "the realm sync exited with ${sync_code:-no exit code}: docker compose logs keycloak-config" "${pending[*]}"
  read -r -a seeded <<<"$(seeded_usernames | tr '\n' ' ')"
  [ "${#seeded[@]}" -gt 0 ] \
    || cut_failed "no username read from keycloak/openregistry-users-0.json, so the imported ids cannot be checked" "${pending[*]}"
  for export in "${pending[@]}"; do
    say "cut-over: importing the accounts of $export"
    if ! result=$({ kc_password; exported_users payload <"$export"; } \
          | kc_admin create partialImport -r "$REALM" -f - -o 2>&1); then
      printf '%s\n' "$result" | head -5 >&2
      cut_failed "importing $export failed" "$export"
    fi
    printf '%s\n' "$result" | grep -E '"(added|skipped|overwritten)"' | tr -d ' ,' | tr '\n' ' ' || true
    echo
    live=$(kc_password | kc_admin get users -r "$REALM" --fields id,username --offset 0 --limit 1000000) \
      && [ -n "$live" ] || cut_failed "listing the accounts after importing $export" "$export"
    verify_code=0
    mismatch=$({ printf '{"export":'; cat "$export"; printf ',"live":%s}' "$live"; } \
      | exported_users verify "${seeded[@]}") || verify_code=$?
    if [ "$verify_code" = 4 ]; then
      echo "FAIL: after importing $export, these usernames do not belong to the exported accounts:" >&2
      printf '%s\n' "$mismatch" | sed 's/^/    /' >&2
      echo "An account \"held by another account\" was registered after the new Keycloak came up," >&2
      echo "and would own the original's cases. Delete it (admin console, realm $REALM, Users)," >&2
      echo "then re-run deploy.sh: it imports the original with its id and password." >&2
      echo "A \"missing\" account was most likely skipped because another account registered" >&2
      echo "since holds its email address. Delete that account or change its email, then" >&2
      echo "re-run deploy.sh." >&2
      exit 1
    elif [ "$verify_code" != 0 ]; then
      printf '%s\n' "$mismatch" | head -5 >&2
      cut_failed "the check of the imported ids could not run (exit code $verify_code)" "$export"
    fi
    echo "every exported account is in realm $REALM with its exported id"
    touch "${export%/export.json}/imported"
  done
fi

say "docker compose up -d"
started_us=$(($(date +%s) * 1000000))
docker compose "${PROFILES[@]}" up -d --remove-orphans
# Compose does not see a changed file in a mounted folder, and this one holds the privacy
# filter.
docker compose "${PROFILES[@]}" up -d --no-deps --force-recreate otel-collector

# --- 4. smoke tests ---------------------------------------------------------
base=$(grep -E '^PUBLIC_FRONTEND_URL=' .env 2>/dev/null | tail -1 | cut -d= -f2- || true)
base=${base:-http://localhost:3000}

# Not routed by the ingress, so probed inside its container.
say "waiting for Patchbay"
ok=0
for _ in $(seq 1 36); do
  if docker compose "${PROFILES[@]}" exec -T patchbay \
       curl -fsS --max-time 5 http://localhost:8080/actuator/health/readiness >/dev/null 2>&1; then
    ok=1; break
  fi
  sleep 5
done
[ "$ok" = 1 ] || { echo "FAIL: Patchbay is not ready — docker compose logs patchbay" >&2; exit 1; }

say "waiting for the engine at $base (first boot takes a minute — it waits for Keycloak)"
# The backend reads this list from the engine, so an answer proves both are up. It must
# name no service: a deployment may hide any.
ok=0
for _ in $(seq 1 60); do
  if curl -fsS --max-time 5 "$base/api/public/services" 2>/dev/null | grep -q '"key"'; then
    ok=1; break
  fi
  sleep 5
done
[ "$ok" = 1 ] || { echo "FAIL: engine did not come up — docker compose logs cib7" >&2; exit 1; }

fail=0
check() { # check <label> <url> [<expected-substring>]
  body=$(curl -fsS --max-time 10 "$2" 2>&1) \
    && { [ -z "${3:-}" ] || printf '%s' "$body" | grep -q "$3"; } \
    && echo "PASS  $1" \
    || { echo "FAIL  $1  ($2)"; fail=1; }
}
check "services        " "$base/api/public/services" '"key"'
# 404 from the ingress, not the engine's own 401 or the SPA shell.
for path in engine-rest/process-definition camunda/app/; do
  code=$(curl -s -o /dev/null --max-time 10 -w '%{http_code}' "$base/$path" || echo 000)
  if [ "$code" = 404 ]; then echo "PASS  engine not public (/$path)"; else echo "FAIL  engine not public (/$path -> $code, expected 404)"; fail=1; fi
done
# The backend itself answers an unknown public path with 404; with it down the ingress
# answers 502 to 504.
code=$(curl -s -o /dev/null --max-time 10 -w '%{http_code}' "$base/api/public/smoke-test-unknown" || echo 000)
if [ "$code" = 404 ]; then echo "PASS  backend API"; else echo "FAIL  backend API       (unknown public path -> $code, expected the backend's 404)"; fail=1; fi
# The same for the domain registry, whose errors the ingress turns into 404.
code=$(curl -s -o /dev/null --max-time 10 -w '%{http_code}' "$base/registry/smoke_test_unknown" || echo 000)
if [ "$code" = 404 ]; then echo "PASS  registry route"; else echo "FAIL  registry route    (unknown registry -> $code, expected 404)"; fail=1; fi
check "frontend        " "$base/"
check "mobile app      " "$base/mobile/"
check "MCP manifest    " "$base/.well-known/mcp.json" "mcp"

# The login goes to curl on stdin, so the password is on no command line.
if body=$(docker compose "${PROFILES[@]}" exec -T patchbay sh -c \
     'printf "user = \"%s:%s\"\n" "$MAPPER_ADMIN_USER" "$(printf "%s" "$MAPPER_ADMIN_PASSWORD" | sed "s/[\\\\\"]/\\\\&/g")" | curl -fsS --max-time 10 -K - http://localhost:8080/admin/integrations' 2>&1); then
  printf '%s' "$body" | patchbay_integrations_ok || fail=1
else
  echo "FAIL  patchbay integrations (GET /admin/integrations failed)"; fail=1
fi

# A wrong login loses logs and traces with no other sign. The requests above made traces;
# the log message is sent here, because a deploy that restarts nothing may log nothing.
log_user=$(env_get OPENOBSERVE_USER)
log_password=$(env_get OPENOBSERVE_PASSWORD)
log_port=$(env_get OPENOBSERVE_HTTP_PORT)
# arrived <logs|traces> <condition>: the login goes to curl on stdin, so the password is on
# no command line.
arrived() {
  printf 'user = "%s:%s"\n' "${log_user:-admin@example.com}" "${log_password:-Openobserve-change-me1}" \
    | curl -fsS --max-time 10 -K - -H 'Content-Type: application/json' \
        "http://${log_port:-127.0.0.1:9900}/api/default/_search?type=$1" \
        -d "{\"query\":{\"sql\":\"SELECT service_name FROM \\\"openregistry\\\" WHERE $2\",\"start_time\":$started_us,\"end_time\":$(($(date +%s) * 1000000 + 1000000)),\"from\":0,\"size\":1}}" 2>/dev/null \
    | grep -q '"service_name":"'
}
logs=0; traces=0
for _ in $(seq 1 24); do
  curl -fsS -o /dev/null --max-time 10 "$base/api/public/smoke-test-unknown" 2>/dev/null || true
  docker compose "${PROFILES[@]}" exec -T mcp node -e '
    const attributes = [{ key: "service.name", value: { stringValue: "deploy" } }];
    const logRecords = [{ timeUnixNano: `${Date.now()}000000`, severityNumber: 9, severityText: "INFO", body: { stringValue: "deploy smoke test" } }];
    fetch(`${process.env.OTEL_EXPORTER_OTLP_ENDPOINT}/v1/logs`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ resourceLogs: [{ resource: { attributes }, scopeLogs: [{ logRecords }] }] }),
    }).catch(() => {});' >/dev/null 2>&1 || true
  sleep 5
  if arrived logs "service_name = 'deploy'"; then logs=1; fi
  if arrived traces "service_name = 'backend'"; then traces=1; fi
  if [ "$logs$traces" = 11 ]; then break; fi
done
for kind in logs traces; do
  if [ "${!kind}" = 1 ]; then echo "PASS  $kind reach OpenObserve"; else
    echo "FAIL  $kind do not reach OpenObserve — docker compose logs otel-collector openobserve"; fail=1
  fi
done

# A 200 without a login would make every capability link public.
if [ -f traefik/dynamic/routes.yml ] && grep -q 'mailpit-auth' traefik/dynamic/routes.yml; then
  code=$(curl -s -o /dev/null --max-time 10 -w '%{http_code}' "$base/mailpit/" || echo 000)
  case "$code" in
    302|401|403) echo "PASS  mailpit gate     (anonymous -> $code)" ;;
    *)           echo "FAIL  mailpit gate     (anonymous -> $code, expected a redirect to login)"; fail=1 ;;
  esac
fi

# No deploy step may delete an account; fewer accounts now means one did.
if [ -n "$users_before" ]; then
  users_after=$(kc_user_count) || users_after=""
  if [ "$users_after" = "$users_before" ] || { [ -n "$users_after" ] && [ "$users_after" -gt "$users_before" ] 2>/dev/null; }; then
    echo "PASS  accounts        ($users_before before, $users_after after)"
  else
    echo "FAIL  accounts        (${users_before} before, ${users_after:-unknown} after; the database"
    echo "      backup is ${kc_dump:-${cut_dir:-not taken (--no-backup)}})"
    fail=1
  fi
fi

if [ "$fail" = 1 ]; then
  echo
  echo "Deploy finished but smoke tests FAILED — inspect: docker compose logs -f" >&2
  exit 1
fi

# --- 5. prune, only after a good deploy -------------------------------------
KEEP_BACKUPS=5
# prune_backups <prefix> <suffix>: the stamp sorts by time.
prune_backups() {
  local f
  for f in $(ls -1 "$1"[0-9]*"$2" 2>/dev/null | sort -r | tail -n +$((KEEP_BACKUPS + 1))); do
    rm -f -- "$f" && echo "removed old backup $f"
  done
}
say "pruning old backups and images"
for db in openregistry_cib7 openregistry_backend openregistry_documents openregistry_keycloak openregistry_persons openregistry_registry; do
  prune_backups "pg-$db-" .dump
done
prune_backups rustfs-backup- .tgz
# Docker lists Docker Hub images without the registry's name.
image_prefix=$(env_get IMAGE_PREFIX)
image_prefix=${image_prefix:-docker.io/krixerx/openregistry}
image_prefix=${image_prefix#docker.io/}
image_tag=$(env_get TAG)
docker image ls --format '{{.Repository}}:{{.Tag}}' | while IFS= read -r image; do
  case "$image" in
    *":${image_tag:-latest}"|*":<none>") ;;
    # Without --force, so an image a container still uses stays.
    "$image_prefix"-*) docker image rm "$image" >/dev/null 2>&1 && echo "removed old image $image" || true ;;
  esac
done
say "deploy OK — $(docker compose "${PROFILES[@]}" ps --format '{{.Service}} {{.Status}}' | wc -l) services up"
