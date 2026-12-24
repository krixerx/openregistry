# The engine image: CIB seven, the plugins and every service's engine files
# (processes/, templates/, documents/), with the SPA's branding for the PDFs.
#
# Build context is the repo root (see docker-compose.dev.yml);
# cib7/Dockerfile.dockerignore limits it to cib7/ and frontend/public/branding,
# which the pom adds to the jar as branding/. The tests are skipped here.

# --- build stage ---------------------------------------------------------
FROM maven:3.10.2-eclipse-temurin-25 AS build
WORKDIR /build/cib7
COPY frontend/public/branding/ /build/frontend/public/branding/
COPY cib7/ .
# Maven skips a missing resource directory with a log line only; without the
# branding every PDF would render unbranded, so a jar without it fails here.
RUN mvn -B -DskipTests clean package \
 && jar tf target/*.jar > /tmp/jar-content \
 && grep -q '^BOOT-INF/classes/branding/brand.json$' /tmp/jar-content \
 && grep -q '^BOOT-INF/classes/processes/' /tmp/jar-content

# --- runtime stage -------------------------------------------------------
# Pinned to a Temurin patch release; Dependabot's docker ecosystem proposes
# the next one.
FROM eclipse-temurin:25.0.5.1_2-jre
# Runs as an unprivileged system user (docs/security.md rule 11). The jar is
# root-owned and read-only to it; /app is its own so anything the app writes
# next to the jar does not need root.
# Pebble, Canonical's service manager, ships in the Temurin Ubuntu image as a
# Go binary whose stdlib Trivy flags (CVE-2026-97031 and others, 2026-10-13).
# The JVM is the entrypoint and nothing starts Pebble, so it goes.
# The base image lags Ubuntu's security pocket, so every package is upgraded
# (apt CVE-2026-109518 blocked publishing, 2026-11-23). PACKAGES_REFRESH (the
# build date, docker-publish.yml) changes daily, so the CI layer cache cannot
# keep serving an upgrade layer older than Ubuntu's newest fixes.
ARG PACKAGES_REFRESH
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y --no-install-recommends \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system --gid 10001 app \
 && useradd --system --uid 10001 --gid app --no-create-home --shell /usr/sbin/nologin app \
 && rm -f /usr/bin/pebble
WORKDIR /app
COPY --from=build /build/cib7/target/*.jar app.jar
RUN chown app:app /app
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
