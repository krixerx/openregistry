#!/bin/sh
# Mints a token for the person registry, signed with PERSON_REGISTRY_JWT_SECRET from the
# environment or .env (README.md). openssl gets the secret as an argument, so run it where
# other users cannot list your processes.
set -eu

expiry=3600
case "${1:-}" in
  "") ;;
  --no-expiry) expiry= ;;
  *) echo "usage: person-registry-token.sh [--no-expiry]" >&2; exit 2 ;;
esac

secret=${PERSON_REGISTRY_JWT_SECRET:-}
env_file="$(cd "$(dirname "$0")" && pwd)/.env"
if [ -z "$secret" ] && [ -f "$env_file" ]; then
  secret=$(sed -n 's/^PERSON_REGISTRY_JWT_SECRET=//p' "$env_file" | tail -n 1)
fi
if [ -z "$secret" ]; then
  echo "PERSON_REGISTRY_JWT_SECRET is not set (environment or $env_file)" >&2
  exit 1
fi
if [ "${#secret}" -lt 32 ]; then
  echo "PERSON_REGISTRY_JWT_SECRET must be at least 32 characters (PostgREST refuses shorter)" >&2
  exit 1
fi

b64url() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }

header=$(printf '%s' '{"alg":"HS256","typ":"JWT"}' | b64url)
if [ -n "$expiry" ]; then
  payload=$(printf '{"role":"persons_api","exp":%s}' "$(($(date +%s) + expiry))" | b64url)
else
  payload=$(printf '%s' '{"role":"persons_api"}' | b64url)
fi
signature=$(printf '%s' "$header.$payload" | openssl dgst -sha256 -hmac "$secret" -binary | b64url)

printf '%s.%s.%s\n' "$header" "$payload" "$signature"
