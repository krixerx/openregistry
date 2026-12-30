#!/bin/sh
# Creates each service's database and login role if missing: on the first start of a volume,
# and on every `up` from postgres-setup. It never changes an existing password.

# CREATE DATABASE cannot run in a DO block, so \gexec runs the generated statements. psql
# quotes the passwords itself, so none can break out of the SQL.
set -eu

psql -v ON_ERROR_STOP=1 --username "${POSTGRES_USER:-postgres}" --dbname postgres \
  -v engine_pw="$ENGINE_DB_PASSWORD" \
  -v backend_pw="$BACKEND_DB_PASSWORD" \
  -v documents_pw="$DOCUMENTS_DB_PASSWORD" \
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

SELECT format('CREATE ROLE documents LOGIN PASSWORD %L', :'documents_pw')
  WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'documents') \gexec
SELECT 'CREATE DATABASE openregistry_documents OWNER documents'
  WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'openregistry_documents') \gexec
REVOKE ALL ON DATABASE openregistry_documents FROM PUBLIC;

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
