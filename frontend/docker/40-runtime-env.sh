#!/bin/sh
# Run by nginx's entrypoint before it starts, as uid 101: writes env.js, the security
# headers and the back-office token, so one image serves any hostname.
set -e

# Empty means unset: keycloak.ts then falls back to its defaults.
cat > /usr/share/nginx/html/env.js <<EOF
// Generated at container start by 40-runtime-env.sh — do not edit.
window.__ENV__ = {
  KEYCLOAK_URL: "${KEYCLOAK_URL:-}",
  KEYCLOAK_REALM: "${KEYCLOAK_REALM:-}",
  KEYCLOAK_CLIENT_ID: "${KEYCLOAK_CLIENT_ID:-}",
};
EOF

# Prints nothing for a value that is not an http(s) URL, so it cannot add CSP directives.
origin_of() {
  printf '%s' "$1" | sed -nE 's#^(https?://[A-Za-z0-9.-]+(:[0-9]+)?).*$#\1#p'
}

KC_ORIGIN=$(origin_of "${KEYCLOAK_URL:-http://localhost:8180}")
[ -n "$KC_ORIGIN" ] || KC_ORIGIN=http://localhost:8180
S3_ORIGIN=$(origin_of "${S3_PUBLIC_URL:-http://localhost:9000}")
[ -n "$S3_ORIGIN" ] || S3_ORIGIN=http://localhost:9000

# 'unsafe-inline' for styles only: Emotion (MUI) injects <style> tags at runtime.
CSP="default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; font-src 'self' data: https://fonts.gstatic.com; img-src 'self' data: blob: ${S3_ORIGIN}; connect-src 'self' ${KC_ORIGIN} ${S3_ORIGIN}; frame-src ${KC_ORIGIN}; worker-src 'self' blob:; manifest-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self' ${KC_ORIGIN}; frame-ancestors 'none'"

# docs/security.md §14. Checked, so no value can add nginx directives.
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

# For the Swagger UI under /api/public/docs, whose components set inline styles.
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
