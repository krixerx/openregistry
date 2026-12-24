# The backend image: the business microservice and every service's backend
# files (consent/, payment/, forms/, documents.json), with the engine's form
# value schemas and variable policies, which the pom adds to the jar.
#
# Build context is the repo root (see docker-compose.dev.yml);
# backend/Dockerfile.dockerignore limits it to backend/ and the engine's
# schema and policy files. The tests are skipped here.

# --- build stage ---------------------------------------------------------
FROM maven:3.10.2-eclipse-temurin-25 AS build
WORKDIR /build/backend
COPY cib7/src/main/resources/processes/ /build/cib7/src/main/resources/processes/
COPY cib7/src/main/resources/schemas/ /build/cib7/src/main/resources/schemas/
COPY backend/ .
# Without the engine's schemas the form gateway refuses to start, so a jar without them fails here.
RUN mvn -B -DskipTests clean package \
 && jar tf target/*.jar > /tmp/jar-content \
 && grep -q '^BOOT-INF/classes/schemas/core-v1.json$' /tmp/jar-content \
 && grep -q '^BOOT-INF/classes/processes/.*/schemas/' /tmp/jar-content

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
COPY --from=build /build/backend/target/*.jar app.jar
RUN chown app:app /app
USER 10001:10001
EXPOSE 8085
ENTRYPOINT ["java", "-jar", "app.jar"]
