#!/usr/bin/env bash
# Sends an encrypted backup of the databases, the documents and this host's settings to the
# restic repository backup.env names, and proves it restores (docs/deployment.md).
set -euo pipefail
cd "$(dirname "$0")"
umask 077

RESTIC_IMAGE=restic/restic:0.20.0
DATABASES="openregistry_cib7 openregistry_backend openregistry_documents openregistry_keycloak openregistry_persons openregistry_registry"
KEEP=(--keep-daily 7 --keep-weekly 5 --keep-monthly 12)
WORK=""
TEST_DB=""

say() { printf '\n==> %s\n' "$*"; }
die() { echo "FAIL  $*" >&2; exit 1; }
usage() { echo "usage: backup.sh run | verify | fetch <empty dir>" >&2; exit 2; }

cleanup() {
  [ -z "$TEST_DB" ] || docker rm -fv "$TEST_DB" >/dev/null 2>&1 || true
  # Restored documents belong to RustFS's user, so only a container's root can delete them.
  if [ -n "$WORK" ]; then
    docker run --rm --network none -v "$WORK":/work --entrypoint sh "$RESTIC_IMAGE" \
      -c 'rm -rf /work/*' >/dev/null 2>&1 || true
    rm -rf -- "$WORK"
  fi
}
trap cleanup EXIT

# restic <docker run options...> -- <restic arguments...>: on no network of the stack, so the
# one container that talks to the outside reaches no service.
restic() {
  local opts=()
  while [ "$1" != -- ]; do opts+=("$1"); shift; done
  shift
  case "$REPOSITORY" in /*) opts+=(-v "$REPOSITORY:$REPOSITORY") ;; esac
  # One fixed host name, because retention groups backups by it.
  docker run --rm --env-file backup.env -e RESTIC_HOST=openregistry "${opts[@]}" \
    "$RESTIC_IMAGE" --no-cache "$@"
}

new_work() { WORK=$(mktemp -d "$PWD/backup-work-XXXXXX"); }

run_backup() {
  local volume project db code=0
  project=$(docker compose config 2>/dev/null | awk '/^name:/{print $2; exit}')
  volume="${project}_rustfs-data"
  docker volume inspect "$volume" >/dev/null 2>&1 || die "no volume $volume"

  # 10 is restic's code for a repository that does not exist; a wrong password is 12.
  restic -- cat config >/dev/null 2>&1 || code=$?
  case "$code" in
    0) ;;
    10) say "creating the repository"; restic -- init ;;
    *) restic -- cat config >/dev/null || die "cannot open the repository (restic exit code $code)" ;;
  esac

  new_work
  mkdir "$WORK/databases" "$WORK/host"
  for db in $DATABASES; do
    say "dumping $db"
    # Uncompressed, so restic stores only what changed since the last dump.
    docker compose exec -T postgres pg_dump -U postgres -Fc -Z0 "$db" > "$WORK/databases/$db.dump"
  done
  local f
  for f in .env patchbay-pack.env traefik/dynamic/routes.yml traefik/dynamic/tls.yml; do
    [ ! -f "$f" ] || cp "$f" "$WORK/host/"
  done

  say "sending the backup"
  restic -v "$WORK/databases:/backup/databases:ro" -v "$WORK/host:/backup/host:ro" \
    -v "$volume:/backup/documents:ro" -- backup /backup
  say "removing old backups"
  restic -- forget "${KEEP[@]}" --prune
  date +%s > .last-backup
  say "backup OK"
}

fetch() {
  restic -v "$1:/restore" -- restore latest --target /restore
  local db
  for db in $DATABASES; do
    docker run --rm --network none -v "$1:/restore:ro" --entrypoint test "$RESTIC_IMAGE" \
      -s "/restore/backup/databases/$db.dump" || die "the backup has no $db"
  done
}

verify() {
  new_work
  say "fetching the latest backup"
  fetch "$WORK"
  local image db tables i
  image=$(docker compose config --images | awk '/(^|\/)postgres:/{i=$0} END{print i}')
  [ -n "$image" ] || die "no Postgres image in docker-compose.yml"
  say "restoring it into an empty Postgres"
  TEST_DB="openregistry-backup-verify-$$"
  docker run -d --name "$TEST_DB" --network none -e POSTGRES_PASSWORD="verify-$$" \
    -v "$WORK/backup/databases:/dumps:ro" "$image" >/dev/null
  for i in $(seq 1 60); do
    # Over TCP: the image's first start runs a temporary server on the socket only.
    docker exec "$TEST_DB" pg_isready -q -h 127.0.0.1 -U postgres && break
    [ "$i" != 60 ] || die "the test Postgres did not start"
    sleep 1
  done
  for db in $DATABASES; do
    docker exec "$TEST_DB" createdb -U postgres "$db"
    docker exec "$TEST_DB" pg_restore -U postgres --exit-on-error --no-owner --no-acl \
      -d "$db" "/dumps/$db.dump" || die "$db does not restore"
    tables=$(docker exec "$TEST_DB" psql -U postgres -d "$db" -tAc \
      "SELECT count(*) FROM pg_tables WHERE schemaname NOT IN ('pg_catalog', 'information_schema')")
    [ "$tables" -gt 0 ] || die "$db restored with no tables"
    echo "PASS  $db ($tables tables)"
  done
  echo "PASS  documents ($(docker run --rm --network none -v "$WORK:/restore:ro" --entrypoint sh \
    "$RESTIC_IMAGE" -c 'find /restore/backup/documents -type f | wc -l') files)"
  say "the latest backup restores"
}

[ $# -ge 1 ] || usage
[ -f backup.env ] || die "no backup.env: copy backup.env.example and fill it in"
REPOSITORY=$(sed -n 's/^RESTIC_REPOSITORY=//p' backup.env | tail -1 | tr -d '\r')
[ -n "$REPOSITORY" ] || die "backup.env sets no RESTIC_REPOSITORY"
grep -qE '^RESTIC_PASSWORD=.+' backup.env || die "backup.env sets no RESTIC_PASSWORD"
grep -qE '=CHANGE_ME' backup.env && die "backup.env still holds a CHANGE_ME"

exec 9>.backup.lock
flock -n 9 || die "another backup.sh is running"

case "$1" in
  run)    [ $# = 1 ] || usage; run_backup ;;
  verify) [ $# = 1 ] || usage; verify ;;
  fetch)
    [ $# = 2 ] || usage
    mkdir -p "$2"; dir=$(cd "$2" && pwd)
    [ -z "$(ls -A "$dir")" ] || die "$dir is not empty"
    fetch "$dir"
    say "the latest backup is in $dir/backup" ;;
  *) usage ;;
esac
