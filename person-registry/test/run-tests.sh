#!/bin/sh
# Migrates a throwaway Postgres with the person-registry image and runs registry_test.sql on it.
# Needs Docker only; nothing is mounted, so it runs the same on Linux, macOS and Git Bash.
#   person-registry/test/run-tests.sh
set -eu

module=$(cd "$(dirname "$0")/.." && pwd)
repo=$(cd "$module/.." && pwd)
postgres_image=postgres:17.11-alpine3.24
name=person-registry-test-$$
image=openregistry-person-registry:test

cleanup() {
  docker rm -f "$name-db" >/dev/null 2>&1 || true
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
  -e FLYWAY_URL="jdbc:postgresql://$name-db:5432/openregistry_persons" \
  -e FLYWAY_USER=persons -e FLYWAY_PASSWORD=test \
  "$image" >/dev/null

docker exec -i "$name-db" psql -q -U postgres -d openregistry_persons < "$module/test/registry_test.sql"
