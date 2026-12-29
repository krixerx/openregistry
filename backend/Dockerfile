# The backend image, with every service's backend files and the engine's schemas and
# variable policies. Built from the repo root; the tests are skipped here.

FROM maven:3.10.2-eclipse-temurin-25 AS build
WORKDIR /build/backend
COPY cib7/src/main/resources/processes/ /build/cib7/src/main/resources/processes/
COPY cib7/src/main/resources/schemas/ /build/cib7/src/main/resources/schemas/
COPY document-service/src/main/resources/documents.json /build/document-service/src/main/resources/
COPY backend/ .
# The form gateway refuses to start without the engine's schemas; without the categories
# every upload would be refused.
RUN mvn -B -DskipTests clean package \
 && jar tf target/*.jar > /tmp/jar-content \
 && grep -q '^BOOT-INF/classes/schemas/core-v1.json$' /tmp/jar-content \
 && grep -q '^BOOT-INF/classes/processes/.*/schemas/' /tmp/jar-content \
 && grep -q '^BOOT-INF/classes/documents.json$' /tmp/jar-content

FROM eclipse-temurin:25.0.5.1_2-jre
# Unprivileged, and the jar is read-only to it (docs/security.md rule 11). Pebble goes
# because nothing starts it and the image scan flags its Go libraries.
# PACKAGES_REFRESH changes daily, so a cached layer cannot hide new Ubuntu fixes.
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
ENV SERVER_PORT=8085
EXPOSE 8085
ENTRYPOINT ["java", "-jar", "app.jar"]
