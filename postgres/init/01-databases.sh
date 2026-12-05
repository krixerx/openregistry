#!/bin/sh
# Creates one database and one login role per service (cib7, backend,
# keycloak), so no service can read another's tables (docs/security.md:
# internal services share only what they must). Each role owns its database;
# Flyway (cib7, backend) or Keycloak itself creates the tables in it.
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
  -v keycloak_pw="$KEYCLOAK_DB_PASSWORD" <<'SQL'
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
SQL
