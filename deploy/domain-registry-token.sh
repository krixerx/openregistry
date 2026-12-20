#!/bin/sh
# Mints a token for the domain registry (PostgREST) in the role registry_engine, or with
# --role backend in registry_backend, signed with REGISTRY_JWT_SECRET (HS256). Needs openssl.
#
#   ./domain-registry-token.sh                              valid for one hour: an administrator's
#                                                           token for the SSH tunnel to 127.0.0.1:9911
#   ./domain-registry-token.sh --no-expiry                  for REGISTRY_TOKEN in .env (the engine)
#   ./domain-registry-token.sh --role backend --no-expiry   for REGISTRY_BACKEND_TOKEN (the backend)
#
# The secret comes from the environment, else from the .env next to this script. Rotating it
# means a new secret and new REGISTRY_TOKEN and REGISTRY_BACKEND_TOKEN together, then
# `docker compose up -d`.
# openssl gets the secret as an argument, so run this on a host where other users cannot list
# your processes.
set -eu

usage="usage: domain-registry-token.sh [--role engine|backend] [--no-expiry]"
expiry=3600
role=registry_engine
while [ $# -gt 0 ]; do
  case "$1" in
    --no-expiry) expiry= ;;
    --role)
      case "${2:-}" in
        engine) role=registry_engine ;;
        backend) role=registry_backend ;;
        *) echo "$usage" >&2; exit 2 ;;
      esac
      shift ;;
    *) echo "$usage" >&2; exit 2 ;;
  esac
  shift
done

secret=${REGISTRY_JWT_SECRET:-}
env_file="$(cd "$(dirname "$0")" && pwd)/.env"
if [ -z "$secret" ] && [ -f "$env_file" ]; then
  secret=$(sed -n 's/^REGISTRY_JWT_SECRET=//p' "$env_file" | tail -n 1)
fi
if [ -z "$secret" ]; then
  echo "REGISTRY_JWT_SECRET is not set (environment or $env_file)" >&2
  exit 1
fi
if [ "${#secret}" -lt 32 ]; then
  echo "REGISTRY_JWT_SECRET must be at least 32 characters (PostgREST refuses shorter)" >&2
  exit 1
fi

b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }

header=$(printf '%s' '{"alg":"HS256","typ":"JWT"}' | b64url)
if [ -n "$expiry" ]; then
  payload=$(printf '{"role":"%s","exp":%s}' "$role" "$(($(date +%s) + expiry))" | b64url)
else
  payload=$(printf '{"role":"%s"}' "$role" | b64url)
fi
signature=$(printf '%s' "$header.$payload" | openssl dgst -sha256 -hmac "$secret" -binary | b64url)

printf '%s.%s.%s\n' "$header" "$payload" "$signature"
