# The MCP sidecar image. It carries the service specs (manifests and training
# markdown, docs/business/services) and the engine's form schemas
# (cib7/src/main/resources/processes), which it reads at startup; without
# them it starts with no services.
#
# Build context is the repo root (see docker-compose.dev.yml) so the COPYs can reach
# the specs, the engine files and the shared schema definitions. Node 24 has
# native fetch + WebStreams.
# We run TypeScript directly via tsx — no tsc build step for this POC.
FROM node:24.24.0-alpine

# Pull Alpine security fixes newer than the base tag (musl CVE-2026-107891 and
# zlib CVE-2026-85091 blocked publishing, 2026-11-23). PACKAGES_REFRESH (the
# build date, docker-publish.yml) changes daily, so the CI layer cache cannot
# keep serving an older upgrade.
ARG PACKAGES_REFRESH
RUN apk upgrade --no-cache

WORKDIR /app

# Dependencies first so subsequent source-only changes don't bust this layer.
# From the lock and without devDependencies: tsx is a runtime dependency, and
# the test/lint toolchain has no business in the image the scanner judges.
# npm, corepack and yarn are then removed: nothing runs them at runtime, and
# their bundled packages (tar, undici, ...) were the image's remaining CVEs.
COPY mcp/package.json mcp/package-lock.json ./
RUN npm ci --omit=dev --no-audit --no-fund \
  && rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack /opt/yarn-* \
            /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack \
            /usr/local/bin/yarn /usr/local/bin/yarnpkg /root/.npm

COPY mcp/tsconfig.json ./
COPY mcp/src ./src

# The specs and the engine's form schemas (the value rules) plus the shared
# value definitions the schemas $ref, so an agent is refused exactly what the
# engine would refuse.
COPY docs/business/services /app/services-spec
COPY cib7/src/main/resources/processes /app/engine-processes
COPY cib7/src/main/resources/schemas/core-v1.json /app/core-schemas/core-v1.json

ENV PORT=8090
ENV SERVICES_SPEC_DIR=/app/services-spec
ENV ENGINE_PROCESSES_DIR=/app/engine-processes
ENV CORE_SCHEMA_FILE=/app/core-schemas/core-v1.json
EXPOSE 8090

# The stock `node` user (uid 1000) — no image we build runs as root
# (docs/security.md rule 11). Everything above is root-owned and read-only to it.
USER node

# What `npm start` ran (`tsx src/server.ts`), without npm, which is gone.
CMD ["node", "--import", "tsx", "src/server.ts"]
