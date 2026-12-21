#!/bin/sh
# Runs automatically via nginx's /docker-entrypoint.d/ hook before nginx
# starts. Its jobs, all because one published image must serve any hostname
# without a rebuild:
#
# 1. Overwrites the placeholder /env.js (see frontend/public/env.js) with the
#    Keycloak config from the container's environment. Unset vars are written
#    as "" on purpose: keycloak.ts treats empty strings as "unset" and falls
#    through to build-time VITE_* values, then defaults.
# 2. Writes /etc/nginx/snippets/headers-spa.conf, whose Content-Security-Policy
#    has to name the Keycloak origin (token calls, login redirects) and the
#    public S3 origin (presigned uploads go straight from the browser to
#    RustFS). The defaults match the SPA's own localhost defaults.
#    headers-docs.conf does the same for the API's Swagger UI, which signs in
#    against the Keycloak origin.
# 3. In the back-office image only, writes the ingress token header
#    (nginx-backoffice.conf, docs/security.md §14).
#
# Runs as the unprivileged nginx user; the Dockerfile makes both target files
# writable for it.
set -e

cat > /usr/share/nginx/html/env.js <<EOF
// Generated at container start by 40-runtime-env.sh — do not edit.
window.__ENV__ = {
  KEYCLOAK_URL: "${KEYCLOAK_URL:-}",
  KEYCLOAK_REALM: "${KEYCLOAK_REALM:-}",
  KEYCLOAK_CLIENT_ID: "${KEYCLOAK_CLIENT_ID:-}",
};
EOF

# scheme://host[:port] of a URL; anything that is not an http(s) URL yields
# nothing, so a malformed value cannot inject extra CSP directives.
origin_of() {
  printf '%s' "$1" | sed -nE 's#^(https?://[A-Za-z0-9.-]+(:[0-9]+)?).*$#\1#p'
}

KC_ORIGIN=$(origin_of "${KEYCLOAK_URL:-http://localhost:8180}")
[ -n "$KC_ORIGIN" ] || KC_ORIGIN=http://localhost:8180
S3_ORIGIN=$(origin_of "${S3_PUBLIC_URL:-http://localhost:9000}")
[ -n "$S3_ORIGIN" ] || S3_ORIGIN=http://localhost:9000

# 'unsafe-inline' in style-src only: Emotion (MUI) injects <style> tags
# at runtime. Scripts stay 'self' — the Vite build emits no inline script and
# env.js is a file. Google Fonts is the stylesheet index.html links.
CSP="default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; font-src 'self' data: https://fonts.gstatic.com; img-src 'self' data: blob: ${S3_ORIGIN}; connect-src 'self' ${KC_ORIGIN} ${S3_ORIGIN}; frame-src ${KC_ORIGIN}; worker-src 'self' blob:; manifest-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self' ${KC_ORIGIN}; frame-ancestors 'none'"

# The back-office image proves to the backend and engine that a request came through it. The
# token is checked so that no value can add nginx directives; the citizen image never names it.
if [ "${PORTAL:-citizen}" = backoffice ]; then
  TOKEN="${BACKOFFICE_INGRESS_TOKEN:-backoffice-ingress-token-change-me}"
  case "$TOKEN" in
    *[!A-Za-z0-9._~+/=-]*) echo "BACKOFFICE_INGRESS_TOKEN has characters outside [A-Za-z0-9._~+/=-]" >&2; exit 1 ;;
  esac
  cat > /etc/nginx/snippets/backoffice-ingress.conf <<EOF
# Generated at container start by 40-runtime-env.sh — do not edit.
proxy_set_header X-Backoffice-Ingress "${TOKEN}";
EOF
fi

cat > /etc/nginx/snippets/headers-spa.conf <<EOF
# Generated at container start by 40-runtime-env.sh — do not edit.
add_header Content-Security-Policy "${CSP}" always;
add_header X-Content-Type-Options "nosniff" always;
add_header X-Frame-Options "DENY" always;
add_header Referrer-Policy "no-referrer" always;
add_header Permissions-Policy "camera=(), microphone=(), geolocation=(), payment=(), usb=()" always;
EOF

# The Swagger UI under /api/public/docs: its scripts and stylesheet are files, its components set
# inline styles, and its Authorize button exchanges the code at Keycloak.
DOCS_CSP="default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self' data:; connect-src 'self' ${KC_ORIGIN}; form-action 'self' ${KC_ORIGIN}; base-uri 'none'; frame-ancestors 'none'"

cat > /etc/nginx/snippets/headers-docs.conf <<EOF
# Generated at container start by 40-runtime-env.sh — do not edit.
proxy_hide_header Content-Security-Policy;
proxy_hide_header X-Content-Type-Options;
proxy_hide_header X-Frame-Options;
proxy_hide_header Referrer-Policy;
proxy_hide_header Permissions-Policy;
add_header Content-Security-Policy "${DOCS_CSP}" always;
add_header X-Content-Type-Options "nosniff" always;
add_header X-Frame-Options "DENY" always;
add_header Referrer-Policy "no-referrer" always;
add_header Permissions-Policy "camera=(), microphone=(), geolocation=(), payment=(), usb=()" always;
EOF
