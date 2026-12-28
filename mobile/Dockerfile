# The mobile image: the Flutter web app and nginx, with the branding and catalog texts of
# the SPA. Built from the repo root.
FROM ghcr.io/cirruslabs/flutter:3.44.0 AS build
WORKDIR /app

COPY mobile/lib ./lib
COPY mobile/analysis_options.yaml ./

# Leaves existing files alone. android and ios are for a later native build.
RUN flutter create --platforms web,android,ios \
      --project-name openregistry_applicant --org com.openregistry .

# Our web shell instead of the generated one. Its title, manifest name and theme colour
# are placeholders the start script fills, because a browser reads them before the app runs.
COPY mobile/web-overrides/ ./web/

# After `flutter create`, which writes its own pubspec.
COPY mobile/pubspec.yaml ./
# --no-web-resources-cdn bundles CanvasKit, so the app needs nothing from gstatic.com.
RUN flutter pub get \
 && flutter build web --release --base-href /mobile/ --no-web-resources-cdn

# env.js must load before the app reads window.__ENV__.
RUN sed -i 's#</head>#  <script src="env.js"></script>\n</head>#' \
      build/web/index.html \
 && printf 'window.__ENV__ = {};\n' > build/web/env.js

FROM nginx/nginx-unprivileged:1.31.10-alpine
COPY mobile/nginx.conf /etc/nginx/conf.d/default.conf
COPY mobile/docker/snippets/ /etc/nginx/snippets/
COPY --from=build /app/build/web /usr/share/nginx/html/mobile
COPY frontend/public/branding/ /usr/share/nginx/html/mobile/branding/
COPY frontend/public/content/locales/ /usr/share/nginx/html/mobile/content/locales/
# The shell with its placeholders; the start script fills copies of these.
COPY --from=build /app/build/web/index.html /app/build/web/manifest.json /usr/share/nginx/mobile-shell/
COPY mobile/docker/40-runtime-env.sh /docker-entrypoint.d/40-runtime-env.sh
USER root
# PACKAGES_REFRESH changes daily, so a cached layer cannot hide new Alpine fixes; the
# image scan blocks publishing without them.
ARG PACKAGES_REFRESH
# The script runs as uid 101 at start, so it must own the files it rewrites. Running it
# here writes localhost defaults.
RUN apk upgrade --no-cache \
 && apk add --no-cache jq \
 && chmod 755 /docker-entrypoint.d/40-runtime-env.sh \
 && /docker-entrypoint.d/40-runtime-env.sh \
 && chown 101:0 /usr/share/nginx/html/mobile/env.js /etc/nginx/snippets /etc/nginx/snippets/headers-app.conf \
      /usr/share/nginx/html/mobile/index.html /usr/share/nginx/html/mobile/manifest.json
USER 101
EXPOSE 8080
