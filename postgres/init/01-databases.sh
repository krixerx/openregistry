#!/bin/sh
# Creates one database and one login role per service (cib7, backend,
# keycloak, persons, registry), so no service can read another's tables (docs/security.md:
# internal services share only what they must). Each role owns its database;
# Flyway (cib7, backend, person-registry-migrate, domain-registry-migrate) or
# Keycloak itself creates the tables in it. The person registry has two more
# roles: PostgREST logs in as persons_authenticator, which can do nothing but
# switch to persons_api, the role its tokens name and the only one allowed to
# call the registry's API. The domain registry has four: its PostgREST logs in
# as registry_authenticator, which can only switch to registry_anon (a request
# without a token: the public lists), registry_engine (the engine's token) or
# registry_backend (the backend's token: case records' drafts and submits).
#
# Runs twice over, and is safe to: once when the postgres container
# initialises an empty data volume (docker-entrypoint-initdb.d, over the
# local socket), and on every `docker compose up` from the one-shot
# postgres-setup service (over TCP, PGHOST and PGPASSWORD set there), which is
# how a volume created before a database was added gets it. Every statement is
# create-if-missing. CREATE DATABASE cannot run inside a DO block, so psql's
# \gexec runs each generated statement on its own.
#
# Passwords come from the container environment (docker-compose.yml, fed by
# .env). They are passed to psql as variables and quoted by psql itself
# (:'name', %L), so a password cannot break out of the SQL string.
#
# An existing role's password is never changed here. To change one, use
# ALTER ROLE ... PASSWORD in psql and the matching variable in .env together.
#
# deploy/postgres/init/01-databases.sh is a copy for the pull-only VM bundle;
# keep the two identical.
set -eu

psql -v ON_ERROR_STOP=1 --username "${POSTGRES_USER:-postgres}" --dbname postgres \
  -v engine_pw="$ENGINE_DB_PASSWORD" \
  -v backend_pw="$BACKEND_DB_PASSWORD" \
  -v keycloak_pw="$KEYCLOAK_DB_PASSWORD" \
  -v persons_pw="$PERSONS_DB_PASSWORD" \
  -v persons_authenticator_pw="$PERSONS_AUTHENTICATOR_PASSWORD" \
  -v registry_pw="$REGISTRY_DB_PASSWORD" \
  -v registry_authenticator_pw="$REGISTRY_AUTHENTICATOR_PASSWORD" <<'SQL'
SELECT format('CREATE ROLE cib7 LOGIN PASSWORD %L', :'engine_pw')
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'cib7') \gexec
SELECT 'CREATE DATABASE openregistry_cib7 OWNER cib7'
  WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'openregistry_cib7') \gexec
REVOKE ALL ON DATABASE openregistry_cib7 FROM PUBLIC;

SELECT format('CREATE ROLE backend LOGIN PASSWORD %L', :'backend_pw')
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'backend') \gexec
SELECT 'CREATE DATABASE openregistry_backend OWNER backend'
  WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'openregistry_backend') \gexec
REVOKE ALL ON DATABASE openregistry_backend FROM PUBLIC;

SELECT format('CREATE ROLE keycloak LOGIN PASSWORD %L', :'keycloak_pw')
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'keycloak') \gexec
SELECT 'CREATE DATABASE openregistry_keycloak OWNER keycloak'
  WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'openregistry_keycloak') \gexec
REVOKE ALL ON DATABASE openregistry_keycloak FROM PUBLIC;

SELECT format('CREATE ROLE persons LOGIN PASSWORD %L', :'persons_pw')
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'persons') \gexec
SELECT 'CREATE ROLE persons_api NOLOGIN'
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'persons_api') \gexec
SELECT format('CREATE ROLE persons_authenticator LOGIN NOINHERIT PASSWORD %L', :'persons_authenticator_pw')
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'persons_authenticator') \gexec
GRANT persons_api TO persons_authenticator;
SELECT 'CREATE DATABASE openregistry_persons OWNER persons'
  WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'openregistry_persons') \gexec
REVOKE ALL ON DATABASE openregistry_persons FROM PUBLIC;
GRANT CONNECT ON DATABASE openregistry_persons TO persons_authenticator;

SELECT format('CREATE ROLE registry LOGIN PASSWORD %L', :'registry_pw')
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'registry') \gexec
SELECT 'CREATE ROLE registry_anon NOLOGIN'
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'registry_anon') \gexec
SELECT 'CREATE ROLE registry_engine NOLOGIN'
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'registry_engine') \gexec
SELECT 'CREATE ROLE registry_backend NOLOGIN'
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'registry_backend') \gexec
SELECT format('CREATE ROLE registry_authenticator LOGIN NOINHERIT PASSWORD %L', :'registry_authenticator_pw')
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'registry_authenticator') \gexec
GRANT registry_anon, registry_engine, registry_backend TO registry_authenticator;
SELECT 'CREATE DATABASE openregistry_registry OWNER registry'
  WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'openregistry_registry') \gexec
REVOKE ALL ON DATABASE openregistry_registry FROM PUBLIC;
GRANT CONNECT ON DATABASE openregistry_registry TO registry_authenticator;
SQL
