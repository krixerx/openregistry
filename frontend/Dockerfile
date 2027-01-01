# The portal image: the SPA, the service content and the branding behind nginx. Built
# from the repo root.

FROM node:24.24.0-alpine AS build
WORKDIR /app
COPY frontend/package.json frontend/package-lock.json* ./
RUN npm install
COPY frontend/ .

# The real values are set at container start (docker/40-runtime-env.sh).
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

FROM nginx/nginx-unprivileged:1.31.11-alpine
ARG PORTAL=citizen
ENV PORTAL=${PORTAL}
COPY frontend/nginx.conf frontend/nginx-backoffice.conf /tmp/nginx/
COPY frontend/docker/snippets/ /etc/nginx/snippets/
COPY --from=build /app/dist /usr/share/nginx/html
COPY frontend/docker/40-runtime-env.sh /docker-entrypoint.d/40-runtime-env.sh
USER root
# PACKAGES_REFRESH changes daily, so a cached layer cannot hide new Alpine fixes; the
# image scan blocks publishing without them.
ARG PACKAGES_REFRESH
# The script runs as uid 101 at start, so it must own the files it rewrites. Running it
# here writes localhost defaults.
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
