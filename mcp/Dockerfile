# The MCP sidecar image, with the service specs and the engine's form schemas it reads at
# startup; without them it starts with no services. Built from the repo root.
FROM node:24.24.0-alpine

# PACKAGES_REFRESH changes daily, so a cached layer cannot hide new Alpine fixes; the
# image scan blocks publishing without them.
ARG PACKAGES_REFRESH
RUN apk upgrade --no-cache

WORKDIR /app

# tsx is a runtime dependency: the TypeScript runs without a build. npm, corepack and yarn
# go: nothing runs them here, and the image scan flags the packages they bundle.
COPY mcp/package.json mcp/package-lock.json ./
RUN npm ci --omit=dev --no-audit --no-fund \
  && rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack /opt/yarn-* \
            /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack \
            /usr/local/bin/yarn /usr/local/bin/yarnpkg /root/.npm

COPY mcp/tsconfig.json ./
COPY mcp/src ./src

# So an agent is refused exactly what the engine would refuse.
COPY docs/business/services /app/services-spec
COPY cib7/src/main/resources/processes /app/engine-processes
COPY cib7/src/main/resources/schemas/core-v1.json /app/core-schemas/core-v1.json

ENV PORT=8090
ENV SERVICES_SPEC_DIR=/app/services-spec
ENV ENGINE_PROCESSES_DIR=/app/engine-processes
ENV CORE_SCHEMA_FILE=/app/core-schemas/core-v1.json
EXPOSE 8090

USER node

# What `npm start` runs, without npm.
CMD ["node", "--import", "tsx", "src/server.ts"]
