# The pdf-renderer image: a JSON facade for Gotenberg.
FROM node:24.24.0-alpine

# PACKAGES_REFRESH changes daily, so a cached layer cannot hide new Alpine fixes; the
# image scan blocks publishing without them.
ARG PACKAGES_REFRESH
RUN apk upgrade --no-cache

WORKDIR /app

# npm, corepack and yarn go: nothing runs them here, and the image scan flags the
# packages they bundle.
COPY package.json package-lock.json ./
RUN npm ci --omit=dev --no-audit --no-fund \
  && rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack /opt/yarn-* \
            /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack \
            /usr/local/bin/yarn /usr/local/bin/yarnpkg /root/.npm

COPY server.js gelf.js ./

ENV PORT=8088
EXPOSE 8088

USER node

CMD ["node", "server.js"]
