# The frontend image: the SPA and nginx. The service content (frontend/public/
# content/) and the branding (frontend/public/branding/) are part of the Vite
# build output and are served at /content/ and /branding/.

# Build context is the repo root (see docker-compose.yml);
# frontend/Dockerfile.dockerignore limits it to frontend/.

# --- build stage ---------------------------------------------------------
# Node 24, matching quality.yml. The lock is written with npm 11, which
# Node 24 ships.
FROM node:24.24.0-alpine AS build
WORKDIR /app
COPY frontend/package.json frontend/package-lock.json* ./
RUN npm install
COPY frontend/ .

# Vite reads VITE_* from process.env at build time. ARG → ENV makes the
# build args (passed by docker-compose.prod.yml from .env) visible to the
# Vite build. Unset values fall back to the localhost defaults baked into
# frontend/src/auth/keycloak.ts, which is correct for local docker compose.
ARG VITE_KEYCLOAK_URL
ARG VITE_KEYCLOAK_REALM
ARG VITE_KEYCLOAK_CLIENT_ID
# citizen (default) or backoffice: which portal's pages go into the bundle.
ARG PORTAL=citizen
ENV VITE_PORTAL=${PORTAL}
ENV VITE_KEYCLOAK_URL=${VITE_KEYCLOAK_URL}
ENV VITE_KEYCLOAK_REALM=${VITE_KEYCLOAK_REALM}
ENV VITE_KEYCLOAK_CLIENT_ID=${VITE_KEYCLOAK_CLIENT_ID}

RUN npm run build

# --- runtime stage -------------------------------------------------------
# nginx-unprivileged runs as uid 101 and listens on 8080 (docs/security.md
# rule 11: no image we build runs as root).
FROM nginx/nginx-unprivileged:1.31.10-alpine
ARG PORTAL=citizen
ENV PORTAL=${PORTAL}
COPY frontend/nginx.conf frontend/nginx-backoffice.conf /tmp/nginx/
COPY frontend/docker/snippets/ /etc/nginx/snippets/
COPY --from=build /app/dist /usr/share/nginx/html
# Runtime config injection: regenerates /env.js and the SPA's CSP snippet from
# KEYCLOAK_URL / KEYCLOAK_REALM / KEYCLOAK_CLIENT_ID / S3_PUBLIC_URL at
# container start, so the image published to Docker Hub works on any hostname
# without a rebuild. nginx's stock entrypoint runs every executable in
# /docker-entrypoint.d/.
COPY frontend/docker/40-runtime-env.sh /docker-entrypoint.d/40-runtime-env.sh
USER root
# Pull Alpine security fixes newer than the base tag (Trivy blocks publishing
# on fixable HIGH/CRITICAL findings, e.g. pcre2 CVE-2026-103111).
# PACKAGES_REFRESH (the build date, docker-publish.yml) changes daily, so the
# CI layer cache cannot keep serving an older upgrade.
ARG PACKAGES_REFRESH
# The entrypoint script runs as uid 101, so the files it rewrites must be
# writable by it. Running it once here also bakes localhost-default
# headers-spa.conf and headers-docs.conf, so nginx starts even if the script
# were skipped.
RUN apk upgrade --no-cache \
 && if [ "$PORTAL" = backoffice ]; then conf=nginx-backoffice.conf; else conf=nginx.conf; fi \
 && mv "/tmp/nginx/$conf" /etc/nginx/conf.d/default.conf && rm -rf /tmp/nginx \
 && chmod 755 /docker-entrypoint.d/40-runtime-env.sh \
 && /docker-entrypoint.d/40-runtime-env.sh \
 && touch /etc/nginx/snippets/backoffice-ingress.conf \
 && chown 101:0 /usr/share/nginx/html/env.js /etc/nginx/snippets /etc/nginx/snippets/headers-spa.conf \
    /etc/nginx/snippets/headers-docs.conf /etc/nginx/snippets/backoffice-ingress.conf
USER 101
EXPOSE 8080
